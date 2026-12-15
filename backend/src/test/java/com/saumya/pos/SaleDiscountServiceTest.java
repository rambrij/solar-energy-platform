package com.saumya.pos;
import com.saumya.pos.checkout.SaleDiscountService;
import com.saumya.pos.catalog.DiscountPolicyService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.shared.BillPricing;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class SaleDiscountServiceTest {
 int policyReads;
 final DiscountPolicyService policy=new DiscountPolicyService(null,null,null){public BigDecimal maximum(long tenant){policyReads++;return new BigDecimal("20");}};
 final AuthorizationContext authorization=mock(AuthorizationContext.class);
 final SaleDiscountService service=new SaleDiscountService(policy,new BillPricing(),authorization);
 final List<BillPricing.Input> lines=List.of(new BillPricing.Input(1,new BigDecimal("100"),1,new BigDecimal("10"),BigDecimal.ZERO));
 private void vendor(long tenant,Set<String> grants){
  when(authorization.current()).thenReturn(new AuthorizationContext.Context(
   "cashier@vendor.test",tenant,11L,tenant+":cashier",grants,false,false,true));
 }
 private SaleDiscountService.Request request(){
  return new SaleDiscountService.Request(Map.of(1L,BigDecimal.ONE),BigDecimal.ZERO,"Requested discount");
 }
 @Test void zeroDiscountNeedsNoOverridePermission(){
  assertThat(service.calculate(1,lines,null).getFirst().total()).isEqualByComparingTo("110");
  verifyNoInteractions(authorization);
 }
 @Test void permissionReasonAndCombinedLimitAreEnforced(){
  vendor(1,Set.of());
  var overLimit=new SaleDiscountService.Request(Map.of(1L,new BigDecimal("15")),new BigDecimal("10"),"Approved sale");
  assertThatThrownBy(()->service.calculate(1,lines,overLimit)).hasMessageContaining("permission");
  vendor(1,Set.of("POS_DISCOUNT_APPLY"));
  assertThatThrownBy(()->service.calculate(1,lines,overLimit)).hasMessageContaining("limit");
  assertThatThrownBy(()->service.calculate(1,lines,new SaleDiscountService.Request(Map.of(),BigDecimal.ONE,""))).hasMessageContaining("reason");
 }
 @Test void missingPermissionDeniesAppliedDiscountBeforeTenantPolicyRead(){
  vendor(1,Set.of());
  assertThatThrownBy(()->service.calculate(1,lines,request())).hasMessageContaining("permission");
  assertThat(policyReads).isZero();
 }
 @Test void customerActorWithForgedDiscountGrantIsRejectedBeforeTenantPolicyRead(){
  when(authorization.current()).thenReturn(new AuthorizationContext.Context(
   "customer@global.test",null,null,null,Set.of("POS_DISCOUNT_APPLY"),false,true,false));
  assertThatThrownBy(()->service.calculate(1,lines,request())).hasMessageContaining("vendor membership");
  assertThat(policyReads).isZero();
  verify(authorization).current();
 }
 @Test void vendorTenantMismatchIsRejectedBeforeTenantPolicyRead(){
  vendor(7,Set.of("POS_DISCOUNT_APPLY"));
  assertThatThrownBy(()->service.calculate(8,lines,request())).hasMessageContaining("Cross-tenant");
  assertThat(policyReads).isZero();
 }
 @Test void approvedDiscountAndUnknownProduct(){
  vendor(1,Set.of("POS_DISCOUNT_APPLY"));
  assertThat(service.calculate(1,lines,new SaleDiscountService.Request(Map.of(1L,new BigDecimal("10")),BigDecimal.ZERO,"Approved"))).hasSize(1);
  assertThatThrownBy(()->service.calculate(1,lines,new SaleDiscountService.Request(Map.of(2L,BigDecimal.ONE),BigDecimal.ZERO,"Approved"))).hasMessageContaining("outside");
 }
}
