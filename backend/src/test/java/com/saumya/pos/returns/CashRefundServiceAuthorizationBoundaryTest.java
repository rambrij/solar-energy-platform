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

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CashRefundServiceAuthorizationBoundaryTest {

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

        assertDenied(() -> service.quote("return-1", "session-1"));
        assertDenied(() -> service.pay("client-key-123", validPay));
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
