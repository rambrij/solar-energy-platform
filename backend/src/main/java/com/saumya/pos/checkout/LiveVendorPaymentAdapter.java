package com.saumya.pos.checkout;

import java.net.URI;
import java.util.Locale;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Selects a configured live PSP connector when mock mode is disabled. No simulated fallback exists. */
@Component
@ConditionalOnProperty(prefix="payments",name="mock-payment-enabled",havingValue="false",matchIfMissing=true)
public class LiveVendorPaymentAdapter implements VendorPaymentAdapter {
    private final ObjectProvider<LiveVendorPaymentGateway> gateways;
    private final String providerKey;

    public LiveVendorPaymentAdapter(ObjectProvider<LiveVendorPaymentGateway> gateways,
            @Value("${payments.live-provider-key:}") String providerKey){
        this.gateways=gateways;
        this.providerKey=providerKey==null?"":providerKey.strip().toUpperCase(Locale.ROOT);
    }

    @Override public String paymentMode(){return "LIVE";}
    @Override public String providerKey(){return providerKey;}

    @Override public boolean available(){
        LiveVendorPaymentGateway gateway=gateways.getIfAvailable();
        return !providerKey.isBlank()&&gateway!=null&&providerKey.equals(gateway.providerKey());
    }

    @Override public boolean allowsCheckoutUrl(String value){
        if(value==null||value.isBlank())return false;
        LiveVendorPaymentGateway gateway=gateways.getIfAvailable();
        if(gateway==null||!providerKey.equals(gateway.providerKey()))return false;
        try{
            URI uri=URI.create(value);
            return "https".equalsIgnoreCase(uri.getScheme())&&uri.getHost()!=null
                &&uri.getUserInfo()==null&&uri.getFragment()==null
                &&gateway.allowedCheckoutHosts()!=null
                &&gateway.allowedCheckoutHosts().stream().anyMatch(host->host!=null&&host.equalsIgnoreCase(uri.getHost()));
        }catch(IllegalArgumentException invalid){return false;}
    }

    @Override public Result initiate(Request request){return gateway().initiate(request);}
    @Override public Result resolve(Request request){return gateway().resolve(request);}

    private LiveVendorPaymentGateway gateway(){
        LiveVendorPaymentGateway gateway=gateways.getIfAvailable();
        if(providerKey.isBlank()||gateway==null||!providerKey.equals(gateway.providerKey())){
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,
                "No matching live payment-provider connector is configured. Mock payments remain disabled.");
        }
        return gateway;
    }
}
