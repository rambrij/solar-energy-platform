package com.saumya.pos.reporting;

import com.saumya.pos.checkout.SalesReportService;
import com.saumya.pos.reporting.internal.ReportExportAuditRepository;
import com.saumya.pos.returns.RefundReportService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Direct deny-before-report/audit checks for the branch-scoped CSV export ports. */
class ReportExportServiceAuthorizationBoundaryTest {
    private static final LocalDate DATE = LocalDate.of(2026, 12, 8);
    private static final Set<String> SALES_GRANTS =
        Set.of("POS_VIEW", "POS_REPORT_VIEW", "POS_REPORT_EXPORT");
    private static final Set<String> REFUND_GRANTS =
        Set.of("POS_VIEW", "POS_REPORT_VIEW", "POS_REPORT_EXPORT", "POS_REFUND_VIEW");

    private record Fixture(ReportExportService service, AuthorizationContext authorization,
            SalesReportService sales, RefundReportService refunds, ReportExportAuditRepository audits) { }

    private Fixture fixture() {
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(vendor(SALES_GRANTS));
        var retail = new PosService(null, null, null) {
            @Override public Scope scope() { return new Scope(7L, 9L, "cashier@example.test"); }
        };
        ReflectionTestUtils.setField(retail, "authContext", authorization);
        var sales = mock(SalesReportService.class);
        var refunds = mock(RefundReportService.class);
        var audits = mock(ReportExportAuditRepository.class);
        var service = new ReportExportService(sales, refunds, retail, audits, new CsvWriter(),
            java.time.Clock.systemUTC());
        return new Fixture(service, authorization, sales, refunds, audits);
    }

    @Test
    void everySalesExportGrantIsRequiredBeforeReportOrAuditAccess() {
        var f = fixture();
        for (String missing : SALES_GRANTS) {
            var grants = new HashSet<>(SALES_GRANTS);
            grants.remove(missing);
            when(f.authorization().current()).thenReturn(vendor(Set.copyOf(grants)));
            assertDenied(() -> f.service().sales("cashier@example.test", DATE, DATE, "ALL", "Daily review"));
        }
        verifyNoInteractions(f.sales(), f.refunds(), f.audits());
    }

    @Test
    void everyCashRefundExportGrantIsRequiredBeforeRefundReportOrAuditAccess() {
        var f = fixture();
        for (String missing : REFUND_GRANTS) {
            var grants = new HashSet<>(REFUND_GRANTS);
            grants.remove(missing);
            when(f.authorization().current()).thenReturn(vendor(Set.copyOf(grants)));
            assertDenied(() -> f.service().refunds("cashier@example.test", DATE, DATE, "Refund review"));
        }
        verifyNoInteractions(f.sales(), f.refunds(), f.audits());
    }

    @Test
    void customerActorWithForgedExportGrantsCannotInvokeEitherExport() {
        var f = fixture();
        when(f.authorization().current()).thenReturn(new AuthorizationContext.Context(
            "cashier@example.test", null, null, null, REFUND_GRANTS, false, true, false));

        assertDenied(() -> f.service().sales("cashier@example.test", DATE, DATE, "ALL", "Daily review"));
        assertDenied(() -> f.service().refunds("cashier@example.test", DATE, DATE, "Refund review"));

        verifyNoInteractions(f.sales(), f.refunds(), f.audits());
    }

    @Test
    void anotherVendorIdentityCannotSubstituteTheRequestedCashier() {
        var f = fixture();
        when(f.authorization().current()).thenReturn(new AuthorizationContext.Context(
            "actual-cashier@example.test", 7L, 9L, "7:actual-cashier@example.test",
            REFUND_GRANTS, false, false, true));

        assertDenied(() -> f.service().sales("forged@example.test", DATE, DATE, "ALL", "Daily review"));
        assertDenied(() -> f.service().refunds("forged@example.test", DATE, DATE, "Refund review"));

        verifyNoInteractions(f.sales(), f.refunds(), f.audits());
    }

    private static AuthorizationContext.Context vendor(Set<String> grants) {
        return new AuthorizationContext.Context("cashier@example.test", 7L, 9L,
            "7:cashier@example.test", grants, false, false, true);
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call)
            .isInstanceOfSatisfying(ResponseStatusException.class, error ->
                assertThat(error.getStatusCode().value()).isEqualTo(403));
    }
}
