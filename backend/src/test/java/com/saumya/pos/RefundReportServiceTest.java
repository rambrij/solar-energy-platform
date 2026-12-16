package com.saumya.pos;
import com.saumya.pos.returns.RefundReportService;
import com.saumya.pos.returns.internal.*;
import com.saumya.pos.retail.PosService;
import java.lang.reflect.Proxy;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;
class RefundReportServiceTest {
 final LocalDate today=LocalDate.of(2026,11,13);int reads;int assignedScopeChecks;Object[] arguments;boolean denied;boolean denyPermission;boolean denyRegisterAssignment;Set<String> missingPermissions=Set.of();
 List<RefundHeaderAggregate> headers=List.of();List<RefundLineAggregate> lines=List.of();RefundReportService service;
    
    @BeforeEach
    void setup() {
        var repo = (RefundReportRepository) Proxy.newProxyInstance(
                RefundReportRepository.class.getClassLoader(), new Class<?>[] { RefundReportRepository.class
                }, (p, m, args) -> {
                    reads++;
                    arguments = args;
                    return m.getName().equals("headers") ? headers : lines;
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
                assertThat(permissions).containsExactly("POS_VIEW","POS_REPORT_VIEW","POS_REFUND_VIEW");
            }
            @Override public void requireAssignedRegisterScope(Scope scope,String permission){
                assignedScopeChecks++;
                assertThat(scope.tenant()).isEqualTo(7);
                assertThat(scope.branch()).isEqualTo(9);
                assertThat(scope.cashier()).isEqualTo("user");
                assertThat(permission).isEqualTo("POS_REFUND_VIEW");
                if(denyRegisterAssignment)
                    throw new ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,
                        "Assigned register required");
            }
        };
        service = new RefundReportService(repo, retail, Clock.fixed(Instant.parse("2026-11-13T00:30:00Z"), ZoneOffset.ofHours(-8)));
    }
 @Test void defaultsToSevenUtcDaysAndCanonicalScope(){var report=service.report(null,null);assertThat(report.days()).hasSize(7);assertThat(report.to()).isEqualTo(today);assertThat(report.branchId()).isEqualTo(9);assertThat(arguments).containsExactly(7L,9L,Instant.parse("2026-11-07T00:00:00Z"),Instant.parse("2026-11-14T00:00:00Z"));assertThat(reads).isEqualTo(2);assertThat(assignedScopeChecks).isEqualTo(1);assertThat(report.totals().cash()).isEqualByComparingTo("0");}
 @Test void headersAreNotMultipliedByUnitsAndCashiersAreSorted(){
  headers=List.of(new RefundHeaderAggregate(today,"zoe",1,new BigDecimal("110")),new RefundHeaderAggregate(today,"amy",2,new BigDecimal("22")));
  lines=List.of(new RefundLineAggregate(today,"zoe",new BigDecimal("100"),new BigDecimal("10"),5),new RefundLineAggregate(today,"amy",new BigDecimal("20"),new BigDecimal("2"),2));
  var report=service.report(today.minusDays(1),today);assertThat(report.totals().refunds()).isEqualTo(3);assertThat(report.totals().units()).isEqualTo(7);assertThat(report.totals().cash()).isEqualByComparingTo("132");assertThat(report.totals().beforeTax()).isEqualByComparingTo("120");assertThat(report.totals().tax()).isEqualByComparingTo("12");assertThat(report.cashiers()).extracting(RefundReportService.Cashier::cashier).containsExactly("amy","zoe");assertThat(report.days().getFirst().totals().refunds()).isZero();assertThat(report.days().getLast().totals()).isEqualTo(report.totals());
 }
 @Test void invalidRangesNeverReadPersistence(){for(LocalDate to:List.of(LocalDate.MIN,LocalDate.MAX,today.minusDays(1)))assertThatThrownBy(()->service.report(today,to)).isInstanceOf(ResponseStatusException.class);assertThatThrownBy(()->service.report(today.minusDays(366),today)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void membershipFailureStopsQueries(){denied=true;assertThatThrownBy(()->service.report(today,today)).isInstanceOf(ResponseStatusException.class);assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}
 @Test void maximumInclusiveRangePreservesAllZeroDays(){var report=service.report(today.minusDays(365),today);assertThat(report.days()).hasSize(366);assertThat(report.cashiers()).isEmpty();}
 @Test void eachRequiredRefundReportPermissionIsIndependentlyMandatoryBeforeAggregateReads(){
  for(String missing:List.of("POS_VIEW","POS_REPORT_VIEW","POS_REFUND_VIEW")){
   missingPermissions=Set.of(missing);
   assertThatThrownBy(()->service.report(null,null))
    .isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));
   assertThat(reads).isZero();
   assertThat(assignedScopeChecks).isZero();
  }
 }
 @Test void missingRefundReportPermissionDeniesBeforeAggregateReads(){denyPermission=true;assertThatThrownBy(()->service.report(null,null)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(reads).isZero();assertThat(assignedScopeChecks).isZero();}

 @Test void missingAssignedRegisterStopsBeforeRefundAggregateReads(){denyRegisterAssignment=true;assertThatThrownBy(()->service.report(today,today)).isInstanceOfSatisfying(ResponseStatusException.class,e->assertThat(e.getStatusCode().value()).isEqualTo(403));assertThat(assignedScopeChecks).isEqualTo(1);assertThat(reads).isZero();}
}
