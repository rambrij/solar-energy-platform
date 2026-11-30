package com.saumya.pos;
import com.saumya.pos.checkout.*;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
class MockVendorPaymentAdapterTest {
 private PaymentPolicy policy(String outcome){var env=new MockEnvironment();env.setActiveProfiles("test");return new PaymentPolicy(true,outcome,env);}
 private VendorPaymentAdapter.Request request(){return new VendorPaymentAdapter.Request(7,"order-1","attempt-1","UPI",new BigDecimal("125.00"),"INR","MOCK","mock-vendor-7");}
 @Test void initiationIsPendingAndClearlyMock(){var adapter=new MockVendorPaymentAdapter(policy("SUCCESS"));var result=adapter.initiate(request());assertThat(adapter.paymentMode()).isEqualTo("MOCK");assertThat(result.outcome()).isEqualTo(VendorPaymentAdapter.Outcome.PENDING);assertThat(result.reference()).startsWith("MOCK-");}
 @Test void configuredMockOutcomesResolveAsSuccessFailureAndPending(){
  for(var expected:VendorPaymentAdapter.Outcome.values()){var result=new MockVendorPaymentAdapter(policy(expected.name())).resolve(request());assertThat(result.outcome()).isEqualTo(expected);assertThat(result.attemptId()).isEqualTo("attempt-1");assertThat(result.merchantAccount()).isEqualTo("mock-vendor-7");assertThat(result.amount()).isEqualByComparingTo("125.00");}
 }
 @Test void mockAdapterRejectsForeignMerchantContext(){var adapter=new MockVendorPaymentAdapter(policy("SUCCESS"));var invalid=new VendorPaymentAdapter.Request(7,"order-1","attempt-1","UPI",BigDecimal.TEN,"INR","MOCK","merchant-other");assertThatThrownBy(()->adapter.resolve(invalid)).isInstanceOf(IllegalArgumentException.class);}
}
