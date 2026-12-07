package com.saumya.pos.checkout;

import com.saumya.pos.checkout.internal.CashierSalesRepository;
import com.saumya.pos.checkout.internal.SalesReportRepository;
import com.saumya.pos.retail.PosService;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class CashierAndSalesReportServiceAuthorizationBoundaryTest {

    private static final String ACTOR = "cashier@vendor.test";
    private static final PosService.Scope SCOPE = new PosService.Scope(7L, 11L, ACTOR);

    @Test
    void cashierReportRejectsMissingPermissionBeforeAggregateQueries() {
        var reports = mock(CashierSalesRepository.class);
        var retail = mock(PosService.class);
        when(retail.scope()).thenReturn(SCOPE);
        doThrow(forbidden()).when(retail).authorize(eq(SCOPE), eq(ACTOR), any(String[].class));
        var service = new CashierSalesService(reports, retail, Clock.systemUTC());

        assertForbidden(() -> service.report(ACTOR, null, null, 0, 20));

        verifyNoInteractions(reports);
    }

    @Test
    void salesReportRejectsMissingPermissionBeforeAggregateQueries() {
        var reports = mock(SalesReportRepository.class);
        var retail = mock(PosService.class);
        when(retail.scope()).thenReturn(SCOPE);
        doThrow(forbidden()).when(retail).authorize(eq(SCOPE), eq(ACTOR), any(String[].class));
        var service = new SalesReportService(reports, retail, Clock.systemUTC());

        assertForbidden(() -> service.report(ACTOR, null, null, "ALL"));

        verifyNoInteractions(reports);
    }

    @Test
    void cashierReportRejectsMissingRegisterAssignmentBeforeAggregateQueries() {
        var reports = mock(CashierSalesRepository.class);
        var retail = mock(PosService.class);
        when(retail.scope()).thenReturn(SCOPE);
        doThrow(forbidden()).when(retail)
            .requireAssignedRegisterScope(SCOPE, "POS_CASHIER_REPORT_VIEW");
        var service = new CashierSalesService(reports, retail, Clock.systemUTC());

        assertForbidden(() -> service.report(ACTOR, null, null, 0, 20));

        verifyNoInteractions(reports);
    }

    @Test
    void salesReportRejectsMissingRegisterAssignmentBeforeAggregateQueries() {
        var reports = mock(SalesReportRepository.class);
        var retail = mock(PosService.class);
        when(retail.scope()).thenReturn(SCOPE);
        doThrow(forbidden()).when(retail).requireAssignedRegisterScope(SCOPE, "POS_REPORT_VIEW");
        var service = new SalesReportService(reports, retail, Clock.systemUTC());

        assertForbidden(() -> service.report(ACTOR, null, null, "ALL"));

        verifyNoInteractions(reports);
    }

    private static ResponseStatusException forbidden() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "POS report access denied");
    }

    private static void assertForbidden(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }
}
