package com.saumya.pos;
import com.saumya.pos.checkout.*;
import com.saumya.pos.checkout.internal.*;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.catalog.CatalogService;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.membership.TenantEntitlementPolicy;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.*;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
class PaymentCheckoutServiceTest {
 private PaymentPolicy policy(){var env=new MockEnvironment();env.setActiveProfiles("test");return new PaymentPolicy(true,env);}
 private DraftRepository orders(DraftOrder order){return (DraftRepository)Proxy.newProxyInstance(DraftRepository.class.getClassLoader(),new Class<?>[]{DraftRepository.class},(p,m,a)->{if(m.getName().startsWith("lock"))return Optional.of(order);throw new AssertionError(m.getName());});}
    
    @Test
    void directOnlinePaymentWithoutCustomerIdentityIsDeniedBeforeOrderOrProviderAccess() {
        var orders=mock(DraftRepository.class);
        var attempts=mock(PaymentAttemptRepository.class);
        var adapter=mock(VendorPaymentAdapter.class);
        var customers=mock(CustomerAccess.class);
        var retail=new PosService(null,null,null) {
            @Override public void authorizeCustomer(String actor) {
                throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
            }
        };
        var service=new PaymentCheckoutService(orders,null,attempts,policy(),customers,
            mock(CatalogService.class),mock(InventoryService.class),retail,Clock.systemUTC());
        ReflectionTestUtils.setField(service,"adapter",adapter);
        assertThatThrownBy(()->service.start("attacker","foreign-order","UPI"))
            .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        verifyNoInteractions(orders,attempts,adapter,customers);
    }

    @Test
    void rejectsCrossCashierBeforeReadingAttempts() {
        var retail = new PosService(null, null, null) {
            public Scope scope() {
                return new Scope(1, 1, "name");
            }
            
            public void lockOutlet(Scope scope) {
            }
            @Override public void authorize(Scope scope,String actor,String... permissions) {}
            @Override public void authorizeCustomer(String actor) {}
        };
        var order = new DraftOrder("sale", 1, null, 1L, "other-cashier", "session", "IN_STORE", "key", "hash", BigDecimal.TEN, 1, "owner", Instant.now().plusSeconds(600), false);
        var service = new PaymentCheckoutService(orders(order), null, null, policy(), null, null, null, retail, Clock.systemUTC());
        assertThatThrownBy(() -> service.tender("alice", "sale", "tender-test", new PaymentCheckoutService.TenderRequest("UPI", BigDecimal.TEN, null))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }
 @Test void retryReturnsExistingAttemptAndCannotChangeMethod(){
  var customer=new CustomerAccess(null, null){public long resolve(String name){return 7;}public void lock(long id){}};
  var order=new DraftOrder("sale",1,7L,null,null,null,"ONLINE","key","hash",BigDecimal.TEN,1,"owner",Instant.now().plusSeconds(600),false);
  var attempt=new PaymentAttempt(1,"sale","UPI",BigDecimal.TEN,Instant.now());
     var attempts = (PaymentAttemptRepository) Proxy.newProxyInstance(
             PaymentAttemptRepository.class.getClassLoader(), new Class<?>[] { PaymentAttemptRepository.class
             }, (p, m, a) -> {
                 if (m.getName().equals("findByTenantAndOrder")) return Optional.of(attempt);
                 throw new AssertionError("Retry must not write: " + m.getName());
             }
     );
     var retail = new PosService(null, null, null) {
         public void lockOutlet(Scope scope) {
         }
         @Override public void authorize(Scope scope,String actor,String... permissions) {}
         @Override public void authorizeCustomer(String actor) {}
     };
     var service = new PaymentCheckoutService(orders(order), null, attempts, policy(), customer, null, null, retail, Clock.systemUTC());
     ReflectionTestUtils.setField(service,"entitlements",mock(TenantEntitlementPolicy.class));
  assertThat(service.start("buyer","sale","UPI").attemptId()).isEqualTo(attempt.id());assertThatThrownBy(()->service.start("buyer","sale","CARD")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
 }
 @Test void customerPaymentStatusDoesNotExposeVendorMerchantOrPosReviewFields(){
  var customer=new CustomerAccess(null,null){public long resolve(String name){return 7;}public void lock(long id){}};
  var order=new DraftOrder("sale",1,7L,null,null,null,"ONLINE","key","hash",BigDecimal.TEN,1,"owner",
      Instant.now().plusSeconds(600),false);
  var attempt=PaymentAttempt.online(1,"sale","UPI",BigDecimal.TEN,BigDecimal.TEN,
      "LIVE","RAZORPAY","merchant-account-private",Instant.parse("2026-12-06T10:00:00Z"));
  attempt.confirm(Instant.parse("2026-12-06T10:01:00Z"),"provider-reference-1");
  var attempts=(PaymentAttemptRepository)Proxy.newProxyInstance(PaymentAttemptRepository.class.getClassLoader(),
      new Class<?>[]{PaymentAttemptRepository.class},(proxy,method,args)->{
       if(method.getName().equals("findByTenantAndOrder"))return Optional.of(attempt);
       throw new AssertionError("Unexpected payment repository call: "+method.getName());
      });
  var retail=new PosService(null,null,null){@Override public void authorizeCustomer(String actor){}};
  var service=new PaymentCheckoutService(orders(order),null,attempts,policy(),customer,null,null,retail,Clock.systemUTC());
  ReflectionTestUtils.setField(service,"entitlements",mock(TenantEntitlementPolicy.class));
  var result=service.status("buyer","sale");
  assertThat(result.state()).isEqualTo("CONFIRMED");
  assertThat(result.reference()).isEqualTo("provider-reference-1");
  assertThat(result.paymentMode()).isEqualTo("LIVE");
  assertThat(result.merchantAccount()).isNull();
  assertThat(result.cashier()).isNull();
  assertThat(result.reviewedBy()).isNull();
  assertThat(result.evidenceReference()).isNull();
  assertThat(result.collectedBy()).isNull();
 }

 @Test void customerPaymentStatusRejectsInStoreOrdersBeforeReadingTenderDetails(){
  var customer=new CustomerAccess(null,null){public long resolve(String name){return 7;}public void lock(long id){}};
  var order=new DraftOrder("store-sale",1,7L,10L,"cashier","session","IN_STORE","key","hash",BigDecimal.TEN,
      1,"owner",Instant.now(),false);
  var attempts=mock(PaymentAttemptRepository.class);
  var retail=new PosService(null,null,null){@Override public void authorizeCustomer(String actor){}};
  var service=new PaymentCheckoutService(orders(order),null,attempts,policy(),customer,null,null,retail,Clock.systemUTC());
  assertThatThrownBy(()->service.status("buyer","store-sale"))
      .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
      .hasFieldOrPropertyWithValue("status",org.springframework.http.HttpStatus.NOT_FOUND);
  verifyNoInteractions(attempts);
 }

 @Test void orderStatusTimeNeverRoundsIntoFuture(){
  var order=new DraftOrder("sale",1,null,1L,"cashier","session","IN_STORE","key","hash",BigDecimal.TEN,1,"owner",Instant.now(),false);var now=Instant.parse("2026-11-14T00:00:00.123456789Z");order.finish("PAID",now);assertThat(order.changed()).isEqualTo(Instant.parse("2026-11-14T00:00:00.123456Z"));assertThat(order.changed()).isBefore(now);
 }

 @Test
 void everyPublicPaymentEntryPointRejectsMissingActorBeforePersistenceOrProviderAccess() {
  var orders=mock(DraftRepository.class);
  var lines=mock(DraftLineRepository.class);
  var attempts=mock(PaymentAttemptRepository.class);
  var customers=mock(CustomerAccess.class);
  var catalogue=mock(CatalogService.class);
  var stock=mock(InventoryService.class);
  var adapter=mock(VendorPaymentAdapter.class);
  var retail=new PosService(null,null,null) {
   @Override public Scope scope(){return new Scope(7,9,"attacker");}
   @Override public void authorize(Scope scope,String actor,String... permissions){
    throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"No payment actor");
   }
   @Override public void authorizeCustomer(String actor){
    throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"No customer actor");
   }
  };
  var service=new PaymentCheckoutService(orders,lines,attempts,policy(),customers,catalogue,stock,retail,Clock.systemUTC());
  ReflectionTestUtils.setField(service,"adapter",adapter);
  ReflectionTestUtils.setField(service,"terminalRules",new TerminalTenderRules());
  var review=new PaymentCheckoutService.Review("attempt-1","CONFIRM","opaque-reference","evidence-ref","Verified test evidence");

  assertDenied(()->service.tenderStatus("attacker","order-1"));
  assertDenied(()->service.tender("attacker","order-1","idempotency-key",
      new PaymentCheckoutService.TenderRequest("UPI",BigDecimal.TEN,null)));
  assertDenied(()->service.finalizeTenders("attacker","order-1"));
  assertDenied(()->service.status("attacker","order-1"));
  assertDenied(()->service.start("attacker","order-1","UPI"));
  assertDenied(()->service.confirm("attacker","order-1","attempt-1"));
  assertDenied(()->service.unknown("attacker","order-1","attempt-1"));
  assertDenied(()->service.reconcileProvider("attacker","order-1","attempt-1"));
  assertDenied(()->service.reviewStatus("attacker","order-1",null));
  assertDenied(()->service.awaitingReview("attacker"));
  assertDenied(()->service.finalizeVerified("attacker","order-1","attempt-1"));
  assertDenied(()->service.verifyEvidence("attacker","order-1",review));

  verifyNoInteractions(orders,lines,attempts,customers,catalogue,stock,adapter);
 }

 private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
  assertThatThrownBy(call)
      .isInstanceOf(org.springframework.web.server.ResponseStatusException.class)
      .hasFieldOrPropertyWithValue("status",org.springframework.http.HttpStatus.FORBIDDEN);
 }


    @Test
    void posTenderMutationsRejectMissingOperationGrantBeforeOrderLookup() {
        class DenyingGrantPosService extends PosService {
            private final List<String> expected;

            DenyingGrantPosService(String... expected) {
                super(null, null, null);
                this.expected = List.of(expected);
            }

            @Override
            public Scope scope() {
                return new Scope(7, 9, "cashier");
            }

            @Override
            public void authorize(Scope scope, String actor, String... permissions) {
                assertThat(actor).isEqualTo("cashier");
                assertThat(permissions).containsExactlyElementsOf(expected);
                throw new org.springframework.web.server.ResponseStatusException(
                    org.springframework.http.HttpStatus.FORBIDDEN, "Missing operation grant");
            }
        }

        var tenderOrders = mock(DraftRepository.class);
        var tenderAttempts = mock(PaymentAttemptRepository.class);
        var tenderService = new PaymentCheckoutService(tenderOrders, null, tenderAttempts, policy(),
            null, null, null,
            new DenyingGrantPosService("POS_VIEW", "POS_SALE_CREATE", "POS_TENDER_EXTERNAL_RECORD"),
            Clock.systemUTC());
        assertDenied(() -> tenderService.tender("cashier", "tender-order", "tender-key-1234",
            new PaymentCheckoutService.TenderRequest("UPI", BigDecimal.TEN, null)));
        verifyNoInteractions(tenderOrders, tenderAttempts);

        var cashOrders = mock(DraftRepository.class);
        var cashAttempts = mock(PaymentAttemptRepository.class);
        var cashTenderService = new PaymentCheckoutService(cashOrders, null, cashAttempts, policy(),
            null, null, null,
            new DenyingGrantPosService("POS_VIEW", "POS_SALE_CREATE", "POS_TENDER_CASH_RECORD"),
            Clock.systemUTC());
        assertDenied(() -> cashTenderService.tender("cashier", "cash-order", "cash-key-1234",
            new PaymentCheckoutService.TenderRequest("CASH", BigDecimal.TEN, BigDecimal.TEN)));
        verifyNoInteractions(cashOrders, cashAttempts);

        var finalizeOrders = mock(DraftRepository.class);
        var finalizeAttempts = mock(PaymentAttemptRepository.class);
        var finalizeService = new PaymentCheckoutService(finalizeOrders, null, finalizeAttempts, policy(),
            null, null, null, new DenyingGrantPosService("POS_VIEW", "POS_SALE_CREATE"),
            Clock.systemUTC());
        assertDenied(() -> finalizeService.finalizeTenders("cashier", "finalize-order"));
        verifyNoInteractions(finalizeOrders, finalizeAttempts);

        var reconcileOrders = mock(DraftRepository.class);
        var reconcileAttempts = mock(PaymentAttemptRepository.class);
        var reconcileService = new PaymentCheckoutService(reconcileOrders, null, reconcileAttempts, policy(),
            null, null, null,
            new DenyingGrantPosService("POS_VIEW", "POS_TENDER_EXTERNAL_RECORD"),
            Clock.systemUTC());
        assertDenied(() -> reconcileService.reconcileProvider("cashier", "reconcile-order", "attempt-1"));
        verifyNoInteractions(reconcileOrders, reconcileAttempts);

        var unknownOrders = mock(DraftRepository.class);
        var unknownAttempts = mock(PaymentAttemptRepository.class);
        var unknownService = new PaymentCheckoutService(unknownOrders, null, unknownAttempts, policy(),
            null, null, null,
            new DenyingGrantPosService("POS_VIEW", "POS_TENDER_EXTERNAL_RECORD"),
            Clock.systemUTC());
        assertDenied(() -> unknownService.unknown("cashier", "unknown-order", "attempt-1"));
        verifyNoInteractions(unknownOrders, unknownAttempts);
    }



    @Test
    void tenderRequiresEveryPermissionIndependentlyBeforeOrderLookup() {
        class PermissionAwarePosService extends PosService {
            private final Set<String> effectiveGrants;

            PermissionAwarePosService(Set<String> effectiveGrants) {
                super(null,null,null);
                this.effectiveGrants=Set.copyOf(effectiveGrants);
            }

            @Override public Scope scope() {
                return new Scope(7,9,"cashier");
            }

            @Override public void authorize(Scope scope,String actor,String... requiredPermissions) {
                assertThat(actor).isEqualTo("cashier");
                for (String requiredPermission : requiredPermissions) {
                    if (!effectiveGrants.contains(requiredPermission)) {
                        throw new org.springframework.web.server.ResponseStatusException(
                            org.springframework.http.HttpStatus.FORBIDDEN,
                            "Missing required permission: " + requiredPermission);
                    }
                }
            }
        }

        Map<String,PaymentCheckoutService.TenderRequest> tenderRequests=Map.of(
            "POS_TENDER_EXTERNAL_RECORD",
            new PaymentCheckoutService.TenderRequest("UPI",BigDecimal.TEN,null),
            "POS_TENDER_CASH_RECORD",
            new PaymentCheckoutService.TenderRequest("CASH",BigDecimal.TEN,BigDecimal.TEN));
        for (var entry : tenderRequests.entrySet()) {
            List<String> requiredPermissions=List.of(
                "POS_VIEW","POS_SALE_CREATE",entry.getKey());
            for (String missingPermission : requiredPermissions) {
                var effectiveGrants=new java.util.HashSet<>(requiredPermissions);
                effectiveGrants.remove(missingPermission);
                var orders=mock(DraftRepository.class);
                var attempts=mock(PaymentAttemptRepository.class);
                var service=new PaymentCheckoutService(
                    orders,null,attempts,policy(),null,null,null,
                    new PermissionAwarePosService(effectiveGrants),Clock.systemUTC());

                assertDenied(() -> service.tender(
                    "cashier","independent-grant-order","grant-key-1234",entry.getValue()));

                verifyNoInteractions(orders,attempts);
            }
        }
    }

 @Test
 void paymentReviewQueueLoadsEachOrderWithTheAttemptTenantAndNeverUsesGlobalIdLookup() {
  var paymentAttempts=mock(PaymentAttemptRepository.class);
  var policyService=mock(com.saumya.pos.retail.BranchPolicyService.class);
  var order=new DraftOrder("review-order",7,null,12L,"cashier","session-1","IN_STORE",
      "review-key","review-hash",BigDecimal.TEN,1,"cashier",Instant.now().plusSeconds(600),false);
  var attempt=new PaymentAttempt(7,"review-order","CARD",BigDecimal.TEN,Instant.now());
  when(paymentAttempts.awaitingReview(eq(7L),eq(12L),eq("manager"),
      org.mockito.ArgumentMatchers.any(org.springframework.data.domain.Pageable.class)))
      .thenReturn(List.of(attempt));
  when(policyService.find(7L,12L)).thenReturn(Optional.of(
      new com.saumya.pos.retail.BranchPolicyService.Policy(12,"Outlet",0,true,"upi-ref","card-ref",
          false,14,false,false,false,false,"INR")));
  boolean[] tenantLookup={false};
  var orders=(DraftRepository)Proxy.newProxyInstance(DraftRepository.class.getClassLoader(),
      new Class<?>[]{DraftRepository.class},(proxy,method,args)->{
       if(method.getName().equals("findByTenantIdAndId")){
        tenantLookup[0]=true;
        assertThat(args).containsExactly(7L,"review-order");
        return Optional.of(order);
       }
       if(method.getName().equals("findById"))
        throw new AssertionError("Payment review must not use a globally keyed order lookup");
       throw new AssertionError("Unexpected DraftRepository call: "+method.getName());
      });
  var retail=new PosService(null,null,null){
   @Override public Scope scope(){return new Scope(7,12,"manager");}
   @Override public void authorize(Scope scope,String actor,String... permissions){}
   @Override public void requireAssignedRegisterScope(Scope scope,String permission){}
  };
  var service=new PaymentCheckoutService(orders,null,paymentAttempts,policy(),null,null,null,retail,Clock.systemUTC());
  ReflectionTestUtils.setField(service,"terminalPolicies",policyService);

  var result=service.awaitingReview("manager");

  verify(paymentAttempts).awaitingReview(eq(7L),eq(12L),eq("manager"),
      org.mockito.ArgumentMatchers.any(org.springframework.data.domain.Pageable.class));
  assertThat(tenantLookup[0]).isTrue();
  assertThat(result).hasSize(1);
  assertThat(result.getFirst().orderId()).isEqualTo("review-order");
 }

}
