package com.saumya.pos.returns;

import com.saumya.pos.returns.internal.*;
import com.saumya.pos.checkout.ReturnSaleAccess;
import com.saumya.pos.retail.PosService;
import jakarta.validation.constraints.*;
import java.math.*;
import java.time.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service @Transactional
public class CashRefundService {
 @jakarta.persistence.PersistenceContext private jakarta.persistence.EntityManager em;
 private final CashRefundRepository refunds;private final CashRefundItemRepository amounts;private final ReturnRepository returns;private final ReturnItemRepository returnedItems;private final ReturnEventRepository events;
 @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.checkout.PaymentPolicy paymentPolicy;
 private final ReturnSaleAccess sales;private final PosService retail;private final RefundAllocation allocation;private final ReturnRules rules;private final Clock clock;
 public CashRefundService(CashRefundRepository refunds,CashRefundItemRepository amounts,ReturnRepository returns,ReturnItemRepository returnedItems,ReturnEventRepository events,ReturnSaleAccess sales,PosService retail,RefundAllocation allocation,ReturnRules rules,Clock clock){this.refunds=refunds;this.amounts=amounts;this.returns=returns;this.returnedItems=returnedItems;this.events=events;this.sales=sales;this.retail=retail;this.allocation=allocation;this.rules=rules;this.clock=clock;}
 public record ExchangeReservation(@NotBlank @Size(max=80) String code,@Min(1) @Max(10000) int quantity,
     boolean simulated,@NotNull @DecimalMin("0.00") BigDecimal replacementTotal){}
 public record ExchangeSettlement(@NotBlank @Size(max=36) String replacementOrderId,
     @NotNull @Digits(integer=12,fraction=2) BigDecimal difference,boolean originalTerminal){}
 public record Pay(@NotBlank @Size(max=36) String returnId,@NotBlank @Size(max=36) String sessionId,
     @NotBlank @Size(max=250) String reason,@NotBlank @Pattern(regexp="[0-9a-f]{64}") String quoteHash,
     @NotBlank String confirmation,@jakarta.validation.Valid ExchangeReservation exchangeReservation,@jakarta.validation.Valid ExchangeSettlement exchangeSettlement){
  public Pay(String returnId,String sessionId,String reason,String quoteHash,String confirmation){
   this(returnId,sessionId,reason,quoteHash,confirmation,null,null);
  }
  public Pay(String returnId,String sessionId,String reason,String quoteHash,String confirmation,ExchangeReservation reservation){
   this(returnId,sessionId,reason,quoteHash,confirmation,reservation,null);
  }
 }
 public record Line(long productId,String name,int quantity,BigDecimal net,BigDecimal tax,BigDecimal amount){}
 public record Quote(String returnId,String orderId,String originalReceipt,String sessionId,BigDecimal amount,BigDecimal drawerCash,boolean enoughCash,String quoteHash,List<Line> items,String message){}
 public record View(String id,String returnId,String orderId,String originalReceipt,String branchId,String cashier,String sessionId,BigDecimal amount,String reason,Instant paidAt,String method,String status,boolean copy,List<Line> items){}
 private record Context(ReturnCase returned,ReturnSaleAccess.CashSale sale){}
 private ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"Cash refund unavailable");}
 private void conflict(String message){throw new ResponseStatusException(CONFLICT,message);}
 private void bad(String message){throw new ResponseStatusException(BAD_REQUEST,message);}
 private String hash(List<String> parts){try{var md=MessageDigest.getInstance("SHA-256");for(String part:parts){byte[] bytes=part.getBytes(StandardCharsets.UTF_8);md.update(ByteBuffer.allocate(4).putInt(bytes.length).array());md.update(bytes);}return HexFormat.of().formatHex(md.digest());}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
 private void event(CashRefund refund,String actor,String action){events.save(new ReturnEvent(refund.tenant(),refund.returned(),actor,action,("CASH".equals(refund.method())?"Cash refund ":"Mock "+refund.method()+" refund ")+refund.id(),clock.instant()));}
 private Context context(PosService.Scope scope,String returned,boolean simulated){
  var initial=returns.findByTenantAndBranchAndId(scope.tenant(),scope.branch(),returned).orElseThrow(this::missing);
  var sale=sales.cashSale(scope.tenant(),scope.branch(),initial.order(),simulated,returned);
  var record=returns.locked(scope.tenant(),scope.branch(),returned).orElseThrow(this::missing);em.refresh(record,jakarta.persistence.LockModeType.PESSIMISTIC_WRITE);
  if(!"INSPECTED".equals(record.state()))conflict("Independent return approval and inspection are required first");
  rules.independent(record.requester(),scope.cashier());
  if(!simulated&&!sale.refundsEnabled())conflict("Cash refunds are disabled for this branch");
  if(sale.taxInvoice())conflict("Tax-invoice refunds require configured statutory credit notes");
  return new Context(record,sale);
 }
 private Quote quote(PosService.Scope scope,String returned,String session,Context context){
  boolean simulated=context.sale().originalAttempt()!=null;
  if(refunds.forReturn(scope.tenant(),returned).isPresent())conflict("This return already has a refund record; recover its acknowledgement");
  var prior=amounts.forOrder(scope.tenant(),context.sale().id());var paidQty=new HashMap<Long,Long>();BigDecimal refunded=BigDecimal.ZERO;
  for(var line:prior){paidQty.merge(line.product(),(long)line.quantity(),Long::sum);refunded=refunded.add(line.amount());}
  var sold=new HashMap<Long,ReturnSaleAccess.CashLine>();for(var line:context.sale().items())sold.put(line.productId(),line);
  var lines=new ArrayList<Line>();var parts=new ArrayList<>(List.of(scope.cashier(),session,returned,context.sale().id(),refunded.toPlainString()));BigDecimal total=BigDecimal.ZERO;
  for(var item:returnedItems.items(scope.tenant(),returned)){
   var original=sold.get(item.product());if(original==null)throw missing();long already=paidQty.getOrDefault(item.product(),0L);
   var allocated=allocation.line(original.price(),original.tax(),original.quantity(),already,item.quantity());
   lines.add(new Line(item.product(),item.name(),item.quantity(),allocated.net(),allocated.tax(),allocated.total()));total=total.add(allocated.total());
   parts.add(Long.toString(item.product()));parts.add(Integer.toString(item.quantity()));parts.add(Long.toString(already));parts.add(allocated.net().toPlainString());parts.add(allocated.tax().toPlainString());
  }
  if(lines.isEmpty()||total.signum()<=0||refunded.add(total).compareTo(context.sale().total())>0)conflict("No positive refundable original balance is available");
  parts.add(total.toPlainString());
  if(simulated)parts.add(context.sale().originalAttempt());
  var drawer=simulated?BigDecimal.ZERO:retail.reconciliation(scope,session).expectedCash();
  return new Quote(returned,context.sale().id(),scope.branch()+"/"+context.sale().receiptNumber(),session,total,drawer,simulated||drawer.compareTo(total)>=0,hash(parts),List.copyOf(lines),simulated?"MOCK "+context.sale().method()+" original-tender refund. No funds move.":"Original discounted sale and cumulative tax allocation. Recheck before handing cash; no tax credit note is generated.");
 }
    
    public Quote quote(String returned, String session, boolean simulated) {
        if (session == null || session.isBlank() || session.length() > 36) bad("Owned open refund session required");
  var scope = retail.scope();retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD");
  if(simulated){retail.authorize(scope,scope.cashier(),"POS_TENDER_MANUAL_VERIFY");paymentPolicy.requireMockEnabled();}
  retail.lockOutlet(scope);
  retail.requireOpen(scope, session);
  return quote(scope, returned, session, context(scope, returned, simulated));
 }
 
 private View view(CashRefund refund, boolean copy) {
  return new View(refund.id(), refund.returned(), refund.order(), refund.branch() + "/" + refund.receipt(), Long.toString(refund.branch()), refund.cashier(), refund.session(), refund.amount(), refund.reason(), refund.paid(), refund.method(), "CASH".equals(refund.method())?"PAID":"MOCK_REFUNDED", copy, amounts.items(refund.tenant(), refund.id()).stream().map(i -> new Line(i.product(), i.name(), i.quantity(), i.net(), i.tax(), i.amount())).toList());
 }
 
 private View replay(PosService.Scope scope, CashRefund refund, String hash) {
  if (refund.branch() != scope.branch() || !refund.cashier().equals(scope.cashier()) || !refund.hash().equals(hash))
   conflict("Idempotency key already used for another cash refund command");
  return view(refund, false);
 }
 
 public View pay(String clientKey, Pay request) {
  if (request == null || (request.exchangeReservation()!=null || request.exchangeSettlement()!=null) || clientKey == null || !clientKey.matches("[A-Za-z0-9_-]{8,80}") || request.returnId() == null || request.returnId().isBlank() || request.returnId().length() > 36 || request.sessionId() == null || request.sessionId().isBlank() || request.sessionId().length() > 36 || request.reason() == null || request.reason().isBlank() || request.reason().length() > 250 || request.quoteHash() == null || !request.quoteHash().matches("[0-9a-f]{64}") || !("CASH_HANDED_TO_BUYER".equals(request.confirmation()) || "SIMULATE_ORIGINAL_TENDER".equals(request.confirmation())))
   bad("Exact quote, reason, explicit refund confirmation and retry key required");
  var scope = retail.scope();retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD");
  boolean simulated="SIMULATE_ORIGINAL_TENDER".equals(request.confirmation());
  if(simulated)retail.authorize(scope,scope.cashier(),"POS_TENDER_MANUAL_VERIFY");
  String key = "refund-" + hash(List.of(scope.cashier(), clientKey));
  String reason = request.reason().strip();
  String fingerprint = hash(List.of(scope.cashier(), request.returnId(), request.sessionId(), reason, request.quoteHash(), request.confirmation()));
  var prior=refunds.findByTenantAndKey(scope.tenant(),key);if(prior.isPresent())return replay(scope,prior.get(),fingerprint);
  retail.lockOutlet(scope);prior=refunds.currentKey(scope.tenant(),key);if(prior.isPresent())return replay(scope,prior.get(),fingerprint);
  if(simulated){
   paymentPolicy.requireMockEnabled();
   if(paymentPolicy.mockOutcome()!=com.saumya.pos.checkout.VendorPaymentAdapter.Outcome.SUCCESS)
    conflict("Mock refund was not confirmed; no refund was recorded");
  }
  retail.requireOpen(scope,request.sessionId());var context=context(scope,request.returnId(),simulated);var quote=quote(scope,request.returnId(),request.sessionId(),context);
  if(!quote.quoteHash().equals(request.quoteHash()))conflict(simulated?"Mock refund allocation changed. Reload the quote.":"Refund allocation changed. Reload the quote and reconcile any cash already handed over");
  if(!quote.enoughCash())conflict("Cash refund exceeds the paying drawer balance");
  String id=UUID.randomUUID().toString();var record=new CashRefund(id,scope.tenant(),scope.branch(),request.returnId(),quote.orderId(),context.sale().receiptNumber(),scope.cashier(),context.returned().requester(),request.sessionId(),key,fingerprint,quote.quoteHash(),quote.amount(),reason,clock.instant());
  if(simulated)record.recordMockTender(context.sale().method(),context.sale().originalAttempt());
  refunds.saveAndFlush(record);
  amounts.saveAllAndFlush(quote.items().stream().map(i -> new CashRefundItem(scope.tenant(), id, request.returnId(), quote.orderId(), i.productId(), i.name(), i.quantity(), i.net(), i.tax(), i.amount())).toList());
  event(record, scope.cashier(), simulated?"MOCK_REFUND":"CASH_REFUND");
  return view(record, false);
 }
 
 public View get(String id) {
  var scope = retail.scope();retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW");
  retail.requireAssignedRegisterScope(scope,"POS_REFUND_VIEW");
  return view(refunds.findByTenantAndBranchAndId(scope.tenant(), scope.branch(), id).orElseThrow(this::missing), false);
 }
 
 public View byReturn(String returned) {
  var scope = retail.scope();retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW");
  retail.requireAssignedRegisterScope(scope,"POS_REFUND_VIEW");
  var record = refunds.forReturn(scope.tenant(), returned).orElseThrow(this::missing);
  if (record.branch() != scope.branch()) throw missing();
  return view(record, false);
 }
 
 public List<View> list() {
  var scope = retail.scope();retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW");
  retail.requireAssignedRegisterScope(scope,"POS_REFUND_VIEW");
  return refunds.findTop20ByTenantAndBranchOrderByPaidDescIdDesc(scope.tenant(), scope.branch()).stream().map(r -> view(r, false)).toList();
 }
 
 public View copy(String id) {
  var scope = retail.scope();retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW","POS_REFUND_PRINT");
  retail.requireAssignedRegisterScope(scope,"POS_REFUND_PRINT");
  var refund = refunds.findByTenantAndBranchAndId(scope.tenant(), scope.branch(), id).orElseThrow(this::missing);
  event(refund, scope.cashier(), "REFUND_COPY");
  return view(refund, true);
 }
}
