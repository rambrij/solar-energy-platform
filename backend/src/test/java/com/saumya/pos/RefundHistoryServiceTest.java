package com.saumya.pos;
import com.saumya.pos.returns.RefundHistoryService;
import com.saumya.pos.returns.internal.*;
import com.saumya.pos.retail.PosService;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class RefundHistoryServiceTest {
 int reads;int assignedScopeChecks;Pageable pageable;boolean denied;boolean denyPermission;boolean denyRegisterAssignment;Set<String> missingPermissions=Set.of();RefundHistoryService service;
    
    @BeforeEach
    void setup() {
        var repo = (CashRefundRepository) Proxy.newProxyInstance(
                CashRefundRepository.class.getClassLoader(), new Class<?>[] { CashRefundRepository.class
                }, (p, m, args) -> {
                    reads++;
                    pageable = (Pageable) args[1];
                    var row = new CashRefund("refund", 7, 9, "return", "order", 4, "payer", "requester", "session", "key", "hash", "quote", new BigDecimal("110"), "Private reason", Instant.parse("2026-11-13T00:00:00Z"));
                    return new PageImpl<>(List.of(row), pageable, 1);
                }
        );
        var retail = new PosService(null, null, null) {
            @Override
            public Scope scope() {
                if (denied) throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
                return new Scope(7, 9, "user");
            }
            @Override public void authorize(Scope scope,String actor,String... permissions){
                if(denyPermission||Arrays.stream(permissions).anyMatch(missingPermissions::contains))throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
                assertThat(scope.cashier()).isEqualTo(actor);
                assertThat(permissions).containsExactly("POS_VIEW","POS_REFUND_VIEW");
            }
            @Override public void requireAssignedRegisterScope(Scope scope,String permission){
                assignedScopeChecks++;
                assertThat(scope.tenant()).isEqualTo(7);
                assertThat(scope.branch()).isEqualTo(9);
                assertThat(scope.cashier()).isEqualTo("user");
                assertThat(permission).isEqualTo("POS_REFUND_VIEW");
                if(denyRegisterAssignment)throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
            }
        };
        service = new RefundHistoryService(repo, retail, Clock.fixed(Instant.parse("2026-11-13T00:30:00Z"), ZoneOffset.ofHours(-8)));
    }
 @Test void usesUtcDefaultsBoundedPagesAndStableOrder(){var r=service.history(null,null,null,null,0,24);assertThat(r.from()).isEqualTo(LocalDate.of(2026,11,7));assertThat(r.to()).isEqualTo(LocalDate.of(2026,11,13));assertThat(r.branchId()).isEqualTo(9);assertThat(pageable.getSort()).isEqualTo(Sort.by(Sort.Order.desc("paid"),Sort.Order.desc("id")));assertThat(r.items().getFirst().originalReceipt()).isEqualTo("9/4");assertThat(r.items().getFirst().amount()).isEqualByComparingTo("110");assertThat(assignedScopeChecks).isEqualTo(1);}
 @Test void invalidFiltersNeverReadData(){for(String ref:List.of("%","_","x".repeat(37)))assertThatThrownBy(()->service.history(null,null,ref,null,0,24)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->service.history(null,null,"",null,0,49)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->service.history(null,null,"",null,10001,24)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->service.history(LocalDate.of(2020,1,1),LocalDate.of(2026,11,13),"",null,0,24)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void inactiveMembershipStopsLookup(){denied=true;assertThatThrownBy(()->service.history(null,null,"",null,0,24)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void missingRefundPermissionDeniesBeforeRepositoryRead(){denyPermission=true;assertThatThrownBy(()->service.history(null,null,"",null,0,24)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void eachRequiredRefundHistoryPermissionIsIndependentlyMandatoryBeforeRepositoryRead(){
  for(String missing:List.of("POS_VIEW","POS_REFUND_VIEW")){
   missingPermissions=Set.of(missing);
   assertThatThrownBy(()->service.history(null,null,"",null,0,24))
    .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
   assertThat(reads).isZero();
   assertThat(assignedScopeChecks).isZero();
  }
 }
 @Test void missingAssignedRegisterDeniesBeforeRefundHistoryRead(){denyRegisterAssignment=true;assertThatThrownBy(()->service.history(null,null,null,null,0,24)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(assignedScopeChecks).isEqualTo(1);assertThat(reads).isZero();}
}
