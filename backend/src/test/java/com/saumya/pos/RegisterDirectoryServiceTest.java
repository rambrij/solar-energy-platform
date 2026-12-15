package com.saumya.pos;
import com.saumya.pos.retail.*;
import com.saumya.pos.retail.internal.RegisterDirectoryRepository;
import java.lang.reflect.Proxy;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class RegisterDirectoryServiceTest {
 int reads,assignedScopeChecks;boolean denyRegisterAssignment;Object[] arguments;RegisterDirectoryService service;
    
    @BeforeEach
    void setup() {
        var repository = (RegisterDirectoryRepository) Proxy.newProxyInstance(
                RegisterDirectoryRepository.class.getClassLoader(), new Class<?>[] { RegisterDirectoryRepository.class
                }, (p, m, args) -> {
                    reads++;
                    arguments = args;
                    return new PageImpl<>(List.of(new RegisterDirectoryService.Register(3, true)), (Pageable) args[3], 1);
                }
        );
        var retail = new PosService(null, null, null) {
            @Override
            public Scope scope() {
                return new Scope(7, 9, "user");
            }
            @Override public void authorize(Scope scope,String actor,String... permissions){
                assertThat(scope.cashier()).isEqualTo(actor);
                assertThat(permissions).containsExactly("POS_VIEW");
            }
            @Override public void requireAssignedRegisterScope(Scope scope,String permission){
                assignedScopeChecks++;
                assertThat(scope.tenant()).isEqualTo(7);
                assertThat(scope.branch()).isEqualTo(9);
                assertThat(scope.cashier()).isEqualTo("user");
                assertThat(permission).isEqualTo("POS_VIEW");
                if(denyRegisterAssignment)
                    throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                        "An active register assignment is required");
            }
        };
        service = new RegisterDirectoryService(repository, retail);
    }
 @Test void usesCanonicalTenantBranchAndBoundedPage(){var r=service.directory("user",0,12);assertThat(arguments).containsExactly(7L,9L,"user",PageRequest.of(0,12));assertThat(r.branchId()).isEqualTo(9);assertThat(r.items()).containsExactly(new RegisterDirectoryService.Register(3,true));assertThat(assignedScopeChecks).isEqualTo(1);}
 @Test void invalidBoundsStopBeforeRepositoryAccess(){for(int page:List.of(-1,10001))assertThatThrownBy(()->service.directory("cashier",page,12)).isInstanceOf(ResponseStatusException.class);for(int size:List.of(0,49))assertThatThrownBy(()->service.directory("cashier",0,size)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void missingActiveRegisterAssignmentDeniesBeforeDirectoryRepositoryRead(){denyRegisterAssignment=true;assertThatThrownBy(()->service.directory("user",0,12)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(assignedScopeChecks).isEqualTo(1);assertThat(reads).isZero();}
}
