package com.saumya.pos.procurement;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.inventory.StockReceivingService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.inventory.StockReceivingService.Input;
import com.saumya.pos.security.AuthorizationContext;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/**
 * Tenant- and branch-bound procurement application service. Package-private
 * entry points are exposed only through ProcurementController; each entry
 * point repeats persisted-permission checks before JDBC/catalogue/stock access.
 */
@Service
class ProcurementService {
    private static final Set<String> PO_STATUSES = Set.of(
        "DRAFT","SUBMITTED","APPROVED","ORDERED","PARTIALLY_RECEIVED","CLOSED","CANCELLED");
    private static final Set<String> OPEN_PO_STATUSES = Set.of(
        "DRAFT","SUBMITTED","APPROVED","ORDERED","PARTIALLY_RECEIVED");
    private final JdbcTemplate jdbc;
    private final AuthorizationContext authorization;
    private final CatalogService catalog;
    private final StockReceivingService receiving;
    private final PosService pos;
    private final ObjectMapper json;
    private final Clock clock;

    ProcurementService(JdbcTemplate jdbc,AuthorizationContext authorization,CatalogService catalog,
            StockReceivingService receiving,PosService pos,ObjectMapper json,Clock clock) {
        this.jdbc=jdbc;this.authorization=authorization;this.catalog=catalog;
        this.receiving=receiving;this.pos=pos;this.json=json;this.clock=clock;
    }

    private AuthorizationContext.Context guard(String... permissions) {
        if(authorization==null)throw new ResponseStatusException(UNAUTHORIZED,"Procurement authorization context unavailable");
        var actor=authorization.current();
        actor.requireVendorMembership();
        if(actor.tenantId()==null||actor.branchId()==null)
            throw new ResponseStatusException(FORBIDDEN,"Active tenant and branch assignment required");
        for(String permission:permissions)actor.requirePermission(permission);
        return actor;
    }

    private String required(String value,int max,String label) {
        String normalized=value==null?"":value.strip();
        if(normalized.isBlank()||normalized.length()>max
            ||normalized.codePoints().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST,label+" must contain 1 to "+max+" printable characters");
        return normalized;
    }

    private String optional(String value,int max,String label) {
        if(value==null||value.isBlank())return null;
        String normalized=value.strip();
        if(normalized.length()>max||normalized.codePoints().anyMatch(Character::isISOControl))
            throw new ResponseStatusException(BAD_REQUEST,label+" is too long or contains control characters");
        return normalized;
    }

    private int page(int value,String label) {
        if(value<0||value>10000)throw new ResponseStatusException(BAD_REQUEST,label+" is outside the supported range");
        return value;
    }
    private int size(int value) {
        if(value<1||value>100)throw new ResponseStatusException(BAD_REQUEST,"Page size must be between 1 and 100");
        return value;
    }
    private String search(String value) {
        return optional(value,100,"Search text");
    }
    private String statusFilter(String value,Set<String> allowed) {
        String state=optional(value,32,"Status");
        if(state==null)return null;
        state=state.toUpperCase(Locale.ROOT);
        if(!allowed.contains(state))throw new ResponseStatusException(BAD_REQUEST,"Unsupported status filter");
        return state;
    }
    private Timestamp now() { return Timestamp.from(clock.instant()); }
    private Instant instant(Map<String,Object> row,String field) {
        Object value=row.get(field);
        if(value instanceof Timestamp timestamp)return timestamp.toInstant();
        if(value instanceof java.util.Date date)return date.toInstant();
        if(value instanceof Instant i)return i;
        return null;
    }
    private String date(Map<String,Object> row,String field) {
        Object value=row.get(field);
        return value==null?null:String.valueOf(value);
    }
    private long number(Map<String,Object> row,String field) {
        Object value=row.get(field);
        return value instanceof Number n?n.longValue():0L;
    }
    private String text(Map<String,Object> row,String field) {
        Object value=row.get(field);
        return value==null?null:String.valueOf(value);
    }
    private String snapshot(Object value) {
        try { return json.copy().findAndRegisterModules().writeValueAsString(value); }
        catch(JsonProcessingException error) { throw new IllegalStateException("Unable to serialize immutable audit snapshot",error); }
    }
    private String sha256(String value) {
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest(value.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch(Exception error) { throw new IllegalStateException("SHA-256 is unavailable",error); }
    }

    private Map<String,Object> supplierRow(AuthorizationContext.Context actor,String id,boolean lock) {
        String supplierId=required(id,36,"Supplier ID");
        List<Map<String,Object>> rows=lock
            ?jdbc.queryForList("""
                SELECT * FROM suppliers WHERE tenant_id=? AND id=? FOR UPDATE
                """,actor.tenantId(),supplierId)
            :jdbc.queryForList("""
                SELECT * FROM suppliers WHERE tenant_id=? AND id=?
                """,actor.tenantId(),supplierId);
        if(rows.isEmpty())throw new ResponseStatusException(NOT_FOUND,"Supplier unavailable");
        return rows.getFirst();
    }
    /**
     * Read-only supplier users may see business contact data, but tax identifiers
     * and internal notes are limited to users with the supplier-management grant.
     */
    private SupplierView supplierViewForActor(Map<String,Object> row,AuthorizationContext.Context actor) {
        SupplierView view=supplierView(row);
        if(actor.hasPermission("SUPPLIER_MANAGE"))return view;
        return new SupplierView(view.id(),view.name(),view.contactName(),view.email(),view.phone(),
            view.addressLine1(),view.addressLine2(),view.city(),view.region(),view.postalCode(),
            view.countryCode(),null,null,view.paymentTerms(),null,view.status(),view.version(),
            view.createdAt(),view.updatedAt());
    }

    private String protectSupplierAuditSnapshot(String state,AuthorizationContext.Context actor) {
        if(state==null||actor.hasPermission("SUPPLIER_MANAGE"))return state;
        try {
            var root=json.readTree(state);
            if(root instanceof com.fasterxml.jackson.databind.node.ObjectNode object) {
                object.putNull("taxIdentifierType");
                object.putNull("taxIdentifierValue");
                object.putNull("internalNotes");
            }
            return json.writeValueAsString(root);
        } catch(Exception error) {
            throw new IllegalStateException("Unable to redact supplier audit snapshot",error);
        }
    }

    private SupplierView supplierView(Map<String,Object> row) {
        return new SupplierView(text(row,"id"),text(row,"name"),text(row,"contact_name"),text(row,"email"),
            text(row,"phone"),text(row,"address_line1"),text(row,"address_line2"),text(row,"city"),
            text(row,"region"),text(row,"postal_code"),text(row,"country_code"),
            text(row,"tax_identifier_type"),text(row,"tax_identifier_value"),text(row,"payment_terms"),
            text(row,"internal_notes"),text(row,"status"),number(row,"version"),instant(row,"created_at"),
            instant(row,"updated_at"));
    }
    private void supplierAudit(AuthorizationContext.Context actor,String supplierId,String type,String reason,
            Object before,Object after) {
        jdbc.update("""
            INSERT INTO supplier_audit_events(id,tenant_id,supplier_id,actor_username,event_type,
              reason,before_state,after_state,occurred_at)
            VALUES(?,?,?,?,?,?,?,?,?)
            """,UUID.randomUUID().toString(),actor.tenantId(),supplierId,actor.username(),type,reason,
            before==null?null:snapshot(before),snapshot(after),now());
    }
    private List<ProcurementAuditView> supplierAudit(AuthorizationContext.Context actor,String supplierId) {
        return jdbc.query("""
            SELECT event_type,actor_username,reason,before_state,after_state,occurred_at
            FROM supplier_audit_events WHERE tenant_id=? AND supplier_id=?
            ORDER BY occurred_at DESC,id DESC LIMIT 100
            """,(rs,n)->new ProcurementAuditView(rs.getString(1),rs.getString(2),rs.getString(3),
                protectSupplierAuditSnapshot(rs.getString(4),actor),protectSupplierAuditSnapshot(rs.getString(5),actor),
                rs.getTimestamp(6).toInstant()),actor.tenantId(),supplierId);
    }

    SupplierPage suppliers(String query,String requestedStatus,int page,int size) {
        var actor=guard("SUPPLIER_VIEW");
        int p=page(page,"Page"),s=size(size);
        String q=search(query),status=statusFilter(requestedStatus,Set.of("ACTIVE","INACTIVE"));
        String pattern=q==null?null:"%"+q.toLowerCase(Locale.ROOT)+"%";
        Long total=jdbc.queryForObject("""
            SELECT COUNT(*) FROM suppliers
            WHERE tenant_id=? AND (? IS NULL OR status=?) AND
              (? IS NULL OR LOWER(name) LIKE ? OR LOWER(COALESCE(contact_name,'')) LIKE ?
                OR LOWER(COALESCE(email,'')) LIKE ? OR LOWER(COALESCE(phone,'')) LIKE ?)
            """,Long.class,actor.tenantId(),status,status,pattern,pattern,pattern,pattern,pattern);
        List<Map<String,Object>> rows=jdbc.queryForList("""
            SELECT * FROM suppliers
            WHERE tenant_id=? AND (? IS NULL OR status=?) AND
              (? IS NULL OR LOWER(name) LIKE ? OR LOWER(COALESCE(contact_name,'')) LIKE ?
                OR LOWER(COALESCE(email,'')) LIKE ? OR LOWER(COALESCE(phone,'')) LIKE ?)
            ORDER BY name,id LIMIT ? OFFSET ?
            """,actor.tenantId(),status,status,pattern,pattern,pattern,pattern,pattern,s,p*s);
        return new SupplierPage(rows.stream().map(row->supplierViewForActor(row,actor)).toList(),p,s,total==null?0:total,
            total==null?0:(int)Math.ceil((double)total/s));
    }

    SupplierDetailView supplier(String id) {
        var actor=guard("SUPPLIER_VIEW");
        var row=supplierRow(actor,id,false);
        var view=supplierViewForActor(row,actor);
        return new SupplierDetailView(view,actor.hasPermission("PRODUCT_VIEW")?supplierProducts(id):List.of(),supplierAudit(actor,id));
    }

    private record NormalizedSupplier(String name,String contactName,String email,String phone,
        String addressLine1,String addressLine2,String city,String region,String postalCode,String countryCode,
        String taxType,String taxValue,String paymentTerms,String notes) {}
    private NormalizedSupplier normalizeSupplier(ProcurementController.SupplierWriteRequest request) {
        String name=required(request.name(),180,"Supplier name");
        String contact=optional(request.contactName(),120,"Contact name");
        String email=optional(request.email(),254,"Email");
        if(email!=null&&!email.matches("(?i)^[A-Z0-9._%+-]+@[A-Z0-9.-]+\\.[A-Z]{2,}$"))
            throw new ResponseStatusException(BAD_REQUEST,"A valid supplier email address is required");
        String phone=optional(request.phone(),40,"Phone");
        String line1=optional(request.addressLine1(),180,"Address line 1");
        String line2=optional(request.addressLine2(),180,"Address line 2");
        String city=optional(request.city(),100,"City");
        String region=optional(request.region(),100,"State or region");
        String postal=optional(request.postalCode(),30,"Postal code");
        String country=optional(request.countryCode(),2,"Country code");
        if(country!=null&&!country.matches("(?i)^[A-Z]{2}$"))
            throw new ResponseStatusException(BAD_REQUEST,"Country code must be a two-letter ISO code");
        if(country!=null)country=country.toUpperCase(Locale.ROOT);
        String taxType=optional(request.taxIdentifierType(),16,"Tax identifier type");
        String taxValue=optional(request.taxIdentifierValue(),64,"Tax identifier");
        if((taxType==null)!=(taxValue==null))
            throw new ResponseStatusException(BAD_REQUEST,"Tax identifier type and value must be supplied together");
        if(taxType!=null){
            taxType=taxType.toUpperCase(Locale.ROOT);
            if(!Set.of("GSTIN","PAN","VAT","OTHER").contains(taxType))
                throw new ResponseStatusException(BAD_REQUEST,"Unsupported tax identifier type");
            if(!taxValue.matches("(?i)^[A-Z0-9][A-Z0-9 ./_-]{0,63}$"))
                throw new ResponseStatusException(BAD_REQUEST,"Tax identifier contains unsupported characters");
        }
        return new NormalizedSupplier(name,contact,email,phone,line1,line2,city,region,postal,country,
            taxType,taxValue,optional(request.paymentTerms(),100,"Payment terms"),
            optional(request.internalNotes(),2000,"Internal notes"));
    }

    @Transactional
    SupplierView createSupplier(ProcurementController.SupplierWriteRequest request) {
        var actor=guard("SUPPLIER_MANAGE");
        if(request==null)throw new ResponseStatusException(BAD_REQUEST,"Supplier details are required");
        var normalized=normalizeSupplier(request);
        String reason=required(request.reason(),500,"Audit reason");
        String id=UUID.randomUUID().toString();
        Timestamp created=now();
        jdbc.update("""
            INSERT INTO suppliers(id,tenant_id,name,contact_name,email,phone,address_line1,address_line2,
              city,region,postal_code,country_code,tax_identifier_type,tax_identifier_value,payment_terms,
              internal_notes,status,version,created_by,updated_by,created_at,updated_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,'ACTIVE',0,?,?,?,?)
            """,id,actor.tenantId(),normalized.name(),normalized.contactName(),normalized.email(),normalized.phone(),
            normalized.addressLine1(),normalized.addressLine2(),normalized.city(),normalized.region(),
            normalized.postalCode(),normalized.countryCode(),normalized.taxType(),normalized.taxValue(),
            normalized.paymentTerms(),normalized.notes(),actor.username(),actor.username(),created,created);
        var createdRow=supplierRow(actor,id,false);
        supplierAudit(actor,id,"CREATED",reason,null,supplierView(createdRow));
        return supplierView(createdRow);
    }

    @Transactional
    SupplierView updateSupplier(String id,ProcurementController.SupplierWriteRequest request) {
        var actor=guard("SUPPLIER_MANAGE");
        if(request==null||request.expectedVersion()==null||request.expectedVersion()<0)
            throw new ResponseStatusException(BAD_REQUEST,"Supplier version is required");
        var before=supplierRow(actor,id,true);
        if(number(before,"version")!=request.expectedVersion())
            throw new ResponseStatusException(CONFLICT,"Supplier changed; reload before editing");
        var normalized=normalizeSupplier(request);
        String reason=required(request.reason(),500,"Audit reason");
        int changed=jdbc.update("""
            UPDATE suppliers SET name=?,contact_name=?,email=?,phone=?,address_line1=?,address_line2=?,
              city=?,region=?,postal_code=?,country_code=?,tax_identifier_type=?,tax_identifier_value=?,
              payment_terms=?,internal_notes=?,updated_by=?,updated_at=?,version=version+1
            WHERE tenant_id=? AND id=? AND version=?
            """,normalized.name(),normalized.contactName(),normalized.email(),normalized.phone(),
            normalized.addressLine1(),normalized.addressLine2(),normalized.city(),normalized.region(),
            normalized.postalCode(),normalized.countryCode(),normalized.taxType(),normalized.taxValue(),
            normalized.paymentTerms(),normalized.notes(),actor.username(),now(),actor.tenantId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Supplier changed; reload before editing");
        var after=supplierRow(actor,id,false);
        supplierAudit(actor,id,"UPDATED",reason,supplierView(before),supplierView(after));
        return supplierView(after);
    }

    @Transactional
    SupplierView setSupplierStatus(String id,ProcurementController.SupplierStatusRequest request) {
        var actor=guard("SUPPLIER_MANAGE");
        if(request==null||request.expectedVersion()<0)
            throw new ResponseStatusException(BAD_REQUEST,"Supplier version and status are required");
        var before=supplierRow(actor,id,true);
        if(number(before,"version")!=request.expectedVersion())
            throw new ResponseStatusException(CONFLICT,"Supplier changed; reload before updating status");
        String current=text(before,"status"),next=request.active()?"ACTIVE":"INACTIVE";
        String reason=required(request.reason(),500,"Audit reason");
        if(current.equals(next))return supplierView(before);
        if("INACTIVE".equals(next)){
            Integer open=jdbc.queryForObject("""
                SELECT COUNT(*) FROM purchase_orders
                WHERE tenant_id=? AND supplier_id=? AND status IN
                  ('DRAFT','SUBMITTED','APPROVED','ORDERED','PARTIALLY_RECEIVED')
                """,Integer.class,actor.tenantId(),id);
            if(open!=null&&open>0)
                throw new ResponseStatusException(CONFLICT,"Supplier has open purchase orders and cannot be deactivated");
        }
        int changed=jdbc.update("""
            UPDATE suppliers SET status=?,updated_by=?,updated_at=?,version=version+1
            WHERE tenant_id=? AND id=? AND version=?
            """,next,actor.username(),now(),actor.tenantId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Supplier changed; reload before updating status");
        var after=supplierRow(actor,id,false);
        supplierAudit(actor,id,next.equals("ACTIVE")?"ACTIVATED":"DEACTIVATED",reason,
            supplierView(before),supplierView(after));
        return supplierView(after);
    }

    List<SupplierProductView> supplierProducts(String supplierId) {
        var actor=guard("SUPPLIER_VIEW","PRODUCT_VIEW");
        var supplier=supplierRow(actor,supplierId,false);
        List<Map<String,Object>> mappings=jdbc.queryForList("""
            SELECT product_id,supplier_sku,preferred,active FROM supplier_products
            WHERE tenant_id=? AND supplier_id=? ORDER BY preferred DESC,product_id
            """,actor.tenantId(),text(supplier,"id"));
        List<SupplierProductView> result=new ArrayList<>();
        for(var mapping:mappings){
            var product=catalog.product(actor.tenantId(),number(mapping,"product_id"));
            result.add(new SupplierProductView(product.id(),product.sku(),product.name(),
                text(mapping,"supplier_sku"),Boolean.TRUE.equals(mapping.get("preferred")),
                Boolean.TRUE.equals(mapping.get("active"))));
        }
        return List.copyOf(result);
    }

    @Transactional
    SupplierProductView mapSupplierProduct(String supplierId,ProcurementController.SupplierProductRequest request) {
        var actor=guard("SUPPLIER_MANAGE","PRODUCT_VIEW");
        if(request==null||request.productId()<1)
            throw new ResponseStatusException(BAD_REQUEST,"A tenant-owned product is required");
        var supplier=supplierRow(actor,supplierId,true);
        if(!"ACTIVE".equals(text(supplier,"status")))
            throw new ResponseStatusException(CONFLICT,"An inactive supplier cannot receive product mappings");
        var product=catalog.product(actor.tenantId(),request.productId());
        String supplierSku=optional(request.supplierSku(),100,"Supplier SKU");
        String reason=required(request.reason(),500,"Audit reason");
        List<Map<String,Object>> prior=jdbc.queryForList("""
            SELECT supplier_sku,preferred,active FROM supplier_products
            WHERE tenant_id=? AND supplier_id=? AND product_id=? FOR UPDATE
            """,actor.tenantId(),supplierId,request.productId());
        Object before=prior.isEmpty()?null:prior.getFirst();
        if(prior.isEmpty()){
            jdbc.update("""
                INSERT INTO supplier_products(tenant_id,supplier_id,product_id,supplier_sku,preferred,
                  active,created_by,updated_by,created_at,updated_at)
                VALUES(?,?,?,?,?,?,?,?,?,?)
                """,actor.tenantId(),supplierId,request.productId(),supplierSku,request.preferred(),request.active(),
                actor.username(),actor.username(),now(),now());
        }else{
            jdbc.update("""
                UPDATE supplier_products SET supplier_sku=?,preferred=?,active=?,updated_by=?,updated_at=?
                WHERE tenant_id=? AND supplier_id=? AND product_id=?
                """,supplierSku,request.preferred(),request.active(),actor.username(),now(),
                actor.tenantId(),supplierId,request.productId());
        }
        List<Map<String,Object>> afterRows=jdbc.queryForList("""
            SELECT supplier_sku,preferred,active FROM supplier_products
            WHERE tenant_id=? AND supplier_id=? AND product_id=?
            """,actor.tenantId(),supplierId,request.productId());
        supplierAudit(actor,supplierId,prior.isEmpty()?"PRODUCT_MAPPED":"PRODUCT_UPDATED",reason,before,afterRows.getFirst());
        var row=afterRows.getFirst();
        return new SupplierProductView(product.id(),product.sku(),product.name(),text(row,"supplier_sku"),
            Boolean.TRUE.equals(row.get("preferred")),Boolean.TRUE.equals(row.get("active")));
    }

    List<ProcurementAuditView> supplierAuditHistory(String supplierId) {
        var actor=guard("SUPPLIER_VIEW");
        supplierRow(actor,supplierId,false);
        return supplierAudit(actor,supplierId);
    }

    private record NormalizedLine(long productId,String sku,String name,String supplierSku,
        int quantity,BigDecimal unitPrice,String notes) {}
    private List<NormalizedLine> normalizeLines(AuthorizationContext.Context actor,String supplierId,
            List<ProcurementController.PurchaseOrderLineRequest> requested) {
        if(requested==null||requested.isEmpty()||requested.size()>100)
            throw new ResponseStatusException(BAD_REQUEST,"A purchase order requires between 1 and 100 product lines");
        Set<Long> products=new HashSet<>();
        List<NormalizedLine> result=new ArrayList<>();
        for(var line:requested){
            if(line==null||line.productId()<1||line.quantity()<1||line.quantity()>1000000
                ||line.unitPrice()==null||line.unitPrice().compareTo(BigDecimal.ZERO)<0
                ||line.unitPrice().scale()>2||line.unitPrice().precision()>19)
                throw new ResponseStatusException(BAD_REQUEST,"Each line requires a positive product/quantity and a non-negative price with at most two decimals");
            if(!products.add(line.productId()))
                throw new ResponseStatusException(BAD_REQUEST,"A product may appear only once on a purchase order");
            var product=catalog.product(actor.tenantId(),line.productId());
            List<Map<String,Object>> mapping=jdbc.queryForList("""
                SELECT supplier_sku FROM supplier_products
                WHERE tenant_id=? AND supplier_id=? AND product_id=? AND active=TRUE
                """,actor.tenantId(),supplierId,line.productId());
            if(mapping.isEmpty())
                throw new ResponseStatusException(CONFLICT,"Every purchase order product must have an active supplier SKU mapping");
            String sku=required(product.sku(),100,"Product SKU");
            String name=required(product.name(),180,"Product name");
            String supplierSku=text(mapping.getFirst(),"supplier_sku");
            result.add(new NormalizedLine(line.productId(),sku,name,supplierSku,line.quantity(),
                line.unitPrice().setScale(2),optional(line.notes(),500,"Purchase order line notes")));
        }
        return List.copyOf(result);
    }

    private String validateDestination(AuthorizationContext.Context actor,String destinationType,Long warehouseId) {
        String type=required(destinationType,16,"Destination type").toUpperCase(Locale.ROOT);
        if("BRANCH".equals(type)){
            if(warehouseId!=null)throw new ResponseStatusException(BAD_REQUEST,"A branch destination must not include a warehouse ID");
            return type;
        }
        if(!"WAREHOUSE".equals(type)||warehouseId==null||warehouseId<1)
            throw new ResponseStatusException(BAD_REQUEST,"Choose a valid branch or warehouse destination");
        List<Long> visible=jdbc.query("""
            SELECT id FROM warehouses WHERE tenant_id=? AND branch_id=? AND id=? AND active=TRUE FOR UPDATE
            """,(rs,n)->rs.getLong(1),actor.tenantId(),actor.branchId(),warehouseId);
        if(visible.isEmpty())throw new ResponseStatusException(NOT_FOUND,"Warehouse unavailable for this branch");
        return type;
    }
    private String branchCurrency(AuthorizationContext.Context actor) {
        List<String> values=jdbc.query("""
            SELECT currency FROM branches WHERE tenant_id=? AND id=?
            """,(rs,n)->rs.getString(1),actor.tenantId(),actor.branchId());
        if(values.isEmpty())throw new ResponseStatusException(NOT_FOUND,"Assigned branch unavailable");
        String currency=values.getFirst();
        if(currency==null||!currency.matches("^[A-Z]{3}$"))
            throw new ResponseStatusException(CONFLICT,"Assigned branch currency is invalid");
        return currency;
    }
    private void requireActiveSupplier(AuthorizationContext.Context actor,String supplierId) {
        var supplier=supplierRow(actor,supplierId,true);
        if(!"ACTIVE".equals(text(supplier,"status")))
            throw new ResponseStatusException(CONFLICT,"Purchase orders require an active supplier");
    }
    private void insertLines(AuthorizationContext.Context actor,String poId,List<NormalizedLine> lines) {
        for(var line:lines){
            jdbc.update("""
                INSERT INTO purchase_order_items(tenant_id,purchase_order_id,product_id,product_sku,
                  product_name,supplier_sku,ordered_quantity,received_quantity,unit_price,notes,created_at)
                VALUES(?,?,?,?,?,?,?,0,?,?,?)
                """,actor.tenantId(),poId,line.productId(),line.sku(),line.name(),line.supplierSku(),
                line.quantity(),line.unitPrice(),line.notes(),now());
        }
    }

    @Transactional
    PurchaseOrderView createPurchaseOrder(ProcurementController.PurchaseOrderWriteRequest request) {
        var actor=guard("PURCHASE_ORDER_CREATE","SUPPLIER_VIEW","PRODUCT_VIEW");
        if(request==null)throw new ResponseStatusException(BAD_REQUEST,"Purchase order details are required");
        String supplierId=required(request.supplierId(),36,"Supplier ID");
        requireActiveSupplier(actor,supplierId);
        String destination=validateDestination(actor,request.destinationType(),request.warehouseId());
        List<NormalizedLine> lines=normalizeLines(actor,supplierId,request.lines());
        String currency=branchCurrency(actor);
        String notes=optional(request.notes(),2000,"Purchase order notes");
        String reason=required(request.reason(),500,"Audit reason");
        String id=UUID.randomUUID().toString();
        String poNumber="PO-"+UUID.randomUUID().toString().substring(0,12).toUpperCase(Locale.ROOT);
        Timestamp created=now();
        jdbc.update("""
            INSERT INTO purchase_orders(id,tenant_id,branch_id,po_number,supplier_id,destination_type,
              warehouse_id,currency,expected_delivery_date,notes,status,created_by,created_at,updated_at,version)
            VALUES(?,?,?,?,?,?,?,?,?,?,'DRAFT',?,?,?,0)
            """,id,actor.tenantId(),actor.branchId(),poNumber,supplierId,destination,request.warehouseId(),
            currency,request.expectedDeliveryDate()==null?null:Date.valueOf(request.expectedDeliveryDate()),
            notes,actor.username(),created,created);
        insertLines(actor,id,lines);
        PurchaseOrderView after=loadOrder(actor,id,true);
        poAudit(actor,id,"CREATED",reason,null,after);
        return after;
    }

    @Transactional
    PurchaseOrderView updatePurchaseOrder(String id,ProcurementController.PurchaseOrderWriteRequest request) {
        var actor=guard("PURCHASE_ORDER_UPDATE","SUPPLIER_VIEW","PRODUCT_VIEW");
        if(request==null||request.expectedVersion()==null||request.expectedVersion()<0)
            throw new ResponseStatusException(BAD_REQUEST,"Purchase-order version is required");
        var before=lockOrder(actor,id);
        requireVersion(before,request.expectedVersion());
        if(!"DRAFT".equals(text(before,"status")))
            throw new ResponseStatusException(CONFLICT,"Only draft purchase orders can be edited");
        String supplierId=required(request.supplierId(),36,"Supplier ID");
        requireActiveSupplier(actor,supplierId);
        String destination=validateDestination(actor,request.destinationType(),request.warehouseId());
        List<NormalizedLine> lines=normalizeLines(actor,supplierId,request.lines());
        String notes=optional(request.notes(),2000,"Purchase order notes");
        String reason=required(request.reason(),500,"Audit reason");
        Timestamp updated=now();
        int changed=jdbc.update("""
            UPDATE purchase_orders SET supplier_id=?,destination_type=?,warehouse_id=?,
              expected_delivery_date=?,notes=?,updated_at=?,version=version+1
            WHERE tenant_id=? AND branch_id=? AND id=? AND version=?
            """,supplierId,destination,request.warehouseId(),
            request.expectedDeliveryDate()==null?null:Date.valueOf(request.expectedDeliveryDate()),notes,updated,
            actor.tenantId(),actor.branchId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Purchase order changed; reload before editing");
        jdbc.update("DELETE FROM purchase_order_items WHERE tenant_id=? AND purchase_order_id=?",actor.tenantId(),id);
        insertLines(actor,id,lines);
        PurchaseOrderView after=loadOrder(actor,id,true);
        poAudit(actor,id,"UPDATED",reason,poViewSnapshot(before),after);
        return after;
    }

    private Map<String,Object> lockOrder(AuthorizationContext.Context actor,String id) {
        List<Map<String,Object>> rows=jdbc.queryForList("""
            SELECT * FROM purchase_orders WHERE tenant_id=? AND branch_id=? AND id=? FOR UPDATE
            """,actor.tenantId(),actor.branchId(),required(id,36,"Purchase order ID"));
        if(rows.isEmpty())throw new ResponseStatusException(NOT_FOUND,"Purchase order unavailable");
        return rows.getFirst();
    }
    private void requireVersion(Map<String,Object> row,long version) {
        if(number(row,"version")!=version)
            throw new ResponseStatusException(CONFLICT,"Purchase order changed; reload before continuing");
    }
    /**
     * Audit payloads must describe purchase-order state, not contain the audit
     * timeline itself. Embedding the timeline recursively copied every previous
     * snapshot into each new event and eventually exceeded MySQL TEXT capacity.
     */
    private PurchaseOrderView poViewWithoutAuditHistory(PurchaseOrderView view) {
        return new PurchaseOrderView(view.id(),view.poNumber(),view.status(),view.supplierId(),
            view.supplierName(),view.branchId(),view.destinationType(),view.warehouseId(),
            view.currency(),view.expectedDeliveryDate(),view.notes(),view.createdBy(),view.submittedBy(),
            view.approvedBy(),view.orderedBy(),view.version(),view.orderedQuantity(),view.receivedQuantity(),
            view.outstandingQuantity(),view.createdAt(),view.updatedAt(),view.lines(),List.of());
    }
    private Object poAuditState(Object value) {
        return value instanceof PurchaseOrderView view ? poViewWithoutAuditHistory(view) : value;
    }
    private void poAudit(AuthorizationContext.Context actor,String id,String type,String reason,Object before,Object after) {
        jdbc.update("""
            INSERT INTO purchase_order_audit_events(id,tenant_id,purchase_order_id,actor_username,event_type,
              reason,before_state,after_state,occurred_at)
            VALUES(?,?,?,?,?,?,?,?,?)
            """,UUID.randomUUID().toString(),actor.tenantId(),id,actor.username(),type,reason,
            before==null?null:snapshot(poAuditState(before)),snapshot(poAuditState(after)),now());
    }
    private Object poViewSnapshot(Map<String,Object> row) {
        Map<String,Object> safe=new LinkedHashMap<>();
        for(String field:List.of("id","po_number","supplier_id","destination_type","warehouse_id","status",
                "expected_delivery_date","notes","version","created_by","submitted_by","approved_by","ordered_by"))
            safe.put(field,row.get(field));
        return safe;
    }

    @Transactional
    PurchaseOrderView submitPurchaseOrder(String id,ProcurementController.PurchaseOrderTransitionRequest request) {
        var actor=guard("PURCHASE_ORDER_SUBMIT");
        String reason=required(request==null?null:request.reason(),500,"Audit reason");
        var before=lockOrder(actor,id);requireVersion(before,request.expectedVersion());
        if(!"DRAFT".equals(text(before,"status")))
            throw new ResponseStatusException(CONFLICT,"Only a draft purchase order can be submitted");
        Integer lines=jdbc.queryForObject("SELECT COUNT(*) FROM purchase_order_items WHERE tenant_id=? AND purchase_order_id=?",
            Integer.class,actor.tenantId(),id);
        if(lines==null||lines==0)throw new ResponseStatusException(CONFLICT,"A purchase order requires at least one product line");
        requireActiveSupplier(actor,text(before,"supplier_id"));
        Timestamp at=now();
        int changed=jdbc.update("""
            UPDATE purchase_orders SET status='SUBMITTED',submitted_by=?,submitted_at=?,updated_at=?,
              version=version+1 WHERE tenant_id=? AND branch_id=? AND id=? AND version=?
            """,actor.username(),at,at,actor.tenantId(),actor.branchId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Purchase order changed; reload before submission");
        var after=loadOrder(actor,id,true);poAudit(actor,id,"SUBMITTED",reason,poViewSnapshot(before),after);return after;
    }

    @Transactional
    PurchaseOrderView approvePurchaseOrder(String id,ProcurementController.PurchaseOrderTransitionRequest request) {
        var actor=guard("PURCHASE_ORDER_APPROVE");
        String reason=required(request==null?null:request.reason(),500,"Audit reason");
        var before=lockOrder(actor,id);requireVersion(before,request.expectedVersion());
        if(!"SUBMITTED".equals(text(before,"status")))
            throw new ResponseStatusException(CONFLICT,"Only a submitted purchase order can be approved");
        if(actor.username().equals(text(before,"created_by"))||actor.username().equals(text(before,"submitted_by")))
            throw new ResponseStatusException(FORBIDDEN,"Purchase-order maker cannot approve their own request");
        Timestamp at=now();
        int changed=jdbc.update("""
            UPDATE purchase_orders SET status='APPROVED',approved_by=?,approved_at=?,updated_at=?,
              version=version+1 WHERE tenant_id=? AND branch_id=? AND id=? AND version=?
            """,actor.username(),at,at,actor.tenantId(),actor.branchId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Purchase order changed; reload before approval");
        var after=loadOrder(actor,id,true);poAudit(actor,id,"APPROVED",reason,poViewSnapshot(before),after);return after;
    }

    @Transactional
    PurchaseOrderView markPurchaseOrderOrdered(String id,ProcurementController.PurchaseOrderTransitionRequest request) {
        var actor=guard("PURCHASE_ORDER_ORDER");
        String reason=required(request==null?null:request.reason(),500,"Audit reason");
        var before=lockOrder(actor,id);requireVersion(before,request.expectedVersion());
        if(!"APPROVED".equals(text(before,"status")))
            throw new ResponseStatusException(CONFLICT,"Only an approved purchase order can be marked ordered");
        Timestamp at=now();
        int changed=jdbc.update("""
            UPDATE purchase_orders SET status='ORDERED',ordered_by=?,ordered_at=?,updated_at=?,version=version+1
            WHERE tenant_id=? AND branch_id=? AND id=? AND version=?
            """,actor.username(),at,at,actor.tenantId(),actor.branchId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Purchase order changed; reload before ordering");
        var after=loadOrder(actor,id,true);poAudit(actor,id,"ORDERED",reason,poViewSnapshot(before),after);return after;
    }

    @Transactional
    PurchaseOrderView cancelPurchaseOrder(String id,ProcurementController.PurchaseOrderTransitionRequest request) {
        var actor=guard("PURCHASE_ORDER_CANCEL");
        String reason=required(request==null?null:request.reason(),500,"Cancellation reason");
        var before=lockOrder(actor,id);requireVersion(before,request.expectedVersion());
        if(!Set.of("DRAFT","SUBMITTED","APPROVED").contains(text(before,"status")))
            throw new ResponseStatusException(CONFLICT,"Purchase orders may only be cancelled before they are ordered");
        Timestamp at=now();
        int changed=jdbc.update("""
            UPDATE purchase_orders SET status='CANCELLED',cancelled_by=?,cancelled_at=?,
              cancellation_reason=?,updated_at=?,version=version+1
            WHERE tenant_id=? AND branch_id=? AND id=? AND version=?
            """,actor.username(),at,reason,at,actor.tenantId(),actor.branchId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Purchase order changed; reload before cancellation");
        var after=loadOrder(actor,id,true);poAudit(actor,id,"CANCELLED",reason,poViewSnapshot(before),after);return after;
    }

    @Transactional
    PurchaseOrderView receivePurchaseOrder(String id,String commandKey,
            ProcurementController.PurchaseOrderReceiptRequest request) {
        var actor=guard("PURCHASE_ORDER_RECEIVE","INVENTORY_RECEIVE");
        String key=required(commandKey,80,"Idempotency key");
        if(!key.matches("[A-Za-z0-9_-]{8,80}"))
            throw new ResponseStatusException(BAD_REQUEST,"Idempotency key must contain 8 to 80 letters, digits, underscores or hyphens");
        if(request==null||request.lineId()<1||request.quantity()<1||request.quantity()>1000000||request.expectedVersion()<0)
            throw new ResponseStatusException(BAD_REQUEST,"A purchase-order line, version and valid receipt quantity are required");
        String reason=required(request.reason(),250,"Receipt reason");
        List<String> serials=request.serialNumbers()==null?List.of():request.serialNumbers().stream()
            .map(value->required(value,120,"Serial number").toUpperCase(Locale.ROOT)).sorted().toList();
        String commandHash=sha256(id+"|"+request.lineId()+"|"+request.quantity()+"|"+reason+"|"+String.join(",",serials));
        var order=lockOrder(actor,id);
        List<Map<String,Object>> previous=jdbc.queryForList("""
            SELECT command_hash FROM purchase_order_receipt_allocations
            WHERE tenant_id=? AND purchase_order_id=? AND command_key=?
            """,actor.tenantId(),id,key);
        if(!previous.isEmpty()){
            if(!commandHash.equals(text(previous.getFirst(),"command_hash")))
                throw new ResponseStatusException(CONFLICT,"Receipt idempotency key already identifies a different command");
            return loadOrder(actor,id,true);
        }
        requireVersion(order,request.expectedVersion());
        String currentStatus=text(order,"status");
        if(!Set.of("ORDERED","PARTIALLY_RECEIVED").contains(currentStatus))
            throw new ResponseStatusException(CONFLICT,"Only ordered purchase orders may receive stock");
        List<Map<String,Object>> lineRows=jdbc.queryForList("""
            SELECT id,product_id,ordered_quantity,received_quantity FROM purchase_order_items
            WHERE tenant_id=? AND purchase_order_id=? AND id=? FOR UPDATE
            """,actor.tenantId(),id,request.lineId());
        if(lineRows.isEmpty())throw new ResponseStatusException(NOT_FOUND,"Purchase-order line unavailable");
        var line=lineRows.getFirst();
        int ordered=(int)number(line,"ordered_quantity"),received=(int)number(line,"received_quantity");
        if(request.quantity()>ordered-received)
            throw new ResponseStatusException(CONFLICT,"Receipt quantity exceeds the outstanding purchase-order quantity");
        long productId=number(line,"product_id");
        String stockKey="PO_"+sha256(actor.tenantId()+":"+actor.branchId()+":"+id+":"+key);
        Input input=new Input(productId,request.quantity(),reason,request.serialNumbers()==null?List.of():request.serialNumbers());
        StockReceivingService.View accepted;
        if("WAREHOUSE".equals(text(order,"destination_type"))){
            Object warehouse=order.get("warehouse_id");
            if(!(warehouse instanceof Number warehouseNumber))
                throw new ResponseStatusException(CONFLICT,"Purchase-order warehouse destination is unavailable");
            accepted=receiving.receiveAtWarehouse(actor.tenantId(),actor.branchId(),warehouseNumber.longValue(),
                actor.username(),stockKey,input);
        }else{
            if(pos==null)throw new ResponseStatusException(CONFLICT,"Branch stock receipt integration is unavailable");
            var scope=pos.scope();
            if(scope.tenant()!=actor.tenantId()||scope.branch()!=actor.branchId()||!scope.cashier().equals(actor.username()))
                throw new ResponseStatusException(FORBIDDEN,"Assigned branch stock scope does not match the authenticated procurement actor");
            pos.lockInventoryOutlet(scope);
            accepted=receiving.receive(actor.tenantId(),actor.branchId(),actor.username(),stockKey,input);
        }
        Timestamp at=now();
        jdbc.update("""
            INSERT INTO purchase_order_receipt_allocations(tenant_id,branch_id,purchase_order_id,
              purchase_order_item_id,product_id,inventory_receipt_id,quantity,command_key,command_hash,
              received_by,received_at)
            VALUES(?,?,?,?,?,?,?,?,?,?,?)
            """,actor.tenantId(),actor.branchId(),id,request.lineId(),productId,accepted.id(),request.quantity(),
            key,commandHash,actor.username(),at);
        int newReceived=received+request.quantity();
        int updatedLine=jdbc.update("""
            UPDATE purchase_order_items SET received_quantity=?
            WHERE tenant_id=? AND purchase_order_id=? AND id=? AND received_quantity=?
            """,newReceived,actor.tenantId(),id,request.lineId(),received);
        if(updatedLine!=1)throw new ResponseStatusException(CONFLICT,"Purchase-order line changed during receipt");
        Integer outstanding=jdbc.queryForObject("""
            SELECT COUNT(*) FROM purchase_order_items
            WHERE tenant_id=? AND purchase_order_id=? AND received_quantity<ordered_quantity
            """,Integer.class,actor.tenantId(),id);
        boolean closed=outstanding==null||outstanding==0;
        String next=closed?"CLOSED":"PARTIALLY_RECEIVED";
        int changed=jdbc.update("""
            UPDATE purchase_orders SET status=?,updated_at=?,version=version+1
            WHERE tenant_id=? AND branch_id=? AND id=? AND version=?
            """,next,at,actor.tenantId(),actor.branchId(),id,request.expectedVersion());
        if(changed!=1)throw new ResponseStatusException(CONFLICT,"Purchase order changed during receipt; retry against the latest version");
        PurchaseOrderView after=loadOrder(actor,id,true);
        poAudit(actor,id,"RECEIPT_ACCEPTED",reason,poViewSnapshot(order),after);
        poAudit(actor,id,next,closed?"All ordered quantities have been accepted":"Partial quantity accepted",
            poViewSnapshot(order),after);
        return after;
    }

    PurchaseOrderPage purchaseOrders(String query,String requestedStatus,int page,int size) {
        var actor=guard("PURCHASE_ORDER_VIEW");
        int p=page(page,"Page"),s=size(size);
        String q=search(query),status=statusFilter(requestedStatus,PO_STATUSES);
        String pattern=q==null?null:"%"+q.toLowerCase(Locale.ROOT)+"%";
        Long total=jdbc.queryForObject("""
            SELECT COUNT(*) FROM purchase_orders po
            JOIN suppliers s ON s.tenant_id=po.tenant_id AND s.id=po.supplier_id
            WHERE po.tenant_id=? AND po.branch_id=? AND (? IS NULL OR po.status=?)
              AND (? IS NULL OR LOWER(po.po_number) LIKE ? OR LOWER(s.name) LIKE ?)
            """,Long.class,actor.tenantId(),actor.branchId(),status,status,pattern,pattern,pattern);
        List<String> ids=jdbc.query("""
            SELECT po.id FROM purchase_orders po
            JOIN suppliers s ON s.tenant_id=po.tenant_id AND s.id=po.supplier_id
            WHERE po.tenant_id=? AND po.branch_id=? AND (? IS NULL OR po.status=?)
              AND (? IS NULL OR LOWER(po.po_number) LIKE ? OR LOWER(s.name) LIKE ?)
            ORDER BY po.created_at DESC,po.id DESC LIMIT ? OFFSET ?
            """,(rs,n)->rs.getString(1),actor.tenantId(),actor.branchId(),status,status,pattern,pattern,pattern,s,p*s);
        List<PurchaseOrderView> items=ids.stream().map(value->loadOrder(actor,value,false)).toList();
        return new PurchaseOrderPage(items,p,s,total==null?0:total,total==null?0:(int)Math.ceil((double)total/s));
    }
    PurchaseOrderView purchaseOrder(String id) {
        var actor=guard("PURCHASE_ORDER_VIEW");
        return loadOrder(actor,id,true);
    }

    private PurchaseOrderView loadOrder(AuthorizationContext.Context actor,String id,boolean includeAudit) {
        List<Map<String,Object>> rows=jdbc.queryForList("""
            SELECT po.*,s.name AS supplier_name FROM purchase_orders po
            JOIN suppliers s ON s.tenant_id=po.tenant_id AND s.id=po.supplier_id
            WHERE po.tenant_id=? AND po.branch_id=? AND po.id=?
            """,actor.tenantId(),actor.branchId(),id);
        if(rows.isEmpty())throw new ResponseStatusException(NOT_FOUND,"Purchase order unavailable");
        var row=rows.getFirst();
        List<PurchaseOrderLineView> lines=jdbc.query("""
            SELECT id,product_id,product_sku,product_name,supplier_sku,ordered_quantity,
              received_quantity,unit_price,notes FROM purchase_order_items
            WHERE tenant_id=? AND purchase_order_id=? ORDER BY id
            """,(rs,n)->new PurchaseOrderLineView(rs.getLong("id"),rs.getLong("product_id"),
                rs.getString("product_sku"),rs.getString("product_name"),rs.getString("supplier_sku"),
                rs.getInt("ordered_quantity"),rs.getInt("received_quantity"),
                rs.getInt("ordered_quantity")-rs.getInt("received_quantity"),
                rs.getBigDecimal("unit_price"),rs.getString("notes")),actor.tenantId(),id);
        long ordered=lines.stream().mapToLong(PurchaseOrderLineView::orderedQuantity).sum();
        long received=lines.stream().mapToLong(PurchaseOrderLineView::receivedQuantity).sum();
        List<ProcurementAuditView> history=includeAudit?poAudit(actor,id):List.of();
        Object wh=row.get("warehouse_id");
        Long warehouse=wh instanceof Number n?n.longValue():null;
        return new PurchaseOrderView(text(row,"id"),text(row,"po_number"),text(row,"status"),
            text(row,"supplier_id"),text(row,"supplier_name"),number(row,"branch_id"),
            text(row,"destination_type"),warehouse,text(row,"currency"),date(row,"expected_delivery_date"),
            text(row,"notes"),text(row,"created_by"),text(row,"submitted_by"),text(row,"approved_by"),
            text(row,"ordered_by"),number(row,"version"),ordered,received,ordered-received,
            instant(row,"created_at"),instant(row,"updated_at"),lines,history);
    }
    private List<ProcurementAuditView> poAudit(AuthorizationContext.Context actor,String id) {
        return jdbc.query("""
            SELECT event_type,actor_username,reason,before_state,after_state,occurred_at
            FROM purchase_order_audit_events WHERE tenant_id=? AND purchase_order_id=?
            ORDER BY occurred_at DESC,id DESC LIMIT 100
            """,(rs,n)->new ProcurementAuditView(rs.getString(1),rs.getString(2),rs.getString(3),
                rs.getString(4),rs.getString(5),rs.getTimestamp(6).toInstant()),actor.tenantId(),id);
    }
}
