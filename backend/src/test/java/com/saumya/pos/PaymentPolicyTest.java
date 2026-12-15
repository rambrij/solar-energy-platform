package com.saumya.pos;
import com.saumya.pos.checkout.PaymentPolicy;
import com.saumya.pos.checkout.VendorPaymentAdapter;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import static org.assertj.core.api.Assertions.*;
class PaymentPolicyTest {
 @Test void mockPaymentsRequireOnlyLocalOrTestProfiles(){
  for(String[] profiles:new String[][]{{},{"production"},{"prod"},{"staging"},{"local","staging"},{"prod","local"},{"test","production"}}){
   var env=new MockEnvironment();env.setActiveProfiles(profiles);
   assertThatThrownBy(()->new PaymentPolicy(true,"SUCCESS",env)).isInstanceOf(IllegalStateException.class).hasMessageContaining("MOCK_PAYMENT_ENABLED");
  }
  var local=new MockEnvironment();local.setActiveProfiles("local");assertThat(new PaymentPolicy(true,local).enabled()).isTrue();
  var test=new MockEnvironment();test.setActiveProfiles("test");assertThat(new PaymentPolicy(true,"FAILURE",test).mockOutcome()).isEqualTo(VendorPaymentAdapter.Outcome.FAILURE);
 }
    
    @Test
    void nonLocalProfilesRemainFailClosedEvenWhenLegacyOverrideIsProvided() {
        for (String[] profiles : new String[][] { { "staging" }, { "prod" }, { "production" }, { "test", "staging" },
                                                  { "local", "staging" }
        }) {
            var env = new MockEnvironment();
            env.setActiveProfiles(profiles);
            assertThatThrownBy(() -> new PaymentPolicy(true, "SUCCESS", env, false)).isInstanceOf(IllegalStateException.class);
            assertThatThrownBy(() -> new PaymentPolicy(true, "SUCCESS", env, true)).isInstanceOf(IllegalStateException.class);
        }
        var local = new MockEnvironment();
        local.setActiveProfiles("local");
        assertThatCode(() -> new PaymentPolicy(true, "SUCCESS", local, true)).doesNotThrowAnyException();
        var test = new MockEnvironment();
        test.setActiveProfiles("test");
        assertThatCode(() -> new PaymentPolicy(true, "SUCCESS", test, true)).doesNotThrowAnyException();
        var noProfile = new MockEnvironment();
        assertThatThrownBy(() -> new PaymentPolicy(true, "SUCCESS", noProfile, true)).isInstanceOf(IllegalStateException.class);
    }
 @Test void outcomeConfigurationAcceptsOnlySuccessFailureOrPending(){
  var env=new MockEnvironment();env.setActiveProfiles("local");
  assertThat(new PaymentPolicy(true,"SUCCESS",env).mockOutcome()).isEqualTo(VendorPaymentAdapter.Outcome.SUCCESS);
  assertThat(new PaymentPolicy(true,"PENDING",env).mockOutcome()).isEqualTo(VendorPaymentAdapter.Outcome.PENDING);
  assertThatThrownBy(()->new PaymentPolicy(true,"DECLINED",env)).isInstanceOf(IllegalStateException.class).hasMessageContaining("SUCCESS, FAILURE or PENDING");
 }
 @Test void disabledMockModeIsAllowedOutsideLocalDevelopment(){
  for(String profile:new String[]{"staging","prod","production"}){var env=new MockEnvironment();env.setActiveProfiles(profile);var policy=new PaymentPolicy(false,env);assertThat(policy.enabled()).isFalse();assertThatThrownBy(policy::requireMockEnabled).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);}
 }
 @Test void paymentMethodsRemainUpiAndCardOnly(){var env=new MockEnvironment();env.setActiveProfiles("local");var policy=new PaymentPolicy(true,env);policy.method("UPI");policy.method("CARD");assertThatThrownBy(()->policy.method("CASH")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);}
}
