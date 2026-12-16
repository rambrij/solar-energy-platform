package com.saumya.pos;
import com.saumya.pos.returns.ReturnAuditService;
import com.saumya.pos.returns.internal.*;
import com.saumya.pos.retail.PosService;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.data.domain.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class ReturnAuditServiceTest {
 int eventReads,caseReads,assignedScopeChecks;boolean missing;boolean denyPermission;boolean denyRegisterAssignment;Set<String> missingPermissions=Set.of();Object[] arguments;ReturnAuditService service;
 @BeforeEach void setup(){
  var cases=(ReturnRepository)Proxy.newProxyInstance(ReturnRepository.class.getClassLoader(),new Class<?>[]{ReturnRepository.class},(p,m,args)->{caseReads++;assertThat(args).containsExactly(7L,9L,"return-id");return missing?Optional.empty():Optional.of(new ReturnCase("return-id",7,9,"order","actor","session","key","hash","Private reason","ORIGINAL_RECEIPT","Private proof",Instant.EPOCH));});
  var events=(ReturnEventRepository)Proxy.newProxyInstance(ReturnEventRepository.class.getClassLoader(),new Class<?>[]{ReturnEventRepository.class},(p,m,args)->{eventReads++;arguments=args;return new PageImpl<>(List.of(new ReturnAuditRow("event","reviewer","APPROVED",Instant.EPOCH)),(Pageable)args[3],1);});
  var retail=new PosService(null,null,null){
  @Override public Scope scope(){return new Scope(7,9,"test-user");}
  @Override public void authorize(Scope scope,String actor,String... permissions){if(denyPermission||Arrays.stream(permissions).anyMatch(missingPermissions::contains))throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);assertThat(scope.cashier()).isEqualTo(actor);assertThat(permissions).containsExactly("POS_VIEW","POS_RETURN_VIEW","POS_RETURN_AUDIT_VIEW");}
  @Override public void requireAssignedRegisterScope(Scope scope,String permission){
   assignedScopeChecks++;
   assertThat(scope.tenant()).isEqualTo(7);
   assertThat(scope.branch()).isEqualTo(9);
   assertThat(scope.cashier()).isEqualTo("test-user");
   assertThat(permission).isEqualTo("POS_RETURN_AUDIT_VIEW");
   if(denyRegisterAssignment)throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN);
  }
 };service=new ReturnAuditService(cases,events,retail);
 }
 @Test void bindsBranchOwnershipAndReturnsExplicitMetadata(){var r=service.history("return-id",0,12);assertThat(arguments).containsExactly(7L,9L,"return-id",PageRequest.of(0,12));assertThat(r.state()).isEqualTo("REQUESTED");assertThat(r.items().getFirst().actor()).isEqualTo("reviewer");assertThat(r.totalElements()).isEqualTo(1);assertThat(assignedScopeChecks).isEqualTo(1);}
 @Test void missingOrForeignCaseCannotQueryEvents(){missing=true;assertThatThrownBy(()->service.history("return-id",0,12)).isInstanceOf(ResponseStatusException.class);assertThat(eventReads).isZero();assertThat(assignedScopeChecks).isEqualTo(1);}
 @Test void invalidBoundsAndReferenceStopBeforeReads(){assertThatThrownBy(()->service.history(" ",0,12)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->service.history("return-id",-1,12)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->service.history("return-id",0,49)).isInstanceOf(ResponseStatusException.class);assertThat(caseReads).isZero();assertThat(eventReads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void missingAuditPermissionDeniesBeforeCaseOrEventReads(){denyPermission=true;assertThatThrownBy(()->service.history("return-id",0,12)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(caseReads).isZero();assertThat(eventReads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void eachRequiredReturnAuditPermissionIsIndependentlyMandatoryBeforeCaseOrEventRead(){
  for(String missing:List.of("POS_VIEW","POS_RETURN_VIEW","POS_RETURN_AUDIT_VIEW")){
   missingPermissions=Set.of(missing);
   assertThatThrownBy(()->service.history("return-id",0,12))
    .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
   assertThat(caseReads).isZero();
   assertThat(eventReads).isZero();
   assertThat(assignedScopeChecks).isZero();
  }
 }
 @Test void missingAssignedRegisterDeniesBeforeReturnCaseOrAuditRead(){denyRegisterAssignment=true;assertThatThrownBy(()->service.history("return-id",0,12)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(assignedScopeChecks).isEqualTo(1);assertThat(caseReads).isZero();assertThat(eventReads).isZero();}
}
