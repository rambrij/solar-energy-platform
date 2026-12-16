package com.saumya.pos.returns;

import com.saumya.pos.checkout.ReturnSaleAccess;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.returns.internal.CashRefundItemRepository;
import com.saumya.pos.returns.internal.CashRefundRepository;
import com.saumya.pos.returns.internal.ReturnEventRepository;
import com.saumya.pos.returns.internal.ReturnItemRepository;
import com.saumya.pos.returns.internal.ReturnRepository;
import java.time.Clock;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CashRefundServiceAuthorizationBoundaryTest {

    private record BoundaryFixture(
        CashRefundService service,
        CashRefundRepository refunds,
        CashRefundItemRepository amounts,
        ReturnRepository returns,
        ReturnItemRepository returnedItems,
        ReturnEventRepository events,
        ReturnSaleAccess sales,
        RefundAllocation allocation,
        ReturnRules rules
    ) {}

    private static BoundaryFixture fixture(Set<String> permissions) {
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier", 7L, 12L, "7:cashier", permissions, false, false, true));
        var refunds = mock(CashRefundRepository.class);
        var amounts = mock(CashRefundItemRepository.class);
        var returns = mock(ReturnRepository.class);
        var returnedItems = mock(ReturnItemRepository.class);
        var events = mock(ReturnEventRepository.class);
        var sales = mock(ReturnSaleAccess.class);
        var allocation = mock(RefundAllocation.class);
        var rules = mock(ReturnRules.class);
        var service = new CashRefundService(refunds, amounts, returns, returnedItems, events,
            sales, new PosService(null, null, auth), allocation, rules, Clock.systemUTC());
        return new BoundaryFixture(service, refunds, amounts, returns, returnedItems,
            events, sales, allocation, rules);
    }

    private static Set<String> withoutPermission(Set<String> grants, String missing) {
        var permissions = new java.util.HashSet<>(grants);
        permissions.remove(missing);
        return Set.copyOf(permissions);
    }

    private static void verifyNoCollaborators(BoundaryFixture fixture) {
        verifyNoInteractions(fixture.refunds(), fixture.amounts(), fixture.returns(),
            fixture.returnedItems(), fixture.events(), fixture.sales(),
            fixture.allocation(), fixture.rules());
    }

    @Test
    void everyPublicRefundEntryPointDeniesMissingPermissionBeforePersistenceOrAudit() {
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier", 7L, 12L, "7:cashier", Set.of("POS_VIEW"), false, false, true));

        var refunds = mock(CashRefundRepository.class);
        var amounts = mock(CashRefundItemRepository.class);
        var returns = mock(ReturnRepository.class);
        var returnedItems = mock(ReturnItemRepository.class);
        var events = mock(ReturnEventRepository.class);
        var sales = mock(ReturnSaleAccess.class);
        var allocation = mock(RefundAllocation.class);
        var rules = mock(ReturnRules.class);
        var service = new CashRefundService(refunds, amounts, returns, returnedItems, events,
            sales, new PosService(null, null, auth), allocation, rules, Clock.systemUTC());

        var validPay = new CashRefundService.Pay(
            "return-1", "session-1", "Verified cash refund",
            "a".repeat(64), "CASH_HANDED_TO_BUYER");

        assertDenied(() -> service.quote("return-1", "session-1",false));
        assertDenied(() -> service.quote("return-1", "session-1",true));
        assertDenied(() -> service.pay("client-key-123", validPay));
        assertDenied(() -> service.get("refund-1"));
        assertDenied(() -> service.byReturn("return-1"));
        assertDenied(service::list);
        assertDenied(() -> service.copy("refund-1"));

        verifyNoInteractions(refunds, amounts, returns, returnedItems, events, sales, allocation, rules);
    }

    @Test
    void quoteAndPayRequireEveryRefundPermissionIndependentlyBeforePersistence() {
        Set<String> required = Set.of(
            "POS_VIEW", "POS_REFUND_VIEW", "POS_REFUND_APPROVE", "POS_REFUND_CASH_RECORD");
        var pay = new CashRefundService.Pay(
            "return-1", "session-1", "Verified cash refund",
            "a".repeat(64), "CASH_HANDED_TO_BUYER");

        for (String missing : required) {
            var boundary = fixture(withoutPermission(required, missing));
            assertDenied(() -> boundary.service().quote("return-1", "session-1", false));
            assertDenied(() -> boundary.service().pay("client-key-123", pay));
            verifyNoCollaborators(boundary);
        }
    }

    @Test
    void refundReadsRequireViewAndCopiesRequirePrintIndependentlyBeforeAnyReadOrAudit() {
        Set<String> viewGrants = Set.of("POS_VIEW", "POS_REFUND_VIEW");
        for (String missing : viewGrants) {
            var boundary = fixture(withoutPermission(viewGrants, missing));
            assertDenied(() -> boundary.service().get("refund-1"));
            assertDenied(() -> boundary.service().byReturn("return-1"));
            assertDenied(() -> boundary.service().list());
            assertDenied(() -> boundary.service().copy("refund-1"));
            verifyNoCollaborators(boundary);
        }

        Set<String> copyGrants = Set.of("POS_VIEW", "POS_REFUND_VIEW", "POS_REFUND_PRINT");
        var withoutPrint = fixture(withoutPermission(copyGrants, "POS_REFUND_PRINT"));
        assertDenied(() -> withoutPrint.service().copy("refund-1"));
        verifyNoCollaborators(withoutPrint);
    }

    @Test
    void originalTerminalRefundRequiresManualVerificationGrantBeforeAnyRefundSideEffect() {
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "supervisor", 7L, 12L, "7:supervisor",
            Set.of("POS_VIEW", "POS_REFUND_VIEW", "POS_REFUND_APPROVE", "POS_REFUND_CASH_RECORD"),
            false, false, true));

        var refunds = mock(CashRefundRepository.class);
        var amounts = mock(CashRefundItemRepository.class);
        var returns = mock(ReturnRepository.class);
        var returnedItems = mock(ReturnItemRepository.class);
        var events = mock(ReturnEventRepository.class);
        var sales = mock(ReturnSaleAccess.class);
        var allocation = mock(RefundAllocation.class);
        var rules = mock(ReturnRules.class);
        var service = new CashRefundService(refunds, amounts, returns, returnedItems, events,
            sales, new PosService(null, null, auth), allocation, rules, Clock.systemUTC());

        var simulatedPay = new CashRefundService.Pay(
            "return-1", "session-1", "Original terminal refund",
            "a".repeat(64), "SIMULATE_ORIGINAL_TENDER");

        // The base refund grants are deliberately present. Only the distinct
        // POS_TENDER_MANUAL_VERIFY grant is absent for this operation.
        assertDenied(() -> service.quote("return-1", "session-1", true));
        assertDenied(() -> service.pay("client-key-123", simulatedPay));

        verifyNoInteractions(refunds, amounts, returns, returnedItems, events, sales, allocation, rules);
    }

    @Test
    void assignedRegisterDenialStopsAllRefundReadAndCopyMethodsBeforePersistenceOrAudit() {
        var refunds = mock(CashRefundRepository.class);
        var amounts = mock(CashRefundItemRepository.class);
        var returns = mock(ReturnRepository.class);
        var returnedItems = mock(ReturnItemRepository.class);
        var events = mock(ReturnEventRepository.class);
        var sales = mock(ReturnSaleAccess.class);
        var allocation = mock(RefundAllocation.class);
        var rules = mock(ReturnRules.class);

        var retail = new PosService(null, null, null) {
            @Override
            public Scope scope() {
                return new Scope(7L, 12L, "cashier");
            }

            @Override
            public void authorize(Scope scope, String actor, String... permissions) {
                assertThat(scope.tenant()).isEqualTo(7L);
                assertThat(scope.branch()).isEqualTo(12L);
                assertThat(actor).isEqualTo("cashier");
                assertThat(permissions).contains("POS_VIEW", "POS_REFUND_VIEW");
            }

            @Override
            public void requireAssignedRegisterScope(Scope scope, String permission) {
                assertThat(scope.tenant()).isEqualTo(7L);
                assertThat(scope.branch()).isEqualTo(12L);
                assertThat(scope.cashier()).isEqualTo("cashier");
                assertThat(permission).isIn("POS_REFUND_VIEW", "POS_REFUND_PRINT");
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,
                    "An active register assignment is required");
            }
        };
        var service = new CashRefundService(refunds, amounts, returns, returnedItems, events,
            sales, retail, allocation, rules, Clock.systemUTC());

        assertDenied(() -> service.get("refund-1"));
        assertDenied(() -> service.byReturn("return-1"));
        assertDenied(service::list);
        assertDenied(() -> service.copy("refund-1"));

        verifyNoInteractions(refunds, amounts, returns, returnedItems, events, sales, allocation, rules);
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }
}
