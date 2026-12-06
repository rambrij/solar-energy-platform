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
        Environment environment,@Value("${payments.mock-outcome:SUCCESS}") String outcome){
  this(enabled,outcome,environment);
 }
 public PaymentPolicy(boolean enabled,Environment environment){this(enabled,"SUCCESS",environment);}
 public PaymentPolicy(boolean enabled,String outcome,Environment environment){
  Set<String> profiles=Set.of(environment.getActiveProfiles());
  if(enabled&&(profiles.isEmpty()||!ALLOWED_PROFILES.containsAll(profiles))){
   throw new IllegalStateException("MOCK_PAYMENT_ENABLED=true is permitted only with local or test profiles; staging and production must never start with mock payments enabled");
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
