package com.saumya.pos;
import com.saumya.pos.checkout.*;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.identity.CustomerAccess;
import com.saumya.pos.retail.PosService;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.Optional;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class DraftRecoveryServiceTest {
 int reads;int customerResolutions;boolean denyPos;boolean denyCustomer;Object[] arguments;DraftRecoveryService service;
    
    @BeforeEach
    void setup() {
        var repo = (DraftRepository) Proxy.newProxyInstance(
                DraftRepository.class.getClassLoader(), new Class<?>[] { DraftRepository.class }, (p, m, args) -> {
                    reads++;
                    arguments = args;
                    return Optional.empty();
                }
        );
        var retail = new PosService(null, null, null) {
            @Override
            public Scope scope() {
                return new Scope(7, 9, "cashier");
            }
            @Override public void authorize(Scope scope,String actor,String... permissions){
                if(denyPos)throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"POS recovery permission required");
            }
            @Override public void authorizeCustomer(String actor){
                if(denyCustomer)throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Customer actor required");
            }
        };
        var customers = new CustomerAccess(null, null) {
            @Override
            public long resolve(String username) {
                customerResolutions++;
                assertThat(username).isEqualTo("buyer");
                return 101;
            }
        };
        service = new DraftRecoveryService(repo, null, customers, retail, null, new DraftRecoveryPolicy(), Clock.systemUTC());
    }
 @Test void posReferenceUsesCanonicalTenantBranchCashier(){assertThatThrownBy(()->service.pos("cashier","known-id")).isInstanceOf(ResponseStatusException.class);assertThat(arguments).containsExactly(7L,9L,"cashier","known-id");}
 @Test void customerReferenceUsesVerifiedPrincipalOnly(){assertThatThrownBy(()->service.customer("buyer","known-id")).isInstanceOf(ResponseStatusException.class);assertThat(arguments).containsExactly(101L,"known-id");}
 @Test void malformedReferencesStopBeforePersistence(){for(String id:new String[]{null," ","x".repeat(37)})assertThatThrownBy(()->service.pos("cashier",id)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();}
 @Test void posAuthorizationDenialStopsBeforeDraftRepositoryRead(){denyPos=true;assertThatThrownBy(()->service.pos("cashier","known-id")).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(reads).isZero();}
 @Test void customerAuthorizationDenialStopsBeforeIdentityResolutionOrDraftRead(){denyCustomer=true;assertThatThrownBy(()->service.customer("buyer","known-id")).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(customerResolutions).isZero();assertThat(reads).isZero();}
}
