package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.retail.BranchPolicyService;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.membership.TenantEntitlementPolicy;
import com.saumya.pos.retail.PosService;
import java.time.Clock;
import java.time.Instant;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/** Two requests separate durable initiation from explicit mock-provider confirmation. No real funds move. */
@Service @Transactional
public class PaymentCheckoutService {
 @org.springframework.beans.factory.annotation.Autowired private SaleDocumentsService documents;
 @org.springframework.beans.factory.annotation.Autowired private ShippingEligibility shipping;
 @org.springframework.beans.factory.annotation.Autowired private BuyerDetailsService buyers;
 @org.springframework.beans.factory.annotation.Autowired private org.springframework.context.ApplicationEventPublisher events;
 @org.springframework.beans.factory.annotation.Autowired private VendorPaymentAdapter adapter;
 @org.springframework.beans.factory.annotation.Autowired private VendorPaymentAccountRepository vendorPaymentAccounts;
 @org.springframework.beans.factory.annotation.Autowired private BranchPolicyService terminalPolicies;
    @org.springframework.beans.factory.annotation.Autowired
    private TerminalTenderRules terminalRules;
    @org.springframework.beans.factory.annotation.Autowired
    private PosTerminalPaymentVerifier terminalVerifier;
    @org.springframework.beans.factory.annotation.Autowired
    private com.saumya.pos.cart.CartService carts;
 @org.springframework.beans.factory.annotation.Autowired private OrderPackageLineRepository packageOrderLines;
 @org.springframework.beans.factory.annotation.Autowired private OrderPackageComponentRepository packageOrderComponents;
 @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.catalog.SolarPackageService solarPackages;
 @org.springframework.beans.factory.annotation.Autowired private TenantEntitlementPolicy entitlements;
 private final DraftRepository orders;private final DraftLineRepository lines;private final PaymentAttemptRepository attempts;
 private final PaymentPolicy policy;private final CustomerAccess customers;private final CatalogService catalogue;private final InventoryService stock;private final PosService retail;private final Clock clock;
 public PaymentCheckoutService(DraftRepository orders,DraftLineRepository lines,PaymentAttemptRepository attempts,PaymentPolicy policy,CustomerAccess customers,CatalogService catalogue,InventoryService stock,PosService retail,Clock clock){this.orders=orders;this.lines=lines;this.attempts=attempts;this.policy=policy;this.customers=customers;this.catalogue=catalogue;this.stock=stock;this.retail=retail;this.clock=clock;}
 public record TenderRequest(@jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Pattern(regexp="CASH|UPI|CARD") String method,@jakarta.validation.constraints.NotNull @jakarta.validation.constraints.DecimalMin("0.00") @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal appliedAmount,@jakarta.validation.constraints.DecimalMin("0.00") @jakarta.validation.constraints.Digits(integer=12,fraction=2) BigDecimal cashReceived,@jakarta.validation.constraints.Pattern(regexp="[A-Za-z0-9._-]{4,80}") String providerReference){
  public TenderRequest(String method,BigDecimal appliedAmount,BigDecimal cashReceived){this(method,appliedAmount,cashReceived,null);}
 }
 public record TenderSummary(String orderId,String orderStatus,BigDecimal total,BigDecimal confirmed,BigDecimal remaining,boolean splitEnabled,List<String> availableMethods,List<View> tenders){}
 private List<PaymentAttempt> tenders(DraftOrder order){return attempts.findAllByTenantAndOrderOrderByCreatedAscIdAsc(order.tenant(),order.id());}
 private BigDecimal collected(DraftOrder order){return tenders(order).stream().filter(a->"CONFIRMED".equals(a.state())).map(PaymentAttempt::amount).reduce(BigDecimal.ZERO,BigDecimal::add);}
 private View tenderView(DraftOrder order,PaymentAttempt a,boolean supervisor){return new View(order.id(),a.id(),a.method(),a.state(),a.amount(),a.merchant(),false,"Only confirmed applied amounts count toward the bill.",terminalPolicy(order).enabled(),order.status(),order.cashier(),a.reference(),a.reviewer(),a.reviewedAt(),a.evidence(),a.paymentMode(),a.collectedBy(),a.collectedAt(),a.orderTotal(),a.checkoutUrl(),false,a.currency(),supervisor?com.saumya.pos.shared.PosDiagnosticText.mask(a.reason()):null);}
 private TenderSummary summary(DraftOrder order){
  var policy=terminalPolicy(order);
  var methods=new ArrayList<>(List.of("CASH"));
  if(terminalAvailable(policy,"UPI"))methods.add("UPI");
  if(terminalAvailable(policy,"CARD"))methods.add("CARD");
  var confirmed=collected(order);
  return new TenderSummary(order.id(),order.status(),order.total(),confirmed,order.total().subtract(confirmed),
      policy.split(),List.copyOf(methods),tenders(order).stream().map(a->tenderView(order,a,false)).toList());
 }
 private boolean terminalAvailable(BranchPolicyService.Policy policy,String method){
  return policy.enabled()&&policy.merchant(method)!=null&&!policy.merchant(method).isBlank();
 }
 public record ReceiptTender(String method,BigDecimal appliedAmount,BigDecimal orderTotal,BigDecimal cashReceived,BigDecimal changeGiven,String reference,String paymentMode,String collectedBy,Instant collectedAt){public ReceiptTender(String method,BigDecimal appliedAmount,BigDecimal cashReceived,BigDecimal changeGiven,String reference){this(method,appliedAmount,appliedAmount,cashReceived,changeGiven,reference,null,null,null);}}
 public TenderSummary tenderStatus(String username,String id){return summary(owned(username,id,false));}
 public TenderSummary tender(String username,String id,String key,TenderRequest request){
  if(key==null||!key.matches("[A-Za-z0-9_-]{8,80}")||request==null||request.method()==null||!Set.of("CASH","UPI","CARD").contains(request.method())||request.appliedAmount()==null||request.appliedAmount().signum()<0||request.appliedAmount().scale()>2||request.appliedAmount().precision()-request.appliedAmount().scale()>12||(request.providerReference()!=null&&!request.providerReference().matches("[A-Za-z0-9._-]{4,80}"))||("CASH".equals(request.method())&&request.providerReference()!=null))throw new ResponseStatusException(BAD_REQUEST,"Valid tender method, amount and idempotency key required");
  var scope=retail.scope();
  retail.authorize(scope,username,"POS_VIEW","POS_SALE_CREATE",
      "CASH".equals(request.method())?"POS_TENDER_CASH_RECORD":"POS_TENDER_EXTERNAL_RECORD");
  var order=owned(username,id,false);String fingerprint=request.method()+"|"+request.appliedAmount().setScale(2)+"|"+(request.cashReceived()==null?"":request.cashReceived().stripTrailingZeros().toPlainString())+(request.providerReference()==null?"":"|"+request.providerReference());
  String hash;try{hash=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(fingerprint.getBytes(java.nio.charset.StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
  var prior=tenders(order).stream().filter(a->key.equals(a.key())).findFirst();if(prior.isPresent()){if(!hash.equals(prior.get().hash()))conflict("Idempotency key already used for a different tender");return summary(order);}
  payable(order,collected(order).signum()>0);var configured=terminalPolicy(order);var confirmed=collected(order);var remaining=order.total().subtract(confirmed);
  if(tenders(order).stream().anyMatch(PaymentAttempt::unresolved))conflict("Reconcile the existing external tender before another payment");
  if(confirmed.signum()==0&&lines.lines(order.tenant(),id).stream().anyMatch(line->line.manualDiscount().signum()>0))
   retail.authorize(scope,username,"POS_DISCOUNT_APPLY");
  if(request.appliedAmount().compareTo(remaining)>0||request.appliedAmount().signum()==0&&order.total().signum()!=0)throw new com.saumya.pos.shared.DomainProblem("PAYMENT_TOTAL_MISMATCH","Tender applied amount exceeds the remaining bill or is zero");
  if(!configured.split()&&(confirmed.signum()>0||request.appliedAmount().compareTo(remaining)!=0))conflict("Split tender is disabled for this outlet");
  PaymentAttempt attempt;
  if("CASH".equals(request.method())){
   var received=request.cashReceived();if(received==null||received.scale()>2||received.precision()-received.scale()>12||received.compareTo(request.appliedAmount())<0)throw new ResponseStatusException(BAD_REQUEST,"Cash received must cover the applied cash amount");
   attempt=PaymentAttempt.cash(order.tenant(),id,order.total(),request.appliedAmount(),received,key,hash,username,clock.instant());
  }else{
   if(request.cashReceived()!=null)throw new ResponseStatusException(BAD_REQUEST,"External tender cannot contain cash received");
   if(!terminalAvailable(configured,request.method()))conflict("This outlet does not offer the selected vendor terminal method");
   attempt=PaymentAttempt.terminal(order.tenant(),id,request.method(),terminalRules.token(configured.merchant(request.method()),80),request.appliedAmount(),order.total(),configured.currency(),clock.instant());
   if(request.providerReference()!=null)attempt.recordTerminalReference(terminalRules.token(request.providerReference(),80));
   attempt.command(key,hash);
  }
  attempts.saveAndFlush(attempt);if("CASH".equals(attempt.method()))events.publishEvent(new com.saumya.pos.shared.CashTenderRecorded(attempt.id(),order.tenant(),order.branch(),order.session(),id,attempt.cash(),attempt.change()));auditTender(scope,order,attempt,"TENDER_RECORD","NOT_RECORDED","Recorded "+attempt.method()+" tender");
  if("CASH".equals(request.method())&&collected(order).compareTo(order.total())==0)complete(order,attempt,false);
  return summary(order);
 }
 public TenderSummary finalizeTenders(String username,String id){
  var scope=retail.scope();
  retail.authorize(scope,username,"POS_VIEW","POS_SALE_CREATE");
  var order=owned(username,id,false);
  if(!"PAID".equals(order.status())){
   payable(order,true);
   complete(order,null,false);
  }
  return summary(order);
 }
 public record View(String orderId,String attemptId,String method,String state,BigDecimal amount,String merchantAccount,boolean mockEnabled,String message,boolean terminalEnabled,String orderStatus,String cashier,String reference,String reviewedBy,Instant reviewedAt,String evidenceReference,String paymentMode,String collectedBy,Instant collectedAt,BigDecimal orderTotal,String checkoutUrl,boolean paymentAvailable,String currency,String reviewReason){public View(String orderId,String attemptId,String method,String state,BigDecimal amount,String merchantAccount,boolean mockEnabled,String message,boolean terminalEnabled,String orderStatus,String cashier,String reference,String reviewedBy,Instant reviewedAt,String evidenceReference,String paymentMode,String collectedBy,Instant collectedAt){this(orderId,attemptId,method,state,amount,merchantAccount,mockEnabled,message,terminalEnabled,orderStatus,cashier,reference,reviewedBy,reviewedAt,evidenceReference,paymentMode,collectedBy,collectedAt,amount,null,false,null,null);}public View(String orderId,String attemptId,String method,String state,BigDecimal amount,String merchantAccount,boolean mockEnabled,String message,boolean terminalEnabled,String orderStatus,String cashier,String reference,String reviewedBy,Instant reviewedAt,String evidenceReference){this(orderId,attemptId,method,state,amount,merchantAccount,mockEnabled,message,terminalEnabled,orderStatus,cashier,reference,reviewedBy,reviewedAt,evidenceReference,null,null,null,amount,null,false,null,null);}}
 private void conflict(String reason){throw new ResponseStatusException(CONFLICT,reason);}
 private ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"Payment unavailable");}
    
    private DraftOrder owned(String username, String id, boolean online) {
        if (online) {
            retail.authorizeCustomer(username);
            long customer = customers.resolve(username);
            customers.lock(customer);
            var order = orders.lockCustomer(customer, id).orElseThrow(this::missing);
            return order;
        }
        var s = retail.scope();retail.authorize(s,username,"POS_VIEW");
        retail.lockOutlet(s);
        var order = orders.lock(s.tenant(), id).orElseThrow(this::missing);
  if(!"IN_STORE".equals(order.channel())||!Objects.equals(order.branch(),s.branch())||!username.equals(order.cashier()))throw missing();
  retail.requireAssignedSession(s,order.session());
  return order;
 }
 private void requireOnlineEntitlement(DraftOrder order,boolean write){
  if(entitlements==null)throw new ResponseStatusException(FORBIDDEN,"Tenant entitlement policy unavailable");
  entitlements.requireFeature(order.tenant(),"ORDERS",write);
  entitlements.requireFeature(order.tenant(),"CATALOG",false);
 }
 private BranchPolicyService.Policy terminalPolicy(DraftOrder order){return terminalPolicies.find(order.tenant(),order.branch()).orElseThrow(this::missing);}
 private VendorPaymentAccount verifiedMerchantAccount(DraftOrder order,String providerKey){
  if(vendorPaymentAccounts==null||providerKey==null||providerKey.isBlank())return null;
  return vendorPaymentAccounts.findByTenantIdAndProviderKey(order.tenant(),providerKey)
      .filter(account->"VERIFIED".equals(account.status())&&account.merchantAccountReference()!=null&&account.merchantAccountReference().length()<=80).orElse(null);
 }
 private boolean onlinePaymentAvailable(DraftOrder order){
  if(adapter==null||!adapter.available())return false;
  if("MOCK".equals(adapter.paymentMode()))return policy.enabled()&&"MOCK".equals(adapter.providerKey());
  return "LIVE".equals(adapter.paymentMode())&&verifiedMerchantAccount(order,adapter.providerKey())!=null;
 }
 private String merchantAccount(DraftOrder order,String mode,String providerKey){
  if("MOCK".equals(mode)){
   policy.requireMockEnabled();
   if(!"MOCK".equals(providerKey))throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Mock provider identity is invalid");
   return PaymentPolicy.mockMerchant(order.tenant());
  }
  if(!"LIVE".equals(mode))throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Unsupported payment adapter mode");
  VendorPaymentAccount account=verifiedMerchantAccount(order,providerKey);
  if(account==null)throw new ResponseStatusException(SERVICE_UNAVAILABLE,
      "This vendor has no verified merchant account for the configured live provider");
  return account.merchantAccountReference();
 }
 private View view(DraftOrder order){
  boolean online="ONLINE".equals(order.channel()),enabled=!online&&terminalPolicy(order).enabled();
  var attempt=attempts.findByTenantAndOrder(order.tenant(),order.id());
  String mode=online?(adapter==null?(policy.enabled()?"MOCK":"LIVE"):adapter.paymentMode()):"TERMINAL";
  boolean available=online&&onlinePaymentAvailable(order);
  String message=online
      ?("MOCK".equals(mode)?"Local/test simulation. No real funds are collected."
        :adapter==null||!adapter.available()?"No matching live payment-provider connector is configured."
        :!available?"The vendor's merchant account is not verified for the selected provider."
        :"A verified live payment-provider account is ready.")
      :"Prepare before collecting payment on the vendor's separate terminal. Only a different authorized supervisor can confirm external evidence. Unknown outcomes must be reconciled; do not charge again.";
  // Customer payment endpoints use this view. Vendor merchant references and
  // POS cashier/supervisor evidence remain in vendor-only tender review APIs.
  return attempt.map(a->new View(order.id(),a.id(),a.method(),a.state(),a.amount(),null,
      online&&"MOCK".equals(a.paymentMode())&&policy.enabled(),message,enabled,order.status(),null,
      a.reference(),null,null,null,a.paymentMode(),null,null,
      a.orderTotal(),a.checkoutUrl(),available,null,null))
      .orElseGet(()->new View(order.id(),null,null,"NOT_STARTED",order.total(),null,
          online&&"MOCK".equals(mode)&&policy.enabled(),message,enabled,order.status(),null,
          null,null,null,null,online?mode:"TERMINAL",null,null,order.total(),null,available,null,null));
 } public View status(String username,String id){
  var order=owned(username,id,true);
  if(!"ONLINE".equals(order.channel()))throw missing();
  requireOnlineEntitlement(order,false);
  return view(order);
 }
 private void payable(DraftOrder order){payable(order,false);}
 private void payable(DraftOrder order,boolean reconcilingFunds){
  payable(order,reconcilingFunds,null);
 }
 private void payable(DraftOrder order,boolean reconcilingFunds,PosService.Scope reviewerScope){
  if(order.exchangeReturnId()!=null)conflict("Exchange holds cannot be paid as ordinary sales");
  if(!"DRAFT".equals(order.status())||(!reconcilingFunds&&!order.expires().isAfter(clock.instant())))conflict("Reservation is not payable; reload or cancel it");
  if(!catalogue.vendor(order.tenant()).active())conflict("Vendor is not active");
  if("IN_STORE".equals(order.channel())){
   if(reviewerScope==null)retail.requireOpen(new PosService.Scope(order.tenant(),order.branch(),order.cashier()),order.session());
   else retail.requireOpenForPaymentReview(reviewerScope,order.cashier(),order.session());
   var outlet=terminalPolicy(order);
   if(outlet.buyerDetailsRequired()&&(outlet.invoiceRequired()||order.invoiceRequested()))
    buyers.requireInvoiceSnapshot(order.tenant(),order.id());
  }
  else if(catalogue.onlineBranch(order.tenant())!=order.stockBranch())conflict("Vendor stock location changed");
  for(var line:lines.lines(order.tenant(),order.id())){
   var p=reviewerScope==null
       ?catalogue.lockForSale(order.tenant(),line.product())
       :catalogue.lockForSaleForPaymentReview(order.tenant(),line.product());
   if(p.price().compareTo(line.price())!=0||p.taxRate().compareTo(line.rate())!=0||p.listPrice().compareTo(line.listPrice())!=0||p.discountPercent().compareTo(line.discountPercent())!=0)conflict("Price, tax or discount changed; cancel and recreate the draft");
  }
  if(packageOrderLines!=null&&packageOrderComponents!=null&&solarPackages!=null){
   for(var packageLine:packageOrderLines.findByIdTenantIdAndIdOrderIdOrderByIdPackageId(order.tenant(),order.id())){
    var currentPackage=solarPackages.publicPackageForPaymentValidation(
        order.tenant(),packageLine.packageId());
    if(currentPackage==null||currentPackage.version()!=packageLine.packageVersion()
        ||currentPackage.packagePrice().compareTo(packageLine.unitPrice())!=0
        ||currentPackage.taxRate().compareTo(packageLine.taxRate())!=0
        ||!currentPackage.name().equals(packageLine.name())||!currentPackage.systemType().equals(packageLine.systemType()))
      conflict("Solar package price, specifications or availability changed; cancel and recreate the reservation");
    var currentComponents=currentPackage.items();
    var snapshots=packageOrderComponents.findByIdTenantIdAndIdOrderIdOrderByIdPackageIdAscIdProductIdAsc(order.tenant(),order.id())
        .stream().filter(component->component.packageId()==packageLine.packageId()).toList();
    if(snapshots.size()!=currentComponents.size())conflict("Solar package component configuration changed; cancel and recreate the reservation");
    for(var snapshot:snapshots){
      var component=currentComponents.stream().filter(item->item.productId()==snapshot.productId()).findFirst().orElse(null);
      if(component==null||component.quantity()!=snapshot.quantityPerPackage()
          ||!component.componentRole().equals(snapshot.componentRole()))
        conflict("Solar package component configuration changed; cancel and recreate the reservation");
      if(reviewerScope==null)catalogue.lockForSale(order.tenant(),snapshot.productId());
      else catalogue.lockForSaleForPaymentReview(order.tenant(),snapshot.productId());
    }
   }
  }
  if(!reconcilingFunds&&!order.expires().isAfter(clock.instant()))conflict("Reservation expired during validation");
 }
 public View start(String username,String id,String method){
  policy.method(method);
  var order=owned(username,id,true);
  if(!"ONLINE".equals(order.channel()))throw missing();
  requireOnlineEntitlement(order,true);
  var prior=attempts.findByTenantAndOrder(order.tenant(),id);
  if(prior.isPresent()&&!"FAILED".equals(prior.get().state())){
   if(!prior.get().method().equals(method))conflict("Recover the existing payment; payment method is frozen");
   return view(order);
  }
  if(!onlinePaymentAvailable(order))throw new ResponseStatusException(SERVICE_UNAVAILABLE,
      "The selected payment adapter or verified vendor merchant account is unavailable");
  requireShipping(order);payable(order);
  String mode=adapter.paymentMode(),providerKey=adapter.providerKey();
  String merchant=merchantAccount(order,mode,providerKey);
  PaymentAttempt attempt=PaymentAttempt.online(order.tenant(),id,method,order.total(),order.total(),
      mode,providerKey,merchant,clock.instant());
  attempts.saveAndFlush(attempt);
  applyProviderResult(order,attempt,adapter.initiate(paymentRequest(order,attempt)));
  if("CONFIRMED".equals(attempt.state()))complete(order,attempt,true);
  attempts.flush();return view(order);
 }
 public View confirm(String username,String id,String attemptId){
  var order=owned(username,id,true);
  if(!"ONLINE".equals(order.channel()))throw missing();
  requireOnlineEntitlement(order,true);
  var attempt=attempts.findByTenantAndOrder(order.tenant(),id).orElseThrow(this::missing);
  if(!attempt.id().equals(attemptId))throw missing();
  if("CONFIRMED".equals(attempt.state())||"FAILED".equals(attempt.state()))return view(order);
  requireShipping(order);payable(order);
  if(attempt.amount().compareTo(order.total())!=0||attempt.orderTotal().compareTo(order.total())!=0
      ||adapter==null||!adapter.available()||!Objects.equals(adapter.paymentMode(),attempt.paymentMode())
      ||!Objects.equals(adapter.providerKey(),attempt.providerKey())
      ||!Objects.equals(merchantAccount(order,attempt.paymentMode(),attempt.providerKey()),attempt.merchant()))
    conflict("Payment adapter or verified merchant account changed; reconcile this attempt before retrying");
  applyProviderResult(order,attempt,adapter.resolve(paymentRequest(order,attempt)));
  if("CONFIRMED".equals(attempt.state()))complete(order,attempt,true);
  attempts.flush();return view(order);
 }
 private VendorPaymentAdapter.Request paymentRequest(DraftOrder order,PaymentAttempt attempt){
  return new VendorPaymentAdapter.Request(order.tenant(),order.id(),attempt.id(),attempt.method(),
      attempt.amount(),"INR",attempt.providerKey(),attempt.merchant());
 }
 private void applyProviderResult(DraftOrder order,PaymentAttempt attempt,VendorPaymentAdapter.Result result){
  if(result==null||result.outcome()==null||result.amount()==null
      ||!Objects.equals(result.providerKey(),attempt.providerKey())
      ||!Objects.equals(result.orderId(),order.id())
      ||!attempt.id().equals(result.attemptId())
      ||!attempt.merchant().equals(result.merchantAccount())
      ||attempt.amount().compareTo(result.amount())!=0||!"INR".equals(result.currency())
      ||result.reference()==null||result.reference().isBlank()||result.reference().length()>80
      ||(result.checkoutUrl()!=null&&result.checkoutUrl().length()>2048))
    conflict("Payment provider result does not match the original provider, order, merchant, attempt and amount");
  if(result.checkoutUrl()!=null&&(!"PENDING".equals(result.outcome())||!"LIVE".equals(attempt.paymentMode())||adapter==null
      ||!adapter.allowsCheckoutUrl(result.checkoutUrl())))
    conflict("Payment provider returned an unapproved checkout URL");
  attempt.checkoutUrl(result.checkoutUrl());
  switch(result.outcome()){
   case SUCCESS -> attempt.confirm(clock.instant(),result.reference());
   case FAILURE -> attempt.fail(clock.instant(),result.reference());
   case PENDING -> attempt.pending(result.reference());
  }
 }
 private void requireShipping(DraftOrder order){
  if(shipping==null||!"ONLINE".equals(order.channel()))return;
  String slug=catalogue.vendor(order.tenant()).slug();
  if(!shipping.appliesTo(slug))return;
  var delivery=buyers.snapshot(order.tenant(),order.id());
  shipping.requireEligible(slug,delivery==null?null:delivery.address());
 }
 private void complete(DraftOrder order,PaymentAttempt attempt,boolean online){
  complete(order,attempt,online,null);
 }

 /** Payment supervisors finalize on their own authenticated scope without changing sale ownership. */
 private void complete(DraftOrder order,PaymentAttempt attempt,boolean online,PosService.Scope finalizerScope){
  var confirmed=List.<PaymentAttempt>of();
  if(!online){
   var rows=tenders(order);
   confirmed=rows.stream().filter(a->"CONFIRMED".equals(a.state())).toList();
   var applied=confirmed.stream().map(PaymentAttempt::amount).reduce(BigDecimal.ZERO,BigDecimal::add);
   if(confirmed.isEmpty()||applied.compareTo(order.total())!=0||rows.stream().anyMatch(PaymentAttempt::unresolved))
    throw new com.saumya.pos.shared.DomainProblem("PAYMENT_TOTAL_MISMATCH","Confirmed tenders must equal the bill total");
  }
  String id=order.id();var saved=lines.lines(order.tenant(),id);
  var expected=new LinkedHashMap<Long,Integer>();
  var purchasedProducts=new LinkedHashMap<Long,Integer>();
  for(var line:saved){expected.merge(line.product(),line.quantity(),Math::addExact);purchasedProducts.put(line.product(),line.quantity());}
  var purchasedPackages=new LinkedHashMap<Long,Integer>();
  if(packageOrderLines!=null&&packageOrderComponents!=null){
   for(var packageLine:packageOrderLines.findByIdTenantIdAndIdOrderIdOrderByIdPackageId(order.tenant(),id)){
    purchasedPackages.put(packageLine.packageId(),packageLine.quantity());
    for(var component:packageOrderComponents.findByIdTenantIdAndIdOrderIdOrderByIdPackageIdAscIdProductIdAsc(order.tenant(),id)){
     if(component.packageId()!=packageLine.packageId())continue;
     int required=Math.multiplyExact(component.quantityPerPackage(),packageLine.quantity());
     expected.merge(component.productId(),required,Math::addExact);
    }
   }
  }
  PosService.Scope ownerScope=new PosService.Scope(order.tenant(),order.stockBranch(),online?"customer:"+order.customer():order.cashier());
  PosService.Scope actorScope=finalizerScope==null?ownerScope:finalizerScope;
  if(actorScope.tenant()!=ownerScope.tenant()||actorScope.branch()!=ownerScope.branch()||(online&&finalizerScope!=null))
   throw new IllegalStateException("Payment finalizer scope does not match sale ownership");
  // POS takes the outlet lock before stock locks. Online confirmation uses the same order.
  var allocation=online?retail.allocateReceiptForCustomer(order.tenant(),order.stockBranch(),order.customer(),order.id()):null;
  if(!stock.consume(order.tenant(),id).equals(expected))throw new IllegalStateException("Reservation does not match sale");
  if(online){
   order.payOnline(attempt.method(),attempt.paymentMode(),allocation.invoiceRequired(),clock.instant());
   documents.issue(ownerScope,actorScope,order,allocation,allocation.invoiceRequired(),true);orders.flush();
  } else {
   var receipt=retail.allocateReceipt(actorScope);boolean invoice=receipt.invoiceRequired()||order.invoiceRequested();
   var received=confirmed.stream().map(PaymentAttempt::cash).reduce(BigDecimal.ZERO,BigDecimal::add);
   var change=confirmed.stream().map(PaymentAttempt::change).reduce(BigDecimal.ZERO,BigDecimal::add);
   var reference=confirmed.stream().filter(PaymentAttempt::terminal).map(PaymentAttempt::reference)
       .filter(Objects::nonNull).reduce((first,last)->last).orElse(null);
   order.payTenders(confirmed.size()==1?confirmed.getFirst().method():"SPLIT",reference,received,change,receipt.number(),invoice,clock.instant());
   documents.issue(ownerScope,actorScope,order,receipt,invoice,false);orders.flush();
  }
  if(!online)events.publishEvent(new com.saumya.pos.shared.PosDraftStateChanged(order.tenant(),order.branch(),order.cashier(),order.session(),order.id(),order.status()));
  if(online)carts.archivePurchased(order.customer(),order.tenant(),purchasedProducts,purchasedPackages);
 }
    
    public View unknown(String username, String id, String attemptId) {
        var scope = retail.scope();
        retail.authorize(scope, username, "POS_VIEW", "POS_TENDER_EXTERNAL_RECORD");
        var order = owned(username, id, false);
        var a = tenders(order).stream().filter(t -> t.id().equals(attemptId)).findFirst().orElseThrow(this::missing);
        if (!a.id().equals(attemptId) || !a.terminal()) throw missing();
        if ("PENDING_VERIFICATION".equals(a.state())) {
            if (!"DRAFT".equals(order.status())) conflict("Only an unresolved draft tender can be marked unknown");
            retail.requireOpenForTender(new PosService.Scope(order.tenant(), order.branch(), username), order.session(), "POS_TENDER_EXTERNAL_RECORD");
            String before=a.state();
            a.unknown();
            attempts.flush();
            auditTender(scope,order,a,"TERMINAL_TENDER_UNKNOWN",before,"Terminal outcome unknown");
        }
        return tenderView(order, a, false);
    }
    
    /** Reconcile a pending/unknown terminal attempt through an authenticated provider. */
    public View reconcileProvider(String username, String id, String attemptId) {
  var scope = retail.scope();
  retail.authorize(scope, username, "POS_VIEW", "POS_TENDER_EXTERNAL_RECORD");
  var order = owned(username, id, false);
  var attempt = tenders(order).stream().filter(t -> t.id().equals(attemptId)).findFirst().orElseThrow(this::missing);
  if (!attempt.terminal() || !attempt.unresolved())
   throw new ResponseStatusException(CONFLICT, "Only an unresolved terminal tender can be reconciled");
  var status = terminalVerifier.verify(attempt, id);
  String before=attempt.state();
  String reviewer = "system:provider:" + status.providerKey();
  if (status.state() == PosTerminalPaymentGateway.State.UNKNOWN) {
   attempt.unknown();
  } else if (status.state() == PosTerminalPaymentGateway.State.CONFIRMED) {
   attempt.review(reviewer, "CONFIRM", status.providerReference(), status.evidenceReference(), "Authenticated provider status", clock.instant());
  } else {
   attempt.review(reviewer, "FAIL", status.providerReference(), status.evidenceReference(), "Authenticated provider status", clock.instant());
   if (collected(order).signum() == 0) {
    stock.release(order.tenant(), id);
    order.cancel("Terminal provider reported failure", clock.instant());
   }
  }
  attempts.flush();
  auditTender(scope,order,attempt,"TERMINAL_PROVIDER_RECONCILE",before,"Authenticated provider status");
  if ("CONFIRMED".equals(attempt.state()) && collected(order).compareTo(order.total()) == 0 && "DRAFT".equals(order.status())) {
   payable(order, true);
   complete(order, attempt, false);
  }
  return tenderView(order, attempt, false);
 }
 
 private DraftOrder supervisorOrder(PosService.Scope scope, String id, boolean readOnly) {
  retail.lockOutlet(scope);
  var order = orders.lock(scope.tenant(), id).orElseThrow(this::missing);
  if (!"IN_STORE".equals(order.channel()) || !Objects.equals(order.branch(), scope.branch())) throw missing();
  // Both paths require assignment to the original register. Mutations also require an open session.
  if(readOnly)retail.requireAssignedResourceSession(scope,order.cashier(),order.session(),"POS_TENDER_MANUAL_VERIFY");
  else retail.requireOpenForPaymentReview(scope,order.cashier(),order.session());
  return order;
 }
 
 public View reviewStatus(String username, String id, String attemptId) {
  var scope = retail.scope();retail.authorize(scope,username,"POS_TENDER_MANUAL_VERIFY");
  var order = supervisorOrder(scope,id,true);
  var terminal = tenders(order).stream().filter(PaymentAttempt::terminal).toList();
  var selected = attemptId == null
      ? terminal.stream().filter(PaymentAttempt::unresolved).findFirst().orElse(terminal.isEmpty()?null:terminal.getLast())
      : terminal.stream().filter(attempt -> attempt.id().equals(attemptId)).findFirst().orElse(null);
  if(selected==null)throw missing();
  return tenderView(order,selected,true);
 }

 public List<View> awaitingReview(String username) {
  var scope = retail.scope();retail.authorize(scope,username,"POS_TENDER_MANUAL_VERIFY");
  retail.requireAssignedRegisterScope(scope,"POS_TENDER_MANUAL_VERIFY");
  return attempts.awaitingReview(scope.tenant(),scope.branch(),scope.cashier(),
      org.springframework.data.domain.PageRequest.of(0,20)).stream()
      .map(a -> tenderView(orders.findByTenantIdAndId(scope.tenant(),a.order()).orElseThrow(this::missing),a,true))
      .toList();
 }
 
 public View finalizeVerified(String username, String id, String attemptId) {
  var scope = retail.scope();retail.authorize(scope,username,"POS_TENDER_MANUAL_VERIFY");
  var order = supervisorOrder(scope,id,false);
  terminalRules.independent(order.cashier(),scope.cashier());
  var a = tenders(order).stream().filter(t -> t.id().equals(attemptId)).findFirst().orElseThrow(this::missing);
  if(!a.terminal()||!"CONFIRMED".equals(a.state()))conflict("A confirmed terminal attempt is required");
  if(!scope.cashier().equals(a.reviewer()))
   throw new ResponseStatusException(FORBIDDEN,"Only the supervisor who verified the tender can finalize this review");
  if (!"PAID".equals(order.status()) && collected(order).compareTo(order.total()) == 0) {
   payable(order, true, scope);
   complete(order, a, false, scope);
  }
  return tenderView(order,a,true);
 }
 private void auditTender(PosService.Scope scope,DraftOrder order,PaymentAttempt attempt,String action,String before,String reason){
  retail.draftAudit(scope,action,order.id(),new PosService.DraftAuditEvidence(
      reason,attempt.reference(),attempt.amount(),attempt.id(),before,attempt.state()));
 }

 public record Review(String attemptId,String decision,String reference,String evidence,String reason){}
 
 public View verifyEvidence(String username, String id, Review request) {
  if (request == null) throw new ResponseStatusException(BAD_REQUEST, "Verification evidence required");
  terminalRules.decision(request.decision());
  String reference = terminalRules.token(request.reference(), 80), evidence = terminalRules.token(request.evidence(), 100), reason = terminalRules.reason(request.reason());
  var scope = retail.scope();retail.authorize(scope,username,"POS_TENDER_MANUAL_VERIFY");
  var order = supervisorOrder(scope,id,false);
  terminalRules.independent(order.cashier(), scope.cashier());
  var a = tenders(order).stream().filter(t -> t.id().equals(request.attemptId())).findFirst().orElseThrow(this::missing);
  if(!a.id().equals(request.attemptId())||!a.terminal())throw missing();
  if(a.amount().compareTo(order.total())>0)conflict("Tender amount does not match the original order");
  if(!a.unresolved()){if(username.equals(a.reviewer())&&reference.equals(a.reference())&&evidence.equals(a.evidence())&&reason.equals(a.reason())&&(("CONFIRM".equals(request.decision())&&"CONFIRMED".equals(a.state()))||("FAIL".equals(request.decision())&&"FAILED".equals(a.state()))))return tenderView(order,a,true);conflict("Tender already has another verification decision");}
  if(!"DRAFT".equals(order.status()))conflict("Tender does not belong to an unresolved draft");
  String before=a.state();
  if("CONFIRM".equals(request.decision())){a.review(username,request.decision(),reference,evidence,reason,clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));}
  else{a.review(username,request.decision(),reference,evidence,reason,clock.instant().truncatedTo(java.time.temporal.ChronoUnit.SECONDS));if(collected(order).signum()==0){stock.release(order.tenant(),id);order.cancel("Terminal payment verified failed: "+reason.substring(0,Math.min(210,reason.length())),clock.instant());orders.flush();}}
  attempts.flush();
  auditTender(scope,order,a,"CONFIRM".equals(request.decision())?"TERMINAL_TENDER_CONFIRM":"TERMINAL_TENDER_FAIL",before,reason);
  return tenderView(order,a,true);
 }
}
