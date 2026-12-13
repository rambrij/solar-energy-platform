package com.saumya.pos;
import com.saumya.pos.checkout.*;
import java.math.BigDecimal;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import static org.assertj.core.api.Assertions.*;
class LiveVendorPaymentAdapterTest {
 private static final class FakeGateway implements LiveVendorPaymentGateway {
  public String providerKey(){return "RAZORPAY";}
  public Set<String> allowedCheckoutHosts(){return Set.of("checkout.razorpay.example");}
  public VendorPaymentAdapter.Result initiate(VendorPaymentAdapter.Request r){return result(r,VendorPaymentAdapter.Outcome.PENDING,"provider-pending-1","https://checkout.razorpay.example/session/1");}
  public VendorPaymentAdapter.Result resolve(VendorPaymentAdapter.Request r){return result(r,VendorPaymentAdapter.Outcome.SUCCESS,"provider-paid-1",null);}
  private VendorPaymentAdapter.Result result(VendorPaymentAdapter.Request r,VendorPaymentAdapter.Outcome o,String ref,String url){
   return new VendorPaymentAdapter.Result(o,providerKey(),r.orderId(),r.merchantAccount(),r.attemptId(),r.amount(),r.currency(),ref,url);
  }
 }
 private LiveVendorPaymentAdapter adapter(String key,FakeGateway gateway){
  var beans=new StaticListableBeanFactory();if(gateway!=null)beans.addBean("gateway",gateway);
  return new LiveVendorPaymentAdapter(beans.getBeanProvider(LiveVendorPaymentGateway.class),key);
 }
 @Test void liveAdapterRequiresMatchingProviderConnector(){
  assertThat(adapter("",new FakeGateway()).available()).isFalse();
  assertThat(adapter("CASHFREE",new FakeGateway()).available()).isFalse();
  assertThat(adapter("RAZORPAY",null).available()).isFalse();
  assertThat(adapter("RAZORPAY",new FakeGateway()).available()).isTrue();
 }
 @Test void liveAdapterOnlyAllowsConfiguredHttpsCheckoutHosts(){
  var adapter=adapter("RAZORPAY",new FakeGateway());
  assertThat(adapter.allowsCheckoutUrl("https://checkout.razorpay.example/session/1")).isTrue();
  assertThat(adapter.allowsCheckoutUrl("http://checkout.razorpay.example/session/1")).isFalse();
  assertThat(adapter.allowsCheckoutUrl("https://attacker.example/session/1")).isFalse();
  assertThat(adapter.allowsCheckoutUrl("https://user@checkout.razorpay.example/session/1")).isFalse();
  assertThat(adapter.allowsCheckoutUrl("javascript:alert(1)")).isFalse();
 }
 @Test void liveAdapterDelegatesInitiationAndResolutionWithProviderFacts(){
  var adapter=adapter("RAZORPAY",new FakeGateway());
  var request=new VendorPaymentAdapter.Request(1,"order-1","attempt-1","UPI",new BigDecimal("125.00"),"INR","RAZORPAY","merchant-tenant-1");
  var pending=adapter.initiate(request);
  assertThat(pending.outcome()).isEqualTo(VendorPaymentAdapter.Outcome.PENDING);
  assertThat(pending.orderId()).isEqualTo("order-1");
  assertThat(pending.amount()).isEqualByComparingTo("125.00");
  assertThat(adapter.allowsCheckoutUrl(pending.checkoutUrl())).isTrue();
  var success=adapter.resolve(request);
  assertThat(success.outcome()).isEqualTo(VendorPaymentAdapter.Outcome.SUCCESS);
  assertThat(success.attemptId()).isEqualTo("attempt-1");
  assertThat(success.providerKey()).isEqualTo("RAZORPAY");
 }
}
