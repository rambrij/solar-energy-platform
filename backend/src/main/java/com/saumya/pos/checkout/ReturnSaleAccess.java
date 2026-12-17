package com.saumya.pos.checkout;
import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.retail.BranchPolicyService;
import com.saumya.pos.security.AuthorizationContext;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
@Service
public class ReturnSaleAccess {
 @org.springframework.beans.factory.annotation.Autowired private PaymentAttemptRepository attempts;
 @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager em;
 private final DraftRepository orders;private final DraftLineRepository items;private final BranchPolicyService policies;private final AuthorizationContext authorization;
 public ReturnSaleAccess(DraftRepository orders,DraftLineRepository items,BranchPolicyService policies,AuthorizationContext authorization){this.orders=orders;this.items=items;this.policies=policies;this.authorization=authorization;}
 private AuthorizationContext.Context scope(long tenant,long branch){
  var actor=authorization.current();
  actor.requireVendorMembership();
  actor.requireTenant(tenant);
  actor.requireBranch(branch);
  return actor;
 }
 private void requireCashRefundScope(AuthorizationContext.Context actor){
  actor.requirePermissions("POS_VIEW","POS_REFUND_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD");
 }
 private void requireReturnReadScope(AuthorizationContext.Context actor){
  actor.requirePermissions("POS_VIEW","POS_RETURN_VIEW","POS_RETURN_CREATE");
 }
 private void requireReturnLockScope(AuthorizationContext.Context actor){
  actor.requirePermissions("POS_VIEW","POS_RETURN_VIEW");
  if(!actor.hasAnyPermission("POS_RETURN_CREATE","POS_RETURN_APPROVE","POS_RETURN_INSPECT"))
   throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Missing required return operation permission");
 }
 public record Line(long productId,String name,int quantity){}
 public record Sale(String id,long receiptNumber,Instant paidAt,int windowDays,List<Line> items){}
 public record CashLine(long productId,String name,int quantity,BigDecimal price,BigDecimal tax){}
 public record CashSale(String id,long receiptNumber,BigDecimal total,boolean taxInvoice,boolean refundsEnabled,List<CashLine> items,String method,String originalAttempt){}
 @Transactional(propagation=Propagation.MANDATORY) public CashSale cashSale(long tenant,long branch,String id,boolean simulated,String returnId){
  var actor=scope(tenant,branch);
  requireCashRefundScope(actor);
  if(simulated)actor.requirePermission("POS_TENDER_MANUAL_VERIFY");
  if(returnId!=null&&!orders.findByTenantIdAndBranchIdAndExchangeReturnIdAndStatus(tenant,branch,returnId,"PAID").isEmpty())
   throw new ResponseStatusException(HttpStatus.CONFLICT,"The inspected return has already been used for an exchange");
  var order=orders.lock(tenant,id).orElseThrow(this::missing);em.refresh(order,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
  if(!"IN_STORE".equals(order.channel())||!Objects.equals(order.branch(),branch)||!"PAID".equals(order.status()))throw missing();
  String attemptId=null;
  if(simulated){
   if(!Set.of("UPI","CARD").contains(order.paymentMethod())||!"TERMINAL".equals(order.paymentMode()))throw missing();
   var confirmed=attempts.findAllByTenantAndOrderOrderByCreatedAscIdAsc(tenant,id).stream()
       .filter(p->"CONFIRMED".equals(p.state())).toList();
   if(confirmed.size()!=1)throw missing();
   var payment=confirmed.getFirst();
   if(!payment.terminal()||!order.paymentMethod().equals(payment.method())
       ||!Objects.equals(order.paymentReference(),payment.reference())
       ||payment.merchant()==null||payment.merchant().isBlank()
       ||payment.amount().compareTo(order.total())!=0)throw missing();
   attemptId=payment.id();
  }else if(!"CASH".equals(order.paymentMethod())||order.cash()==null||order.change()==null
      ||order.cash().subtract(order.change()).compareTo(order.total())!=0)throw missing();
  var policy=policies.lock(tenant,branch).orElseThrow(this::missing);
  return new CashSale(id,order.receiptNumber(),order.total(),order.taxInvoice(),policy.cashRefunds(),items.lockedLines(tenant,id).stream().map(i->new CashLine(i.product(),i.name(),i.quantity(),i.total().subtract(i.tax()),i.tax())).toList(),order.paymentMethod(),attemptId);
 }
 private ResponseStatusException missing(){return new ResponseStatusException(HttpStatus.NOT_FOUND,"Paid POS sale unavailable");}
 @Transactional(readOnly=true) public Sale read(long tenant,long branch,String id){requireReturnReadScope(scope(tenant,branch));return sale(tenant,branch,orders.findOne((r,q,b)->b.and(b.equal(r.get("tenantId"),tenant),b.equal(r.get("branchId"),branch),b.equal(r.get("id"),id))).orElseThrow(this::missing),false);}
 @Transactional(propagation=Propagation.MANDATORY) public Sale lock(long tenant,long branch,String id){requireReturnLockScope(scope(tenant,branch));var order=orders.lock(tenant,id).orElseThrow(this::missing);em.refresh(order,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);return sale(tenant,branch,order,true);}
 private Sale sale(long tenant,long branch,DraftOrder order,boolean locked){
  if(!"IN_STORE".equals(order.channel())||!Objects.equals(order.branch(),branch)||!"PAID".equals(order.status()))throw missing();
  var policy=(locked?policies.lock(tenant,branch):policies.find(tenant,branch)).orElseThrow(this::missing);int days=policy.days();
  return new Sale(order.id(),order.receiptNumber(),order.changed()==null?order.created():order.changed(),days,(locked?items.lockedLines(tenant,order.id()):items.lines(tenant,order.id())).stream().map(i->new Line(i.product(),i.name(),i.quantity())).toList());
 }
}
