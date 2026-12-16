package com.saumya.pos;
import com.saumya.pos.returns.ReturnQueueService;
import com.saumya.pos.returns.internal.*;
import com.saumya.pos.retail.PosService;
import java.lang.reflect.Proxy;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class ReturnQueueServiceTest {
 int reads,assignedScopeChecks;boolean denyPermission;boolean denyRegisterAssignment;Set<String> missingPermissions=Set.of();Object[] arguments;ReturnQueueService service;
 @BeforeEach void setup(){
  var cases=(ReturnRepository)Proxy.newProxyInstance(ReturnRepository.class.getClassLoader(),new Class<?>[]{ReturnRepository.class},(p,m,args)->{reads++;arguments=args;return new PageImpl<>(List.of(new ReturnQueueRow("return","order","REQUESTED",Instant.EPOCH)),(Pageable)args[6],1);});
  var retail=new PosService(null,null,null){
   @Override public Scope scope(){return new Scope(7,9,"test-user");}
   @Override public void authorize(Scope scope,String actor,String... permissions){if(denyPermission||Arrays.stream(permissions).anyMatch(missingPermissions::contains))throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);assertThat(scope.cashier()).isEqualTo(actor);assertThat(permissions).containsExactly("POS_VIEW","POS_RETURN_VIEW");}
   @Override public void requireAssignedRegisterScope(Scope scope,String permission){
    assignedScopeChecks++;
    assertThat(scope.tenant()).isEqualTo(7);
    assertThat(scope.branch()).isEqualTo(9);
    assertThat(scope.cashier()).isEqualTo("test-user");
    assertThat(permission).isEqualTo("POS_RETURN_VIEW");
    if(denyRegisterAssignment)throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
   }
  };
  service=new ReturnQueueService(cases,retail,Clock.fixed(Instant.parse("2026-11-13T12:00:00Z"),ZoneOffset.UTC));
 }
 @Test void canonicalScopeAndDefaultUtcRangeAreUsed(){var r=service.queue("REQUESTED",null,null," ReTuRn ",0,12);assertThat(arguments).containsExactly(7L,9L,"REQUESTED",Instant.parse("2026-10-15T00:00:00Z"),Instant.parse("2026-11-14T00:00:00Z"),"return%",PageRequest.of(0,12));assertThat(r.branchId()).isEqualTo(9);assertThat(r.totalElements()).isEqualTo(1);assertThat(r.reference()).isEqualTo("ReTuRn");assertThat(assignedScopeChecks).isEqualTo(1);}
 @Test void invalidInputsStopBeforeRepositoryAccess(){
  for(String state:List.of("PAID","all",""))assertThatThrownBy(()->service.queue(state,null,null,"",0,12)).isInstanceOf(ResponseStatusException.class);
  for(String reference:List.of("%","_","x".repeat(37)))assertThatThrownBy(()->service.queue("ALL",null,null,reference,0,12)).isInstanceOf(ResponseStatusException.class);
  for(int page:List.of(-1,10001))assertThatThrownBy(()->service.queue("ALL",null,null,"",page,12)).isInstanceOf(ResponseStatusException.class);
  for(int size:List.of(0,49))assertThatThrownBy(()->service.queue("ALL",null,null,"",0,size)).isInstanceOf(ResponseStatusException.class);
  assertThatThrownBy(()->service.queue("ALL",LocalDate.of(2024,1,1),LocalDate.of(2026,1,1),"",0,12)).isInstanceOf(ResponseStatusException.class);
  assertThatThrownBy(()->service.queue("ALL",LocalDate.of(2026,1,2),LocalDate.of(2026,1,1),"",0,12)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();
 }
 @Test void eachRequiredReturnQueuePermissionIsIndependentlyMandatoryBeforeRepositoryRead(){
  for(String missing:List.of("POS_VIEW","POS_RETURN_VIEW")){
   missingPermissions=Set.of(missing);
   assertThatThrownBy(()->service.queue("ALL",null,null,"",0,12))
    .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
   assertThat(reads).isZero();
   assertThat(assignedScopeChecks).isZero();
  }
 }
 @Test void missingReturnViewPermissionDeniesBeforeQueueRead(){denyPermission=true;assertThatThrownBy(()->service.queue("ALL",null,null,"",0,12)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void missingAssignedRegisterDeniesBeforeReturnQueueRead(){denyRegisterAssignment=true;assertThatThrownBy(()->service.queue("ALL",null,null,"",0,12)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(assignedScopeChecks).isEqualTo(1);assertThat(reads).isZero();}
}
