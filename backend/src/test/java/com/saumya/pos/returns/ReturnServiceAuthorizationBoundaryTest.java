package com.saumya.pos.returns;

import com.saumya.pos.checkout.ReturnSaleAccess;
import com.saumya.pos.inventory.InventoryService;
import com.saumya.pos.retail.PosService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.returns.internal.ReturnRepository;
import com.saumya.pos.returns.internal.ReturnItemRepository;
import com.saumya.pos.returns.internal.ReturnEventRepository;
import java.time.Clock;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class ReturnServiceAuthorizationBoundaryTest {

    @Test
    void everyPublicReturnEntryPointDeniesBeforeRepositoryAndInventoryAccess() {
        var auth = mock(AuthorizationContext.class);
        when(auth.current()).thenReturn(new AuthorizationContext.Context(
            "cashier", 7L, 12L, "7:cashier", Set.of("POS_VIEW"), false, false, true));

        var cases = mock(ReturnRepository.class);
        var items = mock(ReturnItemRepository.class);
        var events = mock(ReturnEventRepository.class);
        var sales = mock(ReturnSaleAccess.class);
        var stock = mock(InventoryService.class);
        var rules = mock(ReturnRules.class);
        var service = new ReturnService(cases, items, events, sales,
            new PosService(null, null, auth), stock, rules, Clock.systemUTC());

        var create = new ReturnService.Create("order-1", "session-1",
            List.of(new ReturnService.Item(1L, 1)), "Reason",
            "ORIGINAL_RECEIPT", "Receipt checked");
        var review = new ReturnService.Review("APPROVED", "Independent review");
        var inspect = new ReturnService.Inspect(List.of(
            new ReturnService.Inspection(1L, "SELLABLE", "RESTOCK", "Condition checked")));

        assertDenied(() -> service.eligibility("order-1"));
        assertDenied(() -> service.create("client-key-123", create));
        assertDenied(() -> service.review("return-1", review));
        assertDenied(() -> service.inspect("return-1", inspect));
        assertDenied(() -> service.get("return-1"));

        verifyNoInteractions(cases, items, events, sales, stock);
    }

    private static void assertDenied(org.assertj.core.api.ThrowableAssert.ThrowingCallable operation) {
        assertThatThrownBy(operation).isInstanceOfSatisfying(ResponseStatusException.class,
            error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN));
    }
}
