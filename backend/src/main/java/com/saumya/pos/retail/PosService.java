package com.saumya.pos.retail;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.shared.DomainProblem;
import org.springframework.beans.factory.annotation.Autowired;

import java.math.*;
import java.util.*;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
public class PosService {
    private final JdbcTemplate db;
    private final CatalogService catalogue;
    private final com.saumya.pos.security.AuthorizationContext authContext;
    private final CustomerAccess customers;
    
    public PosService(JdbcTemplate db,CatalogService catalogue,com.saumya.pos.security.AuthorizationContext authContext){
        this(db,catalogue,authContext,null);
    }
    @Autowired public PosService(JdbcTemplate db,CatalogService catalogue,
            com.saumya.pos.security.AuthorizationContext authContext,CustomerAccess customers){
        this.db=db;this.catalogue=catalogue;this.authContext=authContext;this.customers=customers;
    }
    public record Scope(long tenant, long branch, String cashier) {}
    public record OpenSession(@Positive long registerId, @NotNull @DecimalMin("0.00") @Digits(integer=12,fraction=2) BigDecimal openingFloat) {}
    public record ReopenSession(@NotNull @DecimalMin("0.00") @Digits(integer=12,fraction=2) BigDecimal openingFloat,
                                @NotBlank @Size(max=250) String reason, UUID requestId) {
        public ReopenSession(BigDecimal openingFloat, String reason) { this(openingFloat, reason, null); }
    }
    public enum MovementType { CASH_IN, CASH_OUT, SAFE_DROP }
    public record CashMovement(
        @NotNull MovementType type,
        @NotNull @DecimalMin(value="0.00", inclusive=false) @Digits(integer=12,fraction=2) BigDecimal amount,
        @NotBlank @Size(max=250) String reason) {}
    
    public record Reconciliation(
            String sessionId, String state, BigDecimal openingFloat,
            BigDecimal cashReceived, BigDecimal changeGiven, BigDecimal cashApplied, BigDecimal cashIn,
            BigDecimal cashOut, BigDecimal safeDrops, BigDecimal expectedCash,
            BigDecimal countedCash, BigDecimal variance, List<Map<String, Object>> movements, BigDecimal cashRefunds
    ) {
    }
    
    public Scope scope() {
        var ctx = authContext.current();
        ctx.requireVendorMembership();
        return new Scope(ctx.tenantId(), ctx.branchId(), ctx.username());
    }
    /** Service-boundary guard: controller annotations are not the only authorization check. */
    public void authorize(Scope scope,String expectedActor,String... permissions) {
        var context=authContext.current();
        context.requireVendorMembership();
        if(!context.username().equals(expectedActor)||!context.username().equals(scope.cashier())
            ||!Objects.equals(context.tenantId(),scope.tenant())||!Objects.equals(context.branchId(),scope.branch()))
            throw new ResponseStatusException(FORBIDDEN,"Trusted vendor actor and scope are required");
        context.requirePermissions(permissions);
    }
    public void authorizeCustomer(String expectedActor) {
        var context=authContext.current();
        if(!context.isCustomer()||!context.username().equals(expectedActor))
            throw new ResponseStatusException(FORBIDDEN,"Authenticated customer ownership required");
    }
    /** Read boundary for historical POS functions: current tenant, branch, stock room and register assignment. */
    public void requireAssignedRegisterScope(Scope s,String permission) {
        authorize(s,s.cashier(),permission);
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        Integer count=db.queryForObject("SELECT COUNT(*) FROM employee_register_assignments WHERE tenant_id=? AND branch_id=? AND username=? AND active=TRUE",Integer.class,s.tenant(),s.branch(),s.cashier());
        if(count==null||count==0)throw new DomainProblem(FORBIDDEN,"POS_REGISTER_ASSIGNMENT_REQUIRED",
            "An active register assignment is required");
    }

    /** Branch catalogue reads require an assigned OPEN session; session-owned commands validate their explicit session separately. */
    public void requireOpenPosScope(Scope s,String permission) {
        requireAssignedRegisterScope(s,permission);
        var active=db.queryForList("""
            SELECT p.id
            FROM pos_sessions p
            JOIN employee_register_assignments a
              ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id
             AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE
            JOIN registers r
              ON r.tenant_id=p.tenant_id AND r.branch_id=p.branch_id AND r.id=p.register_id
            WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.state='OPEN'
            """,s.tenant(),s.branch(),s.cashier());
        if(active.isEmpty())throw new ResponseStatusException(FORBIDDEN,"An assigned OPEN register session is required");
    }

    public List<Map<String,Object>> products(Scope s) {
        requireOpenPosScope(s,"POS_VIEW");
        return catalogue.posProducts(s.tenant,s.branch);
    }
    public record SessionSummary(String id,long registerId,BigDecimal openingFloat,String state) {}
    private SessionSummary sessionSummary(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
        return new SessionSummary(rs.getString("id"),rs.getLong("register_id"),rs.getBigDecimal("opening_float"),rs.getString("state"));
    }
    public List<SessionSummary> activeSessions(Scope s) {
        authorize(s,s.cashier(),"POS_VIEW");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        return db.query("SELECT p.id,p.register_id,p.opening_float,p.state FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.state IN ('OPEN','CLOSING') ORDER BY p.register_id,p.id",
            this::sessionSummary,s.tenant,s.branch,s.cashier);
    }
    public SessionSummary sessionDetails(Scope s,String id) {
        authorize(s,s.cashier(),"POS_VIEW");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        return db.query("SELECT p.id,p.register_id,p.opening_float,p.state FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=?",
            this::sessionSummary,s.tenant,s.branch,s.cashier,id).stream().findFirst()
            .orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Resource unavailable"));
    }
    @Transactional
    public SessionSummary resume(Scope s,String id) {
        authorize(s,s.cashier(),"POS_VIEW","POS_SESSION_OPEN");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        var shift=one("SELECT p.state,p.register_id FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=? FOR UPDATE",s.tenant,s.branch,s.cashier,id);
        if(!Set.of("OPEN","CLOSING").contains(shift.get("state")))fail("Session is closed");
        audit(s,"SESSION_RESUME",id);
        return sessionDetails(s,id);
    }
    @Transactional
    public Map<String,Object> open(Scope s, OpenSession request) {
        authorize(s,s.cashier(),"POS_SESSION_OPEN");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        lockOutletForShiftOpening(s);
        // Serialize opening with register occupancy and concurrent assignment revocation.
        one("SELECT id FROM registers WHERE tenant_id=? AND branch_id=? AND id=? FOR UPDATE",s.tenant,s.branch,request.registerId);
        if(db.queryForList("SELECT register_id FROM employee_register_assignments WHERE tenant_id=? AND branch_id=? AND username=? AND register_id=? AND active=TRUE FOR UPDATE",s.tenant,s.branch,s.cashier,request.registerId).isEmpty())
            throw new ResponseStatusException(NOT_FOUND,"Register unavailable");
        if (!db.queryForList("SELECT id FROM pos_sessions WHERE tenant_id=? AND register_id=? AND state IN ('OPEN','CLOSING')",s.tenant,request.registerId).isEmpty()) fail("Register already occupied");
        requireCapacityForAnotherShift(s);
        String id=UUID.randomUUID().toString();
        insertOpenSession(s,id,request.registerId,request.openingFloat);
        audit(s,"SESSION_OPEN",id,id,Long.toString(request.registerId()),request.openingFloat(),
            "Opened register",id,null,"OPEN");
        return Map.of("id",id);
    }

    /** Reopen as a new shift on the same register; the previously closed session remains immutable. */
    @Transactional
    public Map<String,Object> reopen(Scope s,String previousSessionId,ReopenSession request) {
        authorize(s,s.cashier(),"POS_SESSION_REOPEN");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        if(request==null||request.reason()==null||request.reason().isBlank())
            throw new ResponseStatusException(BAD_REQUEST,"A reopen reason is required");
        lockOutletForShiftOpening(s);
        var prior=one("SELECT p.register_id,p.state FROM pos_sessions p WHERE p.tenant_id=? AND p.branch_id=? AND p.id=? FOR UPDATE",
            s.tenant(),s.branch(),previousSessionId);
        if(!"CLOSED".equals(prior.get("state")))throw new ResponseStatusException(CONFLICT,"Only a CLOSED session can be reopened as a new shift");
        long register=((Number)prior.get("register_id")).longValue();
        one("SELECT id FROM registers WHERE tenant_id=? AND branch_id=? AND id=? FOR UPDATE",s.tenant(),s.branch(),register);
        requireAssignedRegister(s,register);
        String reason=request.reason().strip();
        String correlation=previousSessionId+":"+Objects.requireNonNullElseGet(request.requestId(),UUID::randomUUID);
        if(request.requestId()!=null) {
            var recorded=db.queryForList("""
                SELECT p.id,p.opening_float,e.reason
                FROM vendor_access_audit_events e JOIN pos_sessions p
                  ON p.tenant_id=e.tenant_id AND p.id=e.resource_id AND p.cashier=e.actor_username
                WHERE e.tenant_id=? AND e.actor_username=? AND e.action='SESSION_REOPENED'
                  AND e.resource_type='POS_SESSION' AND e.correlation_id=? AND p.branch_id=? AND p.register_id=?
                """,s.tenant(),s.cashier(),correlation,s.branch(),register);
            if(!recorded.isEmpty()) {
                var saved=recorded.getFirst();
                if(request.openingFloat().compareTo((BigDecimal)saved.get("opening_float"))!=0||!reason.equals(saved.get("reason")))
                    fail("Reopen request ID already used with a different float or reason");
                return Map.of("id",saved.get("id"),"previousSessionId",previousSessionId);
            }
        }
        if(!db.queryForList("SELECT id FROM pos_sessions WHERE tenant_id=? AND register_id=? AND state IN ('OPEN','CLOSING')",
            s.tenant(),register).isEmpty())fail("Register already occupied");
        requireCapacityForAnotherShift(s);
        String id=UUID.randomUUID().toString();
        insertOpenSession(s,id,register,request.openingFloat());
        db.update("INSERT INTO vendor_access_audit_events(tenant_id,actor_username,resource_type,resource_id,action,reason,correlation_id) VALUES(?,?,?,?,?,?,?)",
            s.tenant(),s.cashier(),"POS_SESSION",id,"SESSION_REOPENED",reason,correlation);
        audit(s,"SESSION_REOPEN",id,id,Long.toString(register),request.openingFloat(),reason,correlation,"CLOSED","OPEN");
        return Map.of("id",id,"previousSessionId",previousSessionId);
    }

    private void lockOutletForShiftOpening(Scope scope) {
        one("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",scope.tenant(),scope.branch());
    }

    private void requireCapacityForAnotherShift(Scope scope) {
        var current=db.queryForList("""
            SELECT id FROM pos_sessions WHERE tenant_id=? AND cashier=?
            AND state IN ('OPEN','CLOSING') LIMIT 1 FOR UPDATE
            """,scope.tenant(),scope.cashier());
        if(!current.isEmpty())authorize(scope,scope.cashier(),"POS_SESSION_OPEN_MULTIPLE");
    }

    private void insertOpenSession(Scope s,String id,long registerId,BigDecimal openingFloat) {
        db.update("INSERT INTO pos_sessions(id,tenant_id,branch_id,cashier,register_id,state,opening_float) VALUES(?,?,?,?,?,'OPEN',?)",
            id,s.tenant(),s.branch(),s.cashier(),registerId,openingFloat);
    }

    private void requireAssignedRegister(Scope s,long registerId) {
        if(db.queryForList("SELECT register_id FROM employee_register_assignments WHERE tenant_id=? AND branch_id=? AND username=? AND register_id=? AND active=TRUE",
            s.tenant,s.branch,s.cashier,registerId).isEmpty())
            throw new ResponseStatusException(NOT_FOUND,"Register unavailable");
    }
    private void session(Scope s,String id) {
        var row=one("SELECT p.register_id,p.state FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=? FOR UPDATE",s.tenant,s.branch,s.cashier,id);
        if (!"OPEN".equals(row.get("state"))) fail("Session is closed");
    }
    private void authorizeInternalScope(Scope s,String... permissions){
        var context=authContext.current();context.requireVendorMembership();
        if(!context.username().equals(s.cashier())||!Objects.equals(context.tenantId(),s.tenant())||!Objects.equals(context.branchId(),s.branch()))
            throw new ResponseStatusException(FORBIDDEN,"Trusted POS actor and scope are required");
        if(!context.hasAnyPermission(permissions))throw new ResponseStatusException(FORBIDDEN,"Missing required POS operation permission");
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireOpen(Scope s,String id){
        requireOpenAuthorizedSession(s,id,"POS_SALE_CREATE","POS_RETURN_CREATE","POS_REFUND_CASH_RECORD");
    }

    private void requireOpenAuthorizedSession(Scope s,String id,String... permissions){
        authorizeInternalScope(s,permissions);
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        session(s,id);
    }

    /** Cash tender state changes must be tied to the caller's assigned OPEN till session. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireOpenForTender(Scope s,String id,String permission){
        if(!"POS_TENDER_EXTERNAL_RECORD".equals(permission)&&!"POS_TENDER_CASH_RECORD".equals(permission))
            throw new ResponseStatusException(FORBIDDEN,"A tender-record permission is required");
        requireOpenAuthorizedSession(s,id,permission);
    }

    /** Historical tender reads still require the cashier's persisted assignment to that exact register. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireAssignedSession(Scope s,String id){
        authorizeInternalScope(s,"POS_VIEW");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        var row=one("""
            SELECT p.register_id
            FROM pos_sessions p
            JOIN employee_register_assignments a
              ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id
             AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE
            WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=?
            FOR UPDATE
            """,s.tenant(),s.branch(),s.cashier(),id);
        requireAssignedRegister(s,((Number)row.get("register_id")).longValue());
    }

    /**
     * A separately authorized tender supervisor may finalize a cashier's paid sale.
     * Authorization is bound to the supervisor, while the locked session lookup remains
     * bound to the original cashier and assigned register.
     */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireOpenForPaymentReview(Scope reviewer,String ownerCashier,String sessionId){
        requireOpenOwnedSession(reviewer,ownerCashier,sessionId,"POS_TENDER_MANUAL_VERIFY");
    }
    /** Supervisor operation against the original cashier's persisted OPEN session and register. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireOpenResourceSession(Scope actor,String ownerCashier,String sessionId,String... permissions){
        requireOpenOwnedSession(actor,ownerCashier,sessionId,permissions);
    }

    private void requireOpenOwnedSession(Scope actor,String ownerCashier,String sessionId,String... permissions){
        authorizeInternalScope(actor,permissions);
        catalogue.requirePosStockLocation(actor.tenant(),actor.branch());
        session(new Scope(actor.tenant(),actor.branch(),ownerCashier),sessionId);
        long register=((Number)one("SELECT register_id FROM pos_sessions WHERE tenant_id=? AND branch_id=? AND cashier=? AND id=?",
            actor.tenant(),actor.branch(),ownerCashier,sessionId).get("register_id")).longValue();
        requireAssignedRegister(actor,register);
    }

    /** Historical reads/reprints require current owner and viewer assignments to the persisted register. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireAssignedResourceSession(Scope actor,String ownerCashier,String sessionId,String... permissions){
        authorizeInternalScope(actor,permissions);
        catalogue.requirePosStockLocation(actor.tenant(),actor.branch());
        var row=one("""
            SELECT p.register_id FROM pos_sessions p
            JOIN employee_register_assignments owner_assignment
              ON owner_assignment.tenant_id=p.tenant_id AND owner_assignment.branch_id=p.branch_id
             AND owner_assignment.username=p.cashier AND owner_assignment.register_id=p.register_id
             AND owner_assignment.active=TRUE
            JOIN registers r
              ON r.tenant_id=p.tenant_id AND r.branch_id=p.branch_id AND r.id=p.register_id
            WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=?
            """,actor.tenant(),actor.branch(),ownerCashier,sessionId);
        requireAssignedRegister(actor,((Number)row.get("register_id")).longValue());
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void requireOpenForCustomer(long tenant,long branch,long customer,String orderId,String cashier,String sessionId){
        var context=authContext.current();
        if(!context.isCustomer()||customers==null||customers.resolve(context.username())!=customer)
            throw new ResponseStatusException(FORBIDDEN,"Authenticated customer ownership required");
        // The customer association challenge is explicitly for an unassociated walk-in POS draft.
        // Consent plus the one-time challenge binds the customer; the order must still be unclaimed.
        Boolean owned=db.queryForObject("SELECT COUNT(*)>0 FROM orders WHERE tenant_id=? AND id=? AND customer_id IS NULL AND branch_id=? AND cashier=? AND sales_channel='IN_STORE' AND status='DRAFT'",
            Boolean.class,tenant,orderId,branch,cashier);
        if(!Boolean.TRUE.equals(owned))throw new ResponseStatusException(NOT_FOUND,"Customer order unavailable");
        session(new Scope(tenant,branch,cashier),sessionId);
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockOutlet(Scope s){
        authorizeInternalScope(s,"POS_VIEW","POS_SALE_CREATE","POS_SALE_CANCEL","POS_RETURN_CREATE","POS_RETURN_APPROVE","POS_RETURN_INSPECT",
            "POS_REFUND_CASH_RECORD","POS_TENDER_MANUAL_VERIFY","POS_TENDER_EXTERNAL_RECORD","POS_RECEIPT_REPRINT","POS_SETTINGS_MANAGE");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        Integer assigned=db.queryForObject("SELECT COUNT(*) FROM employee_register_assignments WHERE tenant_id=? AND branch_id=? AND username=? AND active=TRUE",Integer.class,s.tenant(),s.branch(),s.cashier());
        if(assigned==null||assigned==0)throw new ResponseStatusException(FORBIDDEN,"An active register assignment is required");
        one("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",s.tenant,s.branch);
    }
    /** Register setup can bootstrap the first till before any cashier assignments exist. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    void lockOutletForRegisterSetup(Scope scope) {
        authorize(scope, scope.cashier(), "POS_VIEW", "POS_SETTINGS_MANAGE");
        catalogue.requirePosStockLocation(scope.tenant(), scope.branch());
        one("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE", scope.tenant(), scope.branch());
    }

    /** Inventory receipt serialization is a distinct boundary; inventory staff need not hold POS_VIEW. */
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void lockInventoryOutlet(Scope s){
        authorizeInternalScope(s,"INVENTORY_RECEIVE");
        one("SELECT id FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",s.tenant,s.branch);
    }
    public record ReceiptAllocation(long number,boolean invoiceRequired,String outlet) {}
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public ReceiptAllocation allocateReceipt(Scope s){
        authorizeInternalScope(s,"POS_SALE_CREATE","POS_TENDER_MANUAL_VERIFY");
        return allocateReceiptInternal(s);
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public ReceiptAllocation allocateReceiptForCustomer(long tenant,long branch,long customer,String orderId){
        var context=authContext.current();
        if(!context.isCustomer()||customers==null||customers.resolve(context.username())!=customer)
            throw new ResponseStatusException(FORBIDDEN,"Authenticated customer ownership required");
        Boolean owned=db.queryForObject("SELECT COUNT(*)>0 FROM orders WHERE tenant_id=? AND id=? AND customer_id=? AND stock_branch_id=? AND sales_channel='ONLINE' AND status='DRAFT'",
            Boolean.class,tenant,orderId,customer,branch);
        if(!Boolean.TRUE.equals(owned))throw new ResponseStatusException(NOT_FOUND,"Customer order unavailable");
        return allocateReceiptInternal(new Scope(tenant,branch,"customer:"+customer));
    }
    private ReceiptAllocation allocateReceiptInternal(Scope s){
        var branch=one("SELECT * FROM branches WHERE tenant_id=? AND id=? FOR UPDATE",s.tenant,s.branch);
        long number=((Number)branch.get("receipt_sequence")).longValue()+1;
        db.update("UPDATE branches SET receipt_sequence=? WHERE tenant_id=? AND id=?",number,s.tenant,s.branch);
        return new ReceiptAllocation(number,Boolean.TRUE.equals(branch.get("invoice_required")),(String)branch.get("name"));
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void draftAudit(Scope s,String action,String id){
        if("RECEIPT_REPRINT".equals(action))
            throw new ResponseStatusException(BAD_REQUEST,"Receipt copy reason required");
        authorizeDraftAudit(s,action);
        audit(s,action,id);
    }

    private void authorizeDraftAudit(Scope s,String action){
        if("TENDER_RECORD".equals(action)){
            authorize(s,s.cashier(),"POS_SALE_CREATE");
            var context=authContext.current();
            if(!context.hasAnyPermission("POS_TENDER_CASH_RECORD","POS_TENDER_EXTERNAL_RECORD"))
                throw new ResponseStatusException(FORBIDDEN,"Tender recording permission required");
            return;
        }
        if("SALE_COMPLETE".equals(action)||"INVOICE_ISSUE".equals(action)){
            authorizeInternalScope(s,"POS_SALE_CREATE","POS_TENDER_MANUAL_VERIFY");
            return;
        }
        String permission=switch(action){
            case "DRAFT_RESERVE","CUSTOMER_ASSOCIATION_REQUEST"->"POS_SALE_CREATE";
            case "DRAFT_CANCEL"->"POS_SALE_CANCEL";
            case "BUYER_SNAPSHOT_VIEW"->"POS_RECEIPT_VIEW";
            case "REGISTER_CREATE"->"POS_SETTINGS_MANAGE";
            case "DISCOUNT_POLICY_UPDATE"->"POS_DISCOUNT_OVERRIDE";
            case "TERMINAL_TENDER_UNKNOWN","TERMINAL_PROVIDER_RECONCILE"->"POS_TENDER_EXTERNAL_RECORD";
            case "RECEIPT_REPRINT","GUEST_RECEIPT_CODE_ISSUE"->"POS_RECEIPT_REPRINT";
            case "TERMINAL_TENDER_CONFIRM","TERMINAL_TENDER_FAIL"->"POS_TENDER_MANUAL_VERIFY";
            default->throw new ResponseStatusException(FORBIDDEN,"Unsupported POS audit action");
        };
        authorize(s,s.cashier(),permission);
    }
    public record DraftAuditEvidence(String reason,String reference,BigDecimal amount,
            String correlationId,String before,String after) {
        public DraftAuditEvidence(String reason){this(reason,null,null,null,null,null);}
    }

    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void draftAudit(Scope s,String action,String id,DraftAuditEvidence evidence){
        authorizeDraftAudit(s,action);
        String reason=evidence.reason();
        if(reason==null||reason.isBlank()||reason.length()>250||("RECEIPT_REPRINT".equals(action)&&reason.codePoints().anyMatch(Character::isISOControl)))
            throw new ResponseStatusException(BAD_REQUEST,"POS audit reason required (1-250 plain characters)");
        audit(s,action,id,evidence);
    }
    @Transactional(propagation=org.springframework.transaction.annotation.Propagation.MANDATORY)
    public void customerDraftAudit(long tenant,long branch,long customer,String action,String id){
        var context=authContext.current();
        if(!context.isCustomer()||customers==null||customers.resolve(context.username())!=customer)
            throw new ResponseStatusException(FORBIDDEN,"Authenticated customer ownership required");
        Boolean owned;
        if("CUSTOMER_RECEIPT_COPY".equals(action)){
            owned=db.queryForObject("SELECT COUNT(*)>0 FROM orders WHERE tenant_id=? AND id=? AND customer_id=? AND stock_branch_id=? AND sales_channel IN ('ONLINE','IN_STORE') AND status='PAID'",
                Boolean.class,tenant,id,customer,branch);
        }else{
            String channel,status;
            switch(action){
                case "MOCK_ONLINE_PAYMENT"->{channel="ONLINE";status="PAID";}
                case "CUSTOMER_ASSOCIATION_APPROVE"->{channel="IN_STORE";status="DRAFT";}
                case "CUSTOMER_BUYER_SNAPSHOT_VIEW"->{channel="IN_STORE";status="PAID";}
                default->throw new ResponseStatusException(FORBIDDEN,"Unsupported customer audit action");
            }
            owned=db.queryForObject("SELECT COUNT(*)>0 FROM orders WHERE tenant_id=? AND id=? AND customer_id=? AND stock_branch_id=? AND sales_channel=? AND status=?",
                Boolean.class,tenant,id,customer,branch,channel,status);
        }
        if(!Boolean.TRUE.equals(owned))throw new ResponseStatusException(NOT_FOUND,"Receipt unavailable");
        audit(new Scope(tenant,branch,"customer:"+customer),action,id);
    }
    public record CloseResult(String sessionId,long registerId,String cashier,String state,String requestId,
        BigDecimal expectedCash,BigDecimal countedCash,BigDecimal variance,String varianceReason,
        String reviewedBy,String reviewReason) {}
    private CloseResult closeResult(java.sql.ResultSet r,int row) throws java.sql.SQLException {
        return new CloseResult(r.getString("id"),r.getLong("register_id"),r.getString("cashier"),r.getString("state"),
            r.getString("close_request_id"),r.getBigDecimal("expected_cash"),r.getBigDecimal("counted_cash"),
            r.getBigDecimal("cash_variance"),com.saumya.pos.shared.PosDiagnosticText.mask(r.getString("variance_reason")),
            r.getString("reviewed_by"),com.saumya.pos.shared.PosDiagnosticText.mask(r.getString("review_reason")));
    }
    private CloseResult closeStatusInternal(Scope s,String id) {
        return db.query("SELECT p.* FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=?",
            this::closeResult,s.tenant,s.branch,s.cashier,id).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND));
    }
    public CloseResult closeStatus(Scope s,String id) {
        requireAssignedRegisterScope(s,"POS_VIEW");
        return closeStatusInternal(s,id);
    }
    @Transactional public CloseResult close(Scope s,String id,BigDecimal counted) { return close(s,id,counted,null); }
    @Transactional public CloseResult close(Scope s,String id,BigDecimal counted,String reason) {
        return close(s,id,counted,reason,null);
    }
    @Transactional public CloseResult close(Scope s,String id,BigDecimal counted,String reason,String requestId) {
        authorize(s,s.cashier(),"POS_SESSION_CLOSE");
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        var shift=one("SELECT p.* FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=? FOR UPDATE",s.tenant,s.branch,s.cashier,id);
        String normalized=reason==null||reason.isBlank()?null:reason.strip();
        if(requestId!=null) {
            var reviewed=db.queryForList("SELECT counted_cash,variance_reason FROM pos_shift_reviews WHERE tenant_id=? AND session_id=? AND close_request_id=?",s.tenant,id,requestId);
            if(!reviewed.isEmpty()) {
                if(counted.compareTo((BigDecimal)reviewed.getFirst().get("counted_cash"))!=0||!Objects.equals(normalized,reviewed.getFirst().get("variance_reason")))
                    fail("Close request ID already used with different count or reason");
                return closeStatusInternal(s,id);
            }
        }
        if(!"OPEN".equals(shift.get("state"))) {
            if((requestId==null||requestId.equals(shift.get("close_request_id")))&&counted.compareTo((BigDecimal)shift.get("counted_cash"))==0&&Objects.equals(normalized,shift.get("variance_reason")))
                return closeStatusInternal(s,id);
            fail("Close count is already frozen; supervisor review or a new corrected count is required");
        }
        BigDecimal expected=reconciliationInternal(s,id).expectedCash(),variance=counted.subtract(expected);
        if(!db.queryForList("SELECT order_reference FROM pos_active_drafts WHERE tenant_id=? AND branch_id=? AND cashier=? AND session_id=? FOR UPDATE",s.tenant,s.branch,s.cashier,id).isEmpty())fail("Resolve reserved draft sales before closing the session");
        if(variance.signum()!=0&&normalized==null)throw new ResponseStatusException(BAD_REQUEST,"A variance reason is required");
        String state=variance.signum()==0?"CLOSED":"CLOSING";
        String closeRequest=requestId==null?UUID.randomUUID().toString():requestId;
        db.update("UPDATE pos_sessions SET state=?,expected_cash=?,counted_cash=?,cash_variance=?,variance_reason=?,close_request_id=?,close_requested_at=CURRENT_TIMESTAMP,reviewed_by=NULL,review_reason=NULL,reviewed_at=NULL,closed_at=CASE WHEN ?='CLOSED' THEN CURRENT_TIMESTAMP ELSE NULL END WHERE tenant_id=? AND id=?",
            state,expected,counted,variance,normalized,closeRequest,state,s.tenant,id);
        audit(s,state.equals("CLOSED")?"SESSION_CLOSE":"SHIFT_VARIANCE_SUBMIT",id,id,
            shift.get("register_id").toString(),counted,normalized==null?"Drawer count matched expected cash":normalized,
            closeRequest,"OPEN",state);
        return closeStatus(s,id);
    }
    @Transactional public List<CloseResult> pendingVariances(Scope s) {
        requireAssignedRegisterScope(s,"POS_SHIFT_VARIANCE_APPROVE");
        var rows=db.query("""
            SELECT p.* FROM pos_sessions p
            JOIN employee_register_assignments a
              ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=? AND a.register_id=p.register_id AND a.active=TRUE
            WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier<>? AND p.state='CLOSING'
            ORDER BY p.close_requested_at,p.id
            """,this::closeResult,s.cashier,s.tenant,s.branch,s.cashier);
        audit(s,"SHIFT_REVIEW_LIST",Long.toString(s.branch));
        return rows;
    }
    public enum ReviewAction { APPROVE, RETURN_FOR_CORRECTION }
    @Transactional public Map<String,Object> reviewVariance(Scope s,String id,String requestId,String reason,ReviewAction action) {
        requireAssignedRegisterScope(s,"POS_SHIFT_VARIANCE_APPROVE");
        var shift=one("SELECT * FROM pos_sessions WHERE tenant_id=? AND branch_id=? AND id=? FOR UPDATE",s.tenant,s.branch,id);
        if(s.cashier.equals(shift.get("cashier")))throw new ResponseStatusException(FORBIDDEN,"A different supervisor must review the count");
        requireAssignedRegister(s,((Number)shift.get("register_id")).longValue());
        var previous=db.queryForList("SELECT * FROM pos_shift_reviews WHERE tenant_id=? AND session_id=? AND close_request_id=?",s.tenant,id,requestId);
        String normalized=reason.strip();
        if(!previous.isEmpty()) {
            var decision=previous.getFirst();
            if(!s.cashier.equals(decision.get("reviewer"))||!action.name().equals(decision.get("decision"))||!normalized.equals(decision.get("reason")))
                fail("This close request already has a different review decision");
            return reviewView(decision);
        }
        if(!"CLOSING".equals(shift.get("state"))||!requestId.equals(shift.get("close_request_id")))fail("Close request is no longer awaiting this review");
        db.update("INSERT INTO pos_shift_reviews(id,tenant_id,branch_id,cashier,session_id,close_request_id,reviewer,decision,reason,variance_reason,expected_cash,counted_cash,cash_variance) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            UUID.randomUUID().toString(),s.tenant,s.branch,shift.get("cashier"),id,requestId,s.cashier,action.name(),normalized,
            shift.get("variance_reason"),shift.get("expected_cash"),shift.get("counted_cash"),shift.get("cash_variance"));
        if(action==ReviewAction.APPROVE) {
            db.update("UPDATE pos_sessions SET state='CLOSED',reviewed_by=?,review_reason=?,reviewed_at=CURRENT_TIMESTAMP,closed_at=CURRENT_TIMESTAMP WHERE tenant_id=? AND id=?",
                s.cashier,normalized,s.tenant,id);
        }else{
            db.update("UPDATE pos_sessions SET state='OPEN',expected_cash=NULL,counted_cash=NULL,cash_variance=NULL,variance_reason=NULL,close_request_id=NULL,close_requested_at=NULL,reviewed_by=?,review_reason=?,reviewed_at=CURRENT_TIMESTAMP WHERE tenant_id=? AND id=?",s.cashier,normalized,s.tenant,id);
        }
        boolean approved=action==ReviewAction.APPROVE;
        audit(s,approved?"SHIFT_VARIANCE_APPROVE":"SHIFT_VARIANCE_RETURN",id,id,
            shift.get("register_id").toString(),(BigDecimal)shift.get("counted_cash"),normalized,
            requestId,"CLOSING",approved?"CLOSED":"OPEN");
        return reviewView(one("SELECT * FROM pos_shift_reviews WHERE tenant_id=? AND session_id=? AND close_request_id=?",s.tenant,id,requestId));
    }

    private Map<String,Object> reviewView(Map<String,Object> row){
        var view=new LinkedHashMap<>(row);
        for(String key:List.of("reason","variance_reason"))
            view.put(key,com.saumya.pos.shared.PosDiagnosticText.mask((String)row.get(key)));
        return view;
    }
    @Transactional
    public Map<String,Object> cashMovement(Scope s, String sessionId, String key, CashMovement request) {
        authorize(s,s.cashier(),"POS_"+request.type().name());
        catalogue.requirePosStockLocation(s.tenant(),s.branch());
        if(key==null || !key.matches("[A-Za-z0-9_-]{8,80}"))
            throw new ResponseStatusException(BAD_REQUEST,"Valid Idempotency-Key required");
        // The same session lock protects sales, closing and all drawer movements.
        var shift=one("SELECT p.state,p.register_id FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=? FOR UPDATE",
            s.tenant,s.branch,s.cashier,sessionId);
        String reason=request.reason().strip();
        var existing=db.queryForList("SELECT * FROM pos_cash_movements WHERE tenant_id=? AND session_id=? AND idempotency_key=? FOR UPDATE",
            s.tenant,sessionId,key);
        // An acknowledged retry is safe even after closing; no closed-session data is changed.
        if(!existing.isEmpty()) {
            var row=existing.getFirst();
            if(!request.type().name().equals(row.get("movement_type")) ||
                request.amount().compareTo((BigDecimal)row.get("amount"))!=0 || !reason.equals(row.get("reason")))
                fail("Idempotency key already used for a different cash movement");
            return movementView(row);
        }
        if(!"OPEN".equals(shift.get("state"))) fail("Session is closed");
        BigDecimal before=reconciliationInternal(s,sessionId).expectedCash();
        boolean cashIn=request.type()==MovementType.CASH_IN;
        if(!cashIn && request.amount().compareTo(before)>0)
            fail("Cash removal exceeds expected drawer cash");
        String id=UUID.randomUUID().toString();
        db.update("INSERT INTO pos_cash_movements(id,tenant_id,branch_id,cashier,session_id,movement_type,amount,reason,idempotency_key) VALUES(?,?,?,?,?,?,?,?,?)",
            id,s.tenant,s.branch,s.cashier,sessionId,request.type().name(),request.amount(),reason,key);
        BigDecimal after=cashIn?before.add(request.amount()):before.subtract(request.amount());
        audit(s,request.type().name(),id,sessionId,shift.get("register_id").toString(),
            request.amount(),reason,key,before.toPlainString(),after.toPlainString());
        return movementView(movement(s,sessionId,id));
    }
    private Map<String,Object> movementView(Map<String,Object> row) {
        Map<String,Object> view=new LinkedHashMap<>();
        for(String field:List.of("id","movement_type","amount","cashier","created_at"))
            view.put(field,row.get(field));
        view.put("reason",com.saumya.pos.shared.PosDiagnosticText.mask((String)row.get("reason")));
        return view;
    }
    private Map<String,Object> movement(Scope s,String sessionId,String id) {
        return one("SELECT id,movement_type,amount,reason,cashier,created_at FROM pos_cash_movements WHERE tenant_id=? AND session_id=? AND id=?",
            s.tenant,sessionId,id);
    }
    @Transactional
    public Reconciliation reconciliation(Scope s,String id) {
        requireAssignedRegisterScope(s,"POS_VIEW");
        return reconciliationInternal(s,id);
    }
    public record DrawerReview(String cashier,long registerId,Reconciliation drawer) {}

    @Transactional
    public DrawerReview reviewDrawer(Scope reviewer,String sessionId) {
        authorize(reviewer,reviewer.cashier(),"POS_VIEW","POS_REPORT_VIEW");
        catalogue.requirePosStockLocation(reviewer.tenant(),reviewer.branch());
        var shift=one("""
            SELECT p.cashier,p.register_id
            FROM pos_sessions p
            JOIN employee_register_assignments assignment
              ON assignment.tenant_id=p.tenant_id AND assignment.branch_id=p.branch_id
             AND assignment.register_id=p.register_id AND assignment.username=? AND assignment.active=TRUE
            WHERE p.tenant_id=? AND p.branch_id=? AND p.id=?
            FOR UPDATE
            """,reviewer.cashier(),reviewer.tenant(),reviewer.branch(),sessionId);
        String cashier=(String)shift.get("cashier");
        var drawer=reconciliationInternal(new Scope(reviewer.tenant(),reviewer.branch(),cashier),sessionId);
        audit(reviewer,"SUPERVISOR_DRAWER_VIEW",sessionId);
        return new DrawerReview(cashier,((Number)shift.get("register_id")).longValue(),drawer);
    }

    private Reconciliation reconciliationInternal(Scope s,String id) {
        var shift=one("SELECT p.state,p.opening_float,p.counted_cash,p.register_id FROM pos_sessions p JOIN employee_register_assignments a ON a.tenant_id=p.tenant_id AND a.branch_id=p.branch_id AND a.username=p.cashier AND a.register_id=p.register_id AND a.active=TRUE WHERE p.tenant_id=? AND p.branch_id=? AND p.cashier=? AND p.id=? FOR UPDATE",
            s.tenant,s.branch,s.cashier,id);
        var sales=db.queryForList("SELECT cash_received,change_given FROM pos_drawer_tenders WHERE tenant_id=? AND branch_id=? AND session_id=? ORDER BY id FOR UPDATE",s.tenant,s.branch,id);
        var refunds=db.queryForList("SELECT amount FROM pos_cash_refunds WHERE tenant_id=? AND branch_id=? AND session_id=? AND refund_method='CASH' ORDER BY id FOR UPDATE",s.tenant,s.branch,id);
        var movements=db.queryForList("SELECT id,movement_type,amount,reason,cashier,created_at FROM pos_cash_movements WHERE tenant_id=? AND branch_id=? AND session_id=? ORDER BY created_at,id FOR UPDATE",
            s.tenant,s.branch,id);
        BigDecimal cashIn=BigDecimal.ZERO,cashOut=BigDecimal.ZERO,drops=BigDecimal.ZERO;
        for(var row:movements) {
            BigDecimal amount=(BigDecimal)row.get("amount");
            switch(MovementType.valueOf((String)row.get("movement_type"))) {
                case CASH_IN -> cashIn=cashIn.add(amount);
                case CASH_OUT -> cashOut=cashOut.add(amount);
                case SAFE_DROP -> drops=drops.add(amount);
            }
        }
        BigDecimal opening=(BigDecimal)shift.get("opening_float"),received=BigDecimal.ZERO,change=BigDecimal.ZERO,cashRefunds=BigDecimal.ZERO;
        for(var sale:sales){received=received.add((BigDecimal)sale.get("cash_received"));change=change.add((BigDecimal)sale.get("change_given"));}
        for(var refund:refunds)cashRefunds=cashRefunds.add((BigDecimal)refund.get("amount"));
        BigDecimal applied=received.subtract(change);
        BigDecimal expected=opening.add(applied).add(cashIn).subtract(cashOut).subtract(drops).subtract(cashRefunds);
        BigDecimal counted=(BigDecimal)shift.get("counted_cash");
        return new Reconciliation(id,(String)shift.get("state"),opening,received,change,applied,cashIn,cashOut,drops,expected,counted,
            counted==null?null:counted.subtract(expected),movements.stream().map(this::movementView).toList(),cashRefunds);
    }
    private Map<String,Object> one(String sql,Object...args) {
        return db.queryForList(sql,args).stream().findFirst().orElseThrow(()->new ResponseStatusException(NOT_FOUND,"Resource unavailable"));
    }
    
    private void audit(Scope s, String action, String id) {
        audit(s, action, id, new DraftAuditEvidence("POS action: " + action));
    }

    private void audit(Scope s, String action, String id, DraftAuditEvidence evidence) {
        var order = db.queryForList(
                """
                        SELECT session_id,total,status FROM orders
                        WHERE tenant_id=? AND id=? AND (branch_id=? OR (branch_id IS NULL AND stock_branch_id=?))
                        """, s.tenant, id, s.branch, s.branch
        ).stream().findFirst().orElse(null);
        String sessionId=order==null?id:(String)order.get("session_id");
        var session=db.queryForList(
            "SELECT id,register_id,state FROM pos_sessions WHERE tenant_id=? AND branch_id=? AND id=?",
            s.tenant,s.branch,sessionId).stream().findFirst().orElse(null);
        String state=order!=null?(String)order.get("status"):session!=null?(String)session.get("state"):null;
        String before=switch(action){
            case "DRAFT_RESERVE"->null;
            case "SALE_COMPLETE","DRAFT_CANCEL"->"DRAFT";
            default->state;
        };
        String reference=evidence.reference()!=null?evidence.reference():session==null?null:session.get("register_id").toString();
        BigDecimal amount=evidence.amount()!=null?evidence.amount():order==null?null:(BigDecimal)order.get("total");
        String after=switch(action){
            case "SALE_COMPLETE","INVOICE_ISSUE"->"PAID";
            default->state;
        };
        audit(s,action,id,session==null?null:sessionId,reference,amount,evidence.reason().strip(),
            evidence.correlationId()==null?UUID.randomUUID().toString():evidence.correlationId(),
            evidence.before()==null?before:evidence.before(),evidence.after()==null?after:evidence.after());
    }

    private void audit(Scope s,String action,String id,String session,String terminal,BigDecimal amount,
            String reason,String correlation,String before,String after) {
        db.update(
                """
                        INSERT INTO pos_audit(id,tenant_id,actor,action,resource_id,branch_id,session_id,
                            terminal_reference,amount,reason,correlation_id,before_state,after_state)
                        VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)
                        """, UUID.randomUUID().toString(), s.tenant, s.cashier, action, id, s.branch,
                session, terminal, amount, com.saumya.pos.shared.PosDiagnosticText.mask(reason), correlation, before, after
        );
    }
    
    private void fail(String message) {
        throw new ResponseStatusException(CONFLICT, message);
    }
}
