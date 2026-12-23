package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.retail.BranchPolicyService;
import com.saumya.pos.cart.CartService;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.membership.TenantEntitlementPolicy;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.shared.Pricing;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service @Transactional
public class CheckoutService {
 @org.springframework.beans.factory.annotation.Autowired private CheckoutReceiptService receipts;
 @org.springframework.beans.factory.annotation.Autowired private ShippingEligibility shipping;
 @org.springframework.beans.factory.annotation.Autowired private SaleDocumentsService documents;
 @org.springframework.beans.factory.annotation.Autowired private BuyerDetailsService buyers;
 @org.springframework.beans.factory.annotation.Autowired private org.springframework.context.ApplicationEventPublisher events;
    @org.springframework.beans.factory.annotation.Autowired private PaymentAttemptRepository paymentAttempts;
    @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.checkout.internal.OrderPackageLineRepository packageOrderLines;
    @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.checkout.internal.OrderPackageComponentRepository packageOrderComponents;
    @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.catalog.SolarPackageService solarPackages;
    @org.springframework.beans.factory.annotation.Autowired private PaymentPolicy paymentPolicy;
    @org.springframework.beans.factory.annotation.Autowired private VendorPaymentAdapter onlinePaymentAdapter;
    @org.springframework.beans.factory.annotation.Autowired private VendorPaymentAccountRepository vendorPaymentAccounts;
    @org.springframework.beans.factory.annotation.Autowired private BranchPolicyService terminalPolicies;
    @org.springframework.beans.factory.annotation.Autowired private SaleDiscountService discounts;
 @org.springframework.beans.factory.annotation.Autowired private TenantEntitlementPolicy entitlements;
  @org.springframework.beans.factory.annotation.Autowired private com.saumya.pos.tenant.TenantLifecycleService tenantLifecycle;
    private final DraftRepository orders;private final DraftLineRepository lines;private final CartService carts;
    private final CustomerAccess customers;private final CatalogService catalogue;private final InventoryService stock;
    private final PosService retail;private final Pricing pricing;private final Clock clock;private final long ttl;private final DraftRecoveryPolicy recoveryPolicy;
    public CheckoutService(DraftRepository orders,DraftLineRepository lines,CartService carts,CustomerAccess customers,CatalogService catalogue,InventoryService stock,PosService retail,Pricing pricing,Clock clock,DraftRecoveryPolicy recoveryPolicy,@Value("${checkout.reservation-ttl-seconds:600}") long ttl){
        if(ttl<60||ttl>3600)throw new IllegalArgumentException("Reservation TTL must be 60..3600 seconds");
        this.orders=orders;this.lines=lines;this.carts=carts;this.customers=customers;this.catalogue=catalogue;this.stock=stock;this.retail=retail;this.pricing=pricing;this.clock=clock;this.ttl=ttl;this.recoveryPolicy=recoveryPolicy;
    }
    public record QuotationLineSnapshot(long productId,String name,int quantity,BigDecimal listPrice,BigDecimal unitPrice,BigDecimal discountPercent,BigDecimal taxRate,BigDecimal tax,BigDecimal total) {}
    public record Item(@Positive long productId,@Min(1) @Max(10000) int quantity) {}
    public record ExchangeHold(String returnId, BigDecimal returnValue, BigDecimal replacementTotal) {}
    public record PosDraft(@NotBlank String sessionId,@NotEmpty @Size(max=100) List<@Valid Item> items,
            boolean invoiceRequested,SaleDiscountService.Request discounts,@Valid BuyerDetailsPolicy.Input buyer,
            @com.fasterxml.jackson.annotation.JsonIgnore ExchangeHold exchangeHold) {
        public PosDraft(String sessionId,List<Item> items,boolean invoiceRequested,
                SaleDiscountService.Request discounts,BuyerDetailsPolicy.Input buyer){
            this(sessionId,items,invoiceRequested,discounts,buyer,null);
        }
    }
    public record OnlineDraft(@NotBlank @Size(max=36) String expectedCartId, @Size(max=1000) String deliveryAddress) {
        public OnlineDraft(String expectedCartId) { this(expectedCartId, null); }
    }
    public record ExchangeSettlement(String replacementOrderId,String returnId,BigDecimal expectedDifference,
            java.util.function.Supplier<BigDecimal> verifiedCredit) {}
    public record CashSale(@NotBlank String sessionId,@NotEmpty @Size(max=100) List<@Valid Item> items,
            @NotNull @DecimalMin("0.00") @Digits(integer=12,fraction=2) BigDecimal cashReceived,
            boolean invoiceRequested,SaleDiscountService.Request discounts,@Valid BuyerDetailsPolicy.Input buyer,
            @com.fasterxml.jackson.annotation.JsonIgnore ExchangeSettlement exchangeSettlement,boolean receiptRecoveryOnly) {
        public CashSale(String sessionId,List<Item> items,BigDecimal cashReceived,boolean invoiceRequested,
                SaleDiscountService.Request discounts,BuyerDetailsPolicy.Input buyer){
            this(sessionId,items,cashReceived,invoiceRequested,discounts,buyer,null,false);
        }
        public CashSale(String sessionId,List<Item> items,BigDecimal cashReceived,boolean invoiceRequested,
                SaleDiscountService.Request discounts,BuyerDetailsPolicy.Input buyer,ExchangeSettlement exchangeSettlement){
            this(sessionId,items,cashReceived,invoiceRequested,discounts,buyer,exchangeSettlement,false);
        }
    }
    public record Cash(@NotNull @DecimalMin("0.00") @Digits(integer=12,fraction=2) BigDecimal cashReceived) {}
    public record Cancel(@NotBlank @Size(max=250) String reason) {}
    public record Line(long productId,String name,int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,BigDecimal listPrice,BigDecimal discount,String description) {}
    public record PackageLine(long packageId,String sku,String name,String brand,String systemType,boolean batteryIncluded,
        int quantity,BigDecimal unitPrice,BigDecimal taxRate,BigDecimal tax,BigDecimal total,String warrantySummary,
        String technicalSpecifications,String description,BigDecimal systemCapacityKw) {}
    public record Draft(String id,String vendorName,String channel,String status,Instant expiresAt,BigDecimal total,
        List<Line> items,boolean paymentAvailable,String message,String sessionId,boolean expired,List<PackageLine> packages,String exchangeReturnId) {
        public Draft(String id,String vendorName,String channel,String status,Instant expiresAt,BigDecimal total,
                List<Line> items,boolean paymentAvailable,String message,String sessionId,boolean expired){
            this(id,vendorName,channel,status,expiresAt,total,items,paymentAvailable,message,sessionId,expired,List.of(),null);
        }
    }
    private ResponseStatusException missing(){return new ResponseStatusException(NOT_FOUND,"Draft unavailable");}
    private void conflict(String message){throw new ResponseStatusException(CONFLICT,message);}
    private String sha(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private String key(String actor,String key){if(key==null||!key.matches("[A-Za-z0-9_-]{8,80}"))throw new ResponseStatusException(BAD_REQUEST,"Valid Idempotency-Key required");return "draft-"+sha(actor+"|"+key);}
    private List<DraftLine> stored(DraftOrder order){return lines.lines(order.tenant(),order.id());}
    private boolean onlinePaymentAvailable(DraftOrder order){
        if(onlinePaymentAdapter==null||!onlinePaymentAdapter.available())return false;
        if("MOCK".equals(onlinePaymentAdapter.paymentMode()))return paymentPolicy!=null&&paymentPolicy.enabled();
        if(!"LIVE".equals(onlinePaymentAdapter.paymentMode())||vendorPaymentAccounts==null
                ||onlinePaymentAdapter.providerKey()==null||onlinePaymentAdapter.providerKey().isBlank())return false;
        return vendorPaymentAccounts.findByTenantIdAndProviderKey(order.tenant(),onlinePaymentAdapter.providerKey())
            .filter(account->"VERIFIED".equals(account.status())&&account.merchantAccountReference()!=null&&account.merchantAccountReference().length()<=80).isPresent();
    }
    private Draft view(DraftOrder order){return view(order,stored(order));}
    private Draft view(DraftOrder order,List<DraftLine> savedLines){
        boolean expired=recoveryPolicy.expired(order.status(),order.expires(),clock.instant());
        boolean paymentAvailable=("ONLINE".equals(order.channel())?onlinePaymentAvailable(order)
            :terminalPolicies.find(order.tenant(),order.branch()).map(BranchPolicyService.Policy::enabled).orElse(false))
            &&!expired&&"DRAFT".equals(order.status())&&order.exchangeReturnId()==null;
        return new Draft(order.id(),catalogue.vendor(order.tenant()).name(),order.channel(),order.status(),
            order.expires(),order.total(),savedLines.stream().map(l->new Line(l.product(),l.name(),l.quantity(),
            l.price(),l.rate(),l.tax(),l.total(),l.listPrice(),l.discount(),l.description())).toList(),paymentAvailable,
            order.exchangeReturnId()==null?recoveryPolicy.message(order.status(),expired):"Exchange replacement reservation",
            order.session(),expired,packageLines(order),order.exchangeReturnId());
    }
    private List<PackageLine> packageLines(DraftOrder order){
        if(packageOrderLines==null)return List.of();
        return packageOrderLines.findByIdTenantIdAndIdOrderIdOrderByIdPackageId(order.tenant(),order.id()).stream()
            .map(line->new PackageLine(line.packageId(),line.sku(),line.name(),line.brand(),line.systemType(),
                line.batteryIncluded(),line.quantity(),line.unitPrice(),line.taxRate(),line.tax(),line.total(),
                line.warrantySummary(),line.technicalSpecifications(),line.description(),line.systemCapacityKw())).toList();
    }
    private Draft replay(DraftOrder order,String hash){if(!hash.equals(order.hash()))conflict("Idempotency key already used for a different draft request");return view(order);}
    private BuyerDetailsPolicy.Input deliveryDetails(String address) {
        if(address==null)return null;
        var delivery=buyers.canonical(new BuyerDetailsPolicy.Input(null,null,null,address));
        if(delivery==null)throw new ResponseStatusException(BAD_REQUEST,"Enter a delivery address");
        return delivery;
    }

    // A retry waiting on the customer lock must see the first request's committed order and cart.
    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Draft online(String username,String clientKey,OnlineDraft request){
        retail.authorizeCustomer(username);
        long customer=customers.resolve(username);customers.lock(customer);
        var delivery=deliveryDetails(request.deliveryAddress());
        String key=key("ONLINE:"+customer,clientKey);
        var prior=orders.findByCustomerIdAndKey(customer,key);
        var cart=carts.cart(customer);
        if(!Objects.equals(cart.id(),request.expectedCartId())||(cart.items().isEmpty()&&cart.packages().isEmpty()))
            conflict("Cart changed or is empty; reload first");
        StringBuilder cartFingerprint=new StringBuilder(request.expectedCartId());
        cart.items().stream().sorted(Comparator.comparingLong(CartService.CartLine::productId))
            .forEach(line->cartFingerprint.append("|P:").append(line.productId()).append(':').append(line.quantity()));
        cart.packages().stream().sorted(Comparator.comparingLong(CartService.PackageCartLine::packageId))
            .forEach(line->cartFingerprint.append("|S:").append(line.packageId()).append(':').append(line.quantity())
                .append(':').append(line.packageVersion()).append(':').append(line.unitPrice()).append(':').append(line.taxRate()));
        String hash=sha(cartFingerprint+(delivery==null?"":"|DELIVERY|"+buyers.fingerprint(delivery)));
        if(prior.isPresent())return replay(prior.get(),hash);
        if(cart.items().stream().anyMatch(line->!line.available())
                ||cart.packages().stream().anyMatch(line->!line.available()||line.priceChanged()))
            conflict("Cart contains unavailable items or a solar package whose price/details changed; review the cart first");
        var vendor=catalogue.activeVendor(cart.vendorSlug());
        if(entitlements==null)throw new ResponseStatusException(FORBIDDEN,"Tenant entitlement policy unavailable");
        entitlements.requireFeature(vendor.id(),"ORDERS",true);
        entitlements.requireFeature(vendor.id(),"CATALOG",false);
        if(shipping!=null)shipping.requireEligible(vendor.slug(),delivery==null?null:delivery.address());
        long branch=catalogue.onlineBranch(vendor.id());
        var draft=create(vendor.id(),customer,null,null,null,"ONLINE",key,hash,branch,"ONLINE:"+customer,
            cart.items().stream().map(i->new Item(i.productId(),i.quantity())).toList(),false,null,
            carts.packageItemsForCheckout(customer,request.expectedCartId()));
        if(delivery!=null)buyers.capture(vendor.id(),draft.id(),delivery,false);
        return draft;
    }
    
    public Draft pos(String username, String clientKey, PosDraft request) {
        var scope=retail.scope();retail.authorize(scope,username,"POS_VIEW","POS_SALE_CREATE");
        if(request.exchangeHold()==null)return reservePos(scope, clientKey, request, "POS", "");
        retail.authorize(scope,username,"POS_REFUND_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD","POS_SALE_CANCEL");
        retail.lockOutlet(scope);
        return reservePos(scope,clientKey,request,"POS_EXCHANGE",request.exchangeHold().toString());
    }
    
    public Map<String, Object> cashSale(String username, String clientKey, CashSale request) {
        validateCash(request.cashReceived());
        var scope = retail.scope();retail.authorize(scope,username,"POS_SALE_CREATE","POS_TENDER_CASH_RECORD","POS_RECEIPT_VIEW");
        retail.lockOutlet(scope);
        if(request.exchangeSettlement()!=null)
            return settleExchange(scope,request.sessionId(),request.exchangeSettlement());
        if(request.receiptRecoveryOnly())
            return recoverCashReceipt(scope,clientKey,request);
        var draft=reservePos(scope,clientKey,new PosDraft(request.sessionId(),request.items(),request.invoiceRequested(),request.discounts(),request.buyer()),"POS_CASH","|CASH|"+request.cashReceived().setScale(2).toPlainString());
        return finalizeOwnedCash(scope,draft.id(),request.cashReceived());
    }
    private Map<String,Object> recoverCashReceipt(PosService.Scope scope,String clientKey,CashSale request){
        String saleKey=key("POS_CASH:"+scope.cashier(),clientKey);
        var order=orders.findByTenantIdAndKey(scope.tenant(),saleKey).orElseThrow(this::missing);
        owned(scope,order);
        if(!Objects.equals(order.session(),request.sessionId())||!"PAID".equals(order.status())
                ||request.cashReceived().compareTo(order.cash())!=0)throw missing();
        return receipts.receipt(scope,order.id());
    }
    private Map<String,Object> settleExchange(PosService.Scope scope,String session,ExchangeSettlement settlement){
        retail.authorize(scope,scope.cashier(),"POS_VIEW","POS_REFUND_VIEW","POS_REFUND_APPROVE","POS_REFUND_CASH_RECORD");
        var order=orders.lock(scope.tenant(),settlement.replacementOrderId()).orElseThrow(this::missing);
        owned(scope,order);
        if(!Objects.equals(order.session(),session)||!Objects.equals(order.exchangeReturnId(),settlement.returnId())
                ||order.exchangeReturnValue()==null)throw missing();
        BigDecimal difference=order.total().subtract(order.exchangeReturnValue());
        if(settlement.expectedDifference()==null||difference.compareTo(settlement.expectedDifference())!=0)
            conflict("Exchange difference changed; reload the held replacement");
        if("PAID".equals(order.status()))return receipts.receipt(scope,order.id());

        paymentPolicy.requireMockEnabled();
        if(paymentPolicy.mockOutcome()!=VendorPaymentAdapter.Outcome.SUCCESS)
            conflict("Mock exchange adjustment was not confirmed; no stock or funds moved");
        retail.requireOpen(scope,session);
        if(!"DRAFT".equals(order.status())||!order.expires().isAfter(clock.instant()))
            conflict("Exchange hold is no longer payable");
        if(order.exchangeReturnValue().compareTo(settlement.verifiedCredit().get())!=0)
            conflict("Return value changed; cancel the hold and recalculate the exchange");

        var expected=validateHeldLines(scope,order);
        var receipt=retail.allocateReceipt(scope);
        if(receipt.invoiceRequired()||order.invoiceRequested())
            conflict("Exchange settlement requires approved tax-invoice and credit-note handling");
        var consumed=stock.consume(scope.tenant(),order.id());
        if(consumed.isEmpty()||!consumed.equals(expected))
            throw new IllegalStateException("Reservation does not match exchange snapshots");
        order.settleExchange(receipt.number(),clock.instant());
        documents.issue(scope,order,receipt,false,false);
        orders.flush();
        posState(order);
        return receipts.receipt(scope,order.id());
    }
    private void validateCash(BigDecimal cash){if(cash==null||cash.signum()<0||cash.scale()>2||cash.precision()-cash.scale()>12)throw new ResponseStatusException(BAD_REQUEST,"Cash must be non-negative with at most 12 integer and two fractional digits");}
    private Draft reservePos(PosService.Scope scope,String clientKey,PosDraft request,String operation,String cashFingerprint){
        String key=key(operation+":"+scope.cashier(),clientKey);
        var buyer=buyers.canonical(request.buyer());
        String hash=sha(request.sessionId()+"|"+request.items().stream().sorted(Comparator.comparingLong(Item::productId)).toList()+"|"+request.invoiceRequested()+"|"+request.discounts()+(buyer==null?"":"|BUYER|"+sha(buyers.fingerprint(buyer)))+cashFingerprint);
        var exchange=request.exchangeHold();
        var prior=exchange==null?orders.findByTenantIdAndKey(scope.tenant(),key):orders.lockByTenantAndKey(scope.tenant(),key);
        if(prior.isPresent()){owned(scope,prior.get());return replay(prior.get(),hash);}
        retail.requireOpen(scope,request.sessionId());
        if(exchange!=null&&!orders.findByTenantIdAndBranchIdAndExchangeReturnIdAndStatus(
                scope.tenant(),scope.branch(),exchange.returnId(),"DRAFT").isEmpty())conflict("Resolve the existing replacement hold first");
        var result=create(scope.tenant(),null,scope.branch(),scope.cashier(),request.sessionId(),"IN_STORE",key,hash,scope.branch(),"POS:"+sha(scope.cashier()+"|"+request.sessionId()),request.items(),request.invoiceRequested(),request.discounts());
        var config=terminalPolicies.find(scope.tenant(),scope.branch()).orElseThrow(this::missing);buyers.capture(scope.tenant(),result.id(),buyer,config.buyerDetailsRequired()&&(config.invoiceRequired()||request.invoiceRequested()));
        retail.draftAudit(scope,"DRAFT_RESERVE",result.id());
        if(exchange==null)return result;
        if(result.total().compareTo(exchange.replacementTotal())!=0)
            conflict("Replacement price changed; refresh the exchange estimate");
        var order=orders.lock(scope.tenant(),result.id()).orElseThrow(this::missing);
        order.markExchange(exchange.returnId(),exchange.returnValue());
        orders.flush();
        return view(order);
    }
    /**
     * Converts an already accepted, server-priced quotation into the normal ONLINE order draft.
     * The quotation id is the stable idempotency namespace, so replay cannot create a second order.
     * Caller must be the same authenticated global customer whose identity accepted the quote.
     */
    public Draft fromAcceptedQuotation(long tenant,long customer,long quotationId,
            BigDecimal quotedTotal,List<QuotationLineSnapshot> snapshots,String deliveryAddress,String convertedOrderId){
        var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!authentication.isAuthenticated())
            throw new ResponseStatusException(UNAUTHORIZED,"Authenticated customer required");
        long resolved=customers.resolve(authentication.getName());
        if(resolved!=customer)throw new ResponseStatusException(FORBIDDEN,"Quotation customer identity mismatch");
        customers.lock(customer);
        if(tenant<=0||quotationId<=0||snapshots==null||snapshots.isEmpty()||snapshots.size()>100
                ||quotedTotal==null||quotedTotal.signum()<0)
            throw new ResponseStatusException(BAD_REQUEST,"Accepted quotation snapshots are invalid");

        String orderKey=key("QUOTATION:"+tenant+":"+quotationId,"accepted-quotation");
        StringBuilder fingerprint=new StringBuilder("QUOTATION|").append(tenant).append('|')
            .append(customer).append('|').append(quotationId).append('|').append(quotedTotal.toPlainString());
        snapshots.stream().sorted(Comparator.comparingLong(QuotationLineSnapshot::productId)).forEach(line ->
            fingerprint.append('|').append(line.productId()).append(':').append(line.quantity()).append(':')
                .append(line.unitPrice()).append(':').append(line.taxRate()).append(':')
                .append(line.tax()).append(':').append(line.total()).append(':').append(line.name()));
        String requestHash=sha(fingerprint.toString());
        if(convertedOrderId!=null){
            // Identity resolution may have started a repeatable-read snapshot before another accept committed.
            var existing=orders.lock(tenant,convertedOrderId).orElseThrow(this::missing);
            if(!Objects.equals(existing.customer(),customer)||!"ONLINE".equals(existing.channel()))
                throw missing();
            if(!requestHash.equals(existing.hash()))conflict("Idempotency key already used for a different draft request");
            return view(existing,lines.lockedLines(tenant,existing.id()));
        }
        var prior=orders.findByTenantIdAndKey(tenant,orderKey);
        if(prior.isPresent()){
            DraftOrder existing=prior.get();
            if(!Objects.equals(existing.customer(),customer)||!"ONLINE".equals(existing.channel()))
                throw missing();
            return replay(existing,requestHash);
        }

        var vendor=catalogue.vendor(tenant);
        if(!vendor.active())throw new ResponseStatusException(FORBIDDEN,"Vendor is not active for order conversion");
        if(entitlements==null)throw new ResponseStatusException(FORBIDDEN,"Tenant entitlement policy unavailable");
        entitlements.requireFeature(tenant,"ORDERS",true);
        entitlements.requireFeature(tenant,"CATALOG",false);
        var delivery=deliveryDetails(deliveryAddress);
        if(shipping!=null)shipping.requireEligible(vendor.slug(),delivery==null?null:delivery.address());
        long branch=catalogue.onlineBranch(tenant);
        String owner="ONLINE:"+customer;
        if(orders.existsByTenantIdAndDraftOwner(tenant,owner))
            conflict("Resolve the existing reserved draft before converting this quotation");

        String id=UUID.randomUUID().toString();
        Instant expires=clock.instant().plusSeconds(ttl);
        List<DraftLine> saved=new ArrayList<>();
        Set<Long> seen=new HashSet<>();
        BigDecimal calculatedTotal=BigDecimal.ZERO;
        for(QuotationLineSnapshot line:snapshots.stream()
                .sorted(Comparator.comparingLong(QuotationLineSnapshot::productId)).toList()){
            if(line.productId()<=0||line.quantity()<1||line.quantity()>10000||!seen.add(line.productId()))
                throw new ResponseStatusException(BAD_REQUEST,"Quotation contains an invalid or duplicate product line");
            if(line.name()==null||line.name().isBlank()||line.name().length()>160
                    ||line.listPrice()==null||line.unitPrice()==null||line.discountPercent()==null
                    ||line.taxRate()==null||line.tax()==null||line.total()==null
                    ||line.listPrice().signum()<0||line.unitPrice().signum()<0
                    ||line.discountPercent().signum()<0||line.discountPercent().compareTo(new BigDecimal("100"))>0
                    ||line.taxRate().signum()<0||line.taxRate().compareTo(new BigDecimal("100"))>0)
                throw new ResponseStatusException(BAD_REQUEST,"Quotation line snapshot is invalid");

            catalogue.lockForSale(tenant,line.productId()); // revalidate same-tenant product remains published
            var amount=pricing.line(line.unitPrice(),line.taxRate(),line.quantity());
            if(amount.tax().compareTo(line.tax())!=0||amount.total().compareTo(line.total())!=0)
                throw new ResponseStatusException(CONFLICT,"Quotation price snapshot failed integrity validation");
            calculatedTotal=calculatedTotal.add(line.total());
            saved.add(new DraftLine(tenant,id,line.productId(),line.name(),line.quantity(),
                line.unitPrice(),line.taxRate(),line.tax(),line.total(),line.listPrice(),line.discountPercent()));
        }
        if(calculatedTotal.compareTo(quotedTotal)!=0)
            throw new ResponseStatusException(CONFLICT,"Quotation total does not match its immutable line snapshots");

        var order=orders.saveAndFlush(new DraftOrder(id,tenant,customer,null,null,null,"ONLINE",
            orderKey,requestHash,calculatedTotal,branch,owner,expires,false));
        lines.saveAllAndFlush(saved);
        for(var line:saved)stock.reserve(tenant,branch,line.product(),line.quantity(),id,expires);
        if(delivery!=null)buyers.capture(tenant,id,delivery,false);
        return view(order);
    }

    private Draft create(long tenant,Long customer,Long posBranch,String cashier,String session,String channel,String key,String hash,long branch,String owner,List<Item> items,boolean invoice,SaleDiscountService.Request discountRequest){
        return create(tenant,customer,posBranch,cashier,session,channel,key,hash,branch,owner,items,invoice,discountRequest,List.of());
    }
    private Draft create(long tenant,Long customer,Long posBranch,String cashier,String session,String channel,String key,String hash,long branch,String owner,
            List<Item> items,boolean invoice,SaleDiscountService.Request discountRequest,List<CartService.PackagePurchaseLine> packageItems){
        int productCount=items==null?0:items.size(),packageCount=packageItems==null?0:packageItems.size();
        if(productCount+packageCount==0||productCount+packageCount>100)
            throw new ResponseStatusException(BAD_REQUEST,"Draft requires 1..100 distinct products or solar packages");
        if(orders.existsByTenantIdAndDraftOwner(tenant,owner))conflict("Resolve the existing reserved draft first");
        String id=UUID.randomUUID().toString();
        // Orders and stock reservations persist expiration at whole-second precision.
        Instant expires=clock.instant().plusSeconds(ttl).truncatedTo(java.time.temporal.ChronoUnit.SECONDS);
        record ProductQuote(CatalogService.ProductInfo product, int quantity) {}
        var quoted = new ArrayList<ProductQuote>();
        var seen = new HashSet<Long>();
        // Acquire stock locks in product order even when a package adds components.
        var requiredStock=new TreeMap<Long,Integer>();
        for(var item:items.stream().sorted(Comparator.comparingLong(Item::productId)).toList()){
            if(!seen.add(item.productId()))conflict("Duplicate product");
            var p=catalogue.lockForSale(tenant,item.productId());
            quoted.add(new ProductQuote(p, item.quantity()));
            requiredStock.put(p.id(),item.quantity());
        }
        var packageHeaders=new ArrayList<com.saumya.pos.checkout.internal.OrderPackageLine>();
        var packageComponents=new ArrayList<com.saumya.pos.checkout.internal.OrderPackageComponent>();
        BigDecimal packageTotal=BigDecimal.ZERO;
        for(var cartItem:(packageItems==null?List.<CartService.PackagePurchaseLine>of():packageItems).stream()
                .sorted(Comparator.comparingLong(CartService.PackagePurchaseLine::packageId)).toList()){
            if(solarPackages==null||packageOrderLines==null||packageOrderComponents==null)
                throw new ResponseStatusException(SERVICE_UNAVAILABLE,"Solar package checkout is unavailable");
            var current=solarPackages.publicPackageForCheckout(catalogue.vendor(tenant).slug(),cartItem.packageId(),cartItem.quantity());
            if(current==null||!current.inStock())
                throw new ResponseStatusException(CONFLICT,"Solar package or one of its components is unavailable");
            if(current.version()!=cartItem.packageVersion()
                    ||current.packagePrice().compareTo(cartItem.unitPrice())!=0
                    ||current.taxRate().compareTo(cartItem.taxRate())!=0)
                throw new ResponseStatusException(CONFLICT,"Solar package changed after it was added to the cart; review the current package price and details");
            var amount=pricing.line(current.packagePrice(),current.taxRate(),cartItem.quantity());
            packageTotal=packageTotal.add(amount.total());
            packageHeaders.add(new com.saumya.pos.checkout.internal.OrderPackageLine(tenant,id,current.id(),current.version(),
                current.sku(),current.name(),current.brand(),current.systemType(),current.batteryIncluded(),
                current.warrantySummary(),current.technicalSpecifications(),current.description(),current.systemCapacityKw(),
                cartItem.quantity(),current.packagePrice(),current.taxRate(),amount.tax(),amount.total()));
            for(var component:current.items()){
                int required;
                try{required=Math.multiplyExact(component.quantity(),cartItem.quantity());
                    requiredStock.merge(component.productId(),required,Math::addExact);}
                catch(ArithmeticException overflow){throw new ResponseStatusException(BAD_REQUEST,"Solar package component quantity exceeds supported limits");}
                packageComponents.add(new com.saumya.pos.checkout.internal.OrderPackageComponent(tenant,id,current.id(),
                    component.productId(),component.componentRole(),component.sku(),component.name(),component.quantity(),
                    component.unitPrice(),component.taxRate(),component.ratedPowerWatts(),component.maxPvArrayWatts(),
                    component.batteryBusVoltageV(),component.nominalCapacityWh(),component.datasheetUrl()));
            }
        }
        // The legacy product discount calculator requires at least one product line.
        // Package-only carts are priced/taxed by the package header above and must not
        // be forced through a synthetic or zero-value product line.
        var priced=quoted.isEmpty()?List.<com.saumya.pos.shared.BillPricing.Line>of():
            discounts.calculate(tenant,quoted.stream().map(line->new com.saumya.pos.shared.BillPricing.Input(
                line.product().id(),line.product().price(),line.quantity(),line.product().taxRate(),BigDecimal.ZERO)).toList(),
                discountRequest);
        var saved = new ArrayList<DraftLine>();
        BigDecimal total = packageTotal;
        for (int i = 0; i < quoted.size(); i++) {
            var quote = quoted.get(i);
            var product = quote.product();
            var amount = priced.get(i);
            var line = new DraftLine(tenant,id,product.id(),product.name(),quote.quantity(),product.price(),
                    product.taxRate(),amount.tax(),amount.total(),product.listPrice(),product.discountPercent(),product.description());
            line.manualDiscount(amount.manualDiscount(),amount.tax(),amount.total());
            saved.add(line);
            total = total.add(amount.total());
        }
        var order=orders.saveAndFlush(new DraftOrder(id,tenant,customer,posBranch,cashier,session,channel,key,hash,total,branch,owner,expires,invoice));
        if(discountRequest!=null)order.discountReason(discountRequest.reason());
        lines.saveAllAndFlush(saved);
        if(!packageHeaders.isEmpty())packageOrderLines.saveAllAndFlush(packageHeaders);
        if(!packageComponents.isEmpty())packageOrderComponents.saveAllAndFlush(packageComponents);
        for(var required:requiredStock.entrySet())stock.reserve(tenant,branch,required.getKey(),required.getValue(),id,expires);
        posState(order);return view(order);
    }
    private void posState(DraftOrder order){if("IN_STORE".equals(order.channel()))events.publishEvent(new com.saumya.pos.shared.PosDraftStateChanged(order.tenant(),order.branch(),order.cashier(),order.session(),order.id(),order.status()));}
    
    private void owned(PosService.Scope scope, DraftOrder order) {
        if (!"IN_STORE".equals(order.channel()) || !Objects.equals(order.branch(), scope.branch()) || !scope.cashier().equals(order.cashier()))
            throw missing();
    }
    
    public List<Draft> onlineList(String username) {
        retail.authorizeCustomer(username);
        long customer = customers.resolve(username);
        return orders.findTop20ByCustomerIdAndChannelOrderByExpiresAtDesc(customer, "ONLINE").stream().map(this::view).toList();
    }
    
    public List<Draft> posList(String username, String session) {
        var s = retail.scope();retail.authorize(s,username,"POS_VIEW");
        retail.requireAssignedSession(s,session);
        return orders.findTop20ByTenantIdAndBranchIdAndCashierAndSessionIdAndExpiresAtIsNotNullOrderByExpiresAtDesc(s.tenant(), s.branch(), s.cashier(), session).stream().map(this::view).toList();
    }
    
    public Draft cancelOnline(String username, String id, String reason) {
        retail.authorizeCustomer(username);
        var order = orders.lockCustomer(customers.resolve(username), id).orElseThrow(this::missing);
        cancel(order, reason);
        return view(order);
    }
    
    public Draft cancelPos(String username, String id, String reason) {
        var s = retail.scope();retail.authorize(s,username,"POS_SALE_CANCEL");
        var order = orders.lock(s.tenant(), id).orElseThrow(this::missing);
        owned(s, order);
        if ("DRAFT".equals(order.status())) retail.requireOpen(s,order.session());
        if (cancel(order, reason)) retail.draftAudit(s, "DRAFT_CANCEL", id,new PosService.DraftAuditEvidence(reason));
        return view(order);
    }
    private boolean cancel(DraftOrder order,String reason){if("PAID".equals(order.status()))conflict("Paid sales require the return/refund workflow");if(unresolvedTerminal(order))conflict("Reconcile the terminal payment before cancelling or releasing stock");if("DRAFT".equals(order.status())){stock.release(order.tenant(),order.id());buyers.discardUnpaid(order.tenant(),order.id());order.cancel(reason.strip(),clock.instant());orders.flush();posState(order);return true;}return false;}
    
    private boolean unresolvedTerminal(DraftOrder order) {
        return paymentAttempts.findAllByTenantAndOrderOrderByCreatedAscIdAsc(order.tenant(), order.id()).stream().anyMatch(a -> a.unresolved() || "CONFIRMED".equals(a.state()));
    }
    
    public Map<String, Object> finalizeCash(String username, String id, BigDecimal cash) {
        validateCash(cash);var scope=retail.scope();
        retail.authorize(scope,username,"POS_SALE_CREATE","POS_TENDER_CASH_RECORD","POS_RECEIPT_VIEW");
        return finalizeOwnedCash(scope, id, cash);
    }
    private Map<String,Object> finalizeOwnedCash(PosService.Scope s,String id,BigDecimal cash){
        retail.lockOutlet(s);var order=orders.lock(s.tenant(),id).orElseThrow(this::missing);owned(s,order);
        if(order.exchangeReturnId()!=null)conflict("Exchange holds cannot be paid as ordinary sales");
        if("PAID".equals(order.status())){if(cash.compareTo(order.cash())!=0)conflict("Cash amount differs from completed sale");return receipts.receipt(s,id);}
        if(paymentAttempts.findByTenantAndOrder(s.tenant(),id).isPresent())conflict("This draft uses an external payment attempt; recover that payment instead of collecting cash");
        retail.requireOpen(s,order.session());
        if(!"DRAFT".equals(order.status())||!order.expires().isAfter(clock.instant()))conflict("Draft is cancelled or expired; refresh/cancel it before starting another sale");
        if(stored(order).stream().anyMatch(line->line.manualDiscount().signum()>0))
            retail.authorize(s,s.cashier(),"POS_DISCOUNT_APPLY");
        if(cash.compareTo(order.total())<0)conflict("Cash received is below amount due");
        var config=terminalPolicies.find(s.tenant(),s.branch()).orElseThrow(this::missing);
        if(config.buyerDetailsRequired()&&(config.invoiceRequired()||order.invoiceRequested()))
            buyers.requireInvoiceSnapshot(s.tenant(),id);
        var expected=validateHeldLines(s,order);
        var consumed=stock.consume(s.tenant(),id);
        if(consumed.isEmpty()||!consumed.equals(expected))throw new IllegalStateException("Reservation does not match draft snapshots");
        var receipt=retail.allocateReceipt(s);boolean invoice=receipt.invoiceRequired()||order.invoiceRequested();
        var tender=paymentAttempts.saveAndFlush(PaymentAttempt.cash(order.tenant(),id,order.total(),order.total(),cash,"cash-finalize",sha(cash.setScale(2).toPlainString()),s.cashier(),clock.instant()));
        events.publishEvent(new com.saumya.pos.shared.CashTenderRecorded(tender.id(),order.tenant(),order.branch(),order.session(),id,tender.cash(),tender.change()));
        order.pay(cash,receipt.number(),invoice,clock.instant());documents.issue(s,order,receipt,invoice,false);orders.flush();posState(order);
        return receipts.receipt(s,id);
    }
    private Map<Long,Integer> validateHeldLines(PosService.Scope scope,DraftOrder order){
        var expected=new LinkedHashMap<Long,Integer>();
        for(var line:stored(order)){
            var product=catalogue.lockForSale(scope.tenant(),line.product());
            if(product.price().compareTo(line.price())!=0||product.taxRate().compareTo(line.rate())!=0
                    ||product.listPrice().compareTo(line.listPrice())!=0||product.discountPercent().compareTo(line.discountPercent())!=0)
                conflict("Catalogue price/tax changed; cancel and recreate the draft");
            expected.put(line.product(),line.quantity());
        }
        if(!order.expires().isAfter(clock.instant()))conflict("Draft expired while validating catalogue; refresh/cancel it");
        return expected;
    }
    public void expire(long tenant,String id){
        var authentication=org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        if(authentication==null||!authentication.isAuthenticated()
                ||!"system:draft-expiry".equals(authentication.getName())
                ||authentication.getAuthorities().stream().noneMatch(grant->"SYSTEM_DRAFT_EXPIRY".equals(grant.getAuthority())))
            throw new ResponseStatusException(FORBIDDEN,"Trusted draft-expiry worker required");
        // Hold the tenant row lock for this transaction so suspension cannot race this cleanup.
        if(tenantLifecycle==null || !tenantLifecycle.lockActive(tenant))
            throw new ResponseStatusException(FORBIDDEN,"Active tenant required for draft expiry");
        var order=orders.lock(tenant,id).orElseThrow(this::missing);
        if("DRAFT".equals(order.status())&&!order.expires().isAfter(clock.instant())&&!unresolvedTerminal(order)){
            stock.release(tenant,id);buyers.discardUnpaid(tenant,id);order.finish("EXPIRED",clock.instant());orders.flush();posState(order);
        }
    }
}
