package com.saumya.pos.checkout;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Local/test-only simulator. It never contacts a payment network or represents real funds. */
@Component
@ConditionalOnProperty(prefix="payments",name="mock-payment-enabled",havingValue="true")
public class MockVendorPaymentAdapter implements VendorPaymentAdapter {
    private final PaymentPolicy policy;
    public MockVendorPaymentAdapter(PaymentPolicy policy){this.policy=policy;}

    @Override public String paymentMode(){return "MOCK";}
    @Override public String providerKey(){return "MOCK";}
    @Override public boolean available(){return policy.enabled();}
    @Override public boolean allowsCheckoutUrl(String checkoutUrl){return false;}

    @Override public Result initiate(Request request){
        policy.requireMockEnabled();
        validate(request);
        return result(request,Outcome.PENDING,"MOCK-INIT-"+request.attemptId());
    }

    @Override public Result resolve(Request request){
        policy.requireMockEnabled();
        validate(request);
        Outcome outcome=policy.mockOutcome();
        return result(request,outcome,"MOCK-"+outcome.name()+"-"+request.attemptId());
    }

    private Result result(Request request,Outcome outcome,String reference){
        return new Result(outcome,providerKey(),request.orderId(),request.merchantAccount(),
            request.attemptId(),request.amount(),request.currency(),reference,null);
    }

    private void validate(Request request){
        if(request==null||request.orderId()==null||request.orderId().isBlank()
                ||request.attemptId()==null||request.attemptId().isBlank()
                ||request.method()==null||!java.util.Set.of("UPI","CARD").contains(request.method())
                ||request.amount()==null||request.amount().signum()<0
                ||!"INR".equals(request.currency())
                ||!providerKey().equals(request.providerKey())
                ||request.orderTenantId()<1
                ||!PaymentPolicy.mockMerchant(request.orderTenantId()).equals(request.merchantAccount())){
            throw new IllegalArgumentException("Mock payment context is invalid");
        }
    }
}
