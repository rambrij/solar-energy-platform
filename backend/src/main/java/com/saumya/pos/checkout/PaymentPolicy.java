package com.saumya.pos.checkout;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.Locale;
import java.util.Set;
import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.CONFLICT;

@Component
public class PaymentPolicy {
 private static final Set<String> ALLOWED_PROFILES=Set.of("local","test");
 private final boolean enabled;
 private final VendorPaymentAdapter.Outcome mockOutcome;

 @Autowired
 public PaymentPolicy(@Value("${payments.mock-payment-enabled:false}") boolean enabled,
        Environment environment,@Value("${payments.mock-outcome:SUCCESS}") String outcome,
        @Value("${payments.mock.allow-non-test-profiles:false}") boolean allowNonTestProfiles){
  this(enabled,outcome,environment,allowNonTestProfiles);
 }
 public PaymentPolicy(boolean enabled,Environment environment){this(enabled,"SUCCESS",environment,false);}
 public PaymentPolicy(boolean enabled,String outcome,Environment environment){this(enabled,outcome,environment,false);}
 public PaymentPolicy(boolean enabled,String outcome,Environment environment,boolean allowNonTestProfiles){
  Set<String> profiles=Set.of(environment.getActiveProfiles());
  boolean localOrTestOnly=!profiles.isEmpty()&&ALLOWED_PROFILES.containsAll(profiles);
  if(enabled&&(profiles.isEmpty()||(!localOrTestOnly&&!allowNonTestProfiles))){
   throw new IllegalStateException("MOCK_PAYMENT_ENABLED outside local/test requires MOCK_PAYMENT_ALLOW_NON_TEST_PROFILES=true; simulated transactions never collect real funds");
  }
  try{
   mockOutcome=VendorPaymentAdapter.Outcome.valueOf(
       outcome==null?"SUCCESS":outcome.strip().toUpperCase(Locale.ROOT));
  }catch(IllegalArgumentException error){
   throw new IllegalStateException("MOCK_PAYMENT_OUTCOME must be SUCCESS, FAILURE or PENDING",error);
  }
  this.enabled=enabled;
 }
 public boolean enabled(){return enabled;}
 static String mockMerchant(long tenantId){return "mock-vendor-"+tenantId;}
 public VendorPaymentAdapter.Outcome mockOutcome(){return mockOutcome;}
 public void requireMockEnabled(){
  if(!enabled)throw new ResponseStatusException(CONFLICT,"Mock payment simulation is disabled");
 }
 public void requireEnabled(){requireMockEnabled();}
 public void method(String method){
  if(method==null||!Set.of("UPI","CARD").contains(method))
   throw new ResponseStatusException(BAD_REQUEST,"Choose UPI or CARD");
 }
}
