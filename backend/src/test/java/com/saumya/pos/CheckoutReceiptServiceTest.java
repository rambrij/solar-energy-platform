package com.saumya.pos;
import com.saumya.pos.checkout.CheckoutReceiptService;
import com.saumya.pos.checkout.internal.DraftRepository;
import com.saumya.pos.checkout.internal.DraftOrder;
import com.saumya.pos.retail.PosService;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
class CheckoutReceiptServiceTest {
 @Test void malformedReferencesCannotReachPrivateReceiptData(){assertThatThrownBy(()->new CheckoutReceiptService(null,null,null,null,null,null).receipt(new PosService.Scope(1,1,"alice"),"../private")).hasMessageContaining("Receipt unavailable");}
    
    @Test
    void forgedScopeCannotSelectAnotherTenantOrBranch() {
        var retail = new PosService(null, null, null) {
            public Scope scope() {
                return new Scope(1, 1, "name");
            }
            @Override public void authorize(Scope scope,String actor,String... permissions){}
            @Override public void requireAssignedRegisterScope(Scope scope,String permission){}
            @Override public void requireAssignedResourceSession(Scope scope,String owner,String session,String... permissions){}
        };
        var reader = new CheckoutReceiptService(null, null, null, null, null, retail);
        assertThatThrownBy(() -> reader.receipt(new PosService.Scope(2, 2, "alice"), "order")).hasMessageContaining("Receipt unavailable");
        assertThatThrownBy(() -> reader.receipt(new PosService.Scope(1, 2, "alice"), "order")).hasMessageContaining("Receipt unavailable");
    }
    
    @Test
    void absentOrderCannotReachBuyerOrTenderPersistence() {
        var retail = new PosService(null, null, null) {
            public Scope scope() {
                return new Scope(1, 1, "name");
            }
            @Override public void authorize(Scope scope,String actor,String... permissions){}
            @Override public void requireAssignedRegisterScope(Scope scope,String permission){}
            @Override public void requireAssignedResourceSession(Scope scope,String owner,String session,String... permissions){}
        };
        var orders = (DraftRepository) java.lang.reflect.Proxy.newProxyInstance(
                DraftRepository.class.getClassLoader(), new Class<?>[] { DraftRepository.class }, (p, m, a) -> {
                    assertThat(m.getName()).isEqualTo("lock");
                    assertThat(a).containsExactly(1L, "private-order");
                    return java.util.Optional.empty();
                }
        );
        assertThatThrownBy(() -> new CheckoutReceiptService(orders, null, null, null, null, retail).receipt(new PosService.Scope(1, 1, "alice"), "private-order")).hasMessageContaining("Receipt unavailable");
    }
    @Test
    void foreignBranchReceiptUsesTheSameNotFoundResponseAsAnUnknownSale() {
        var scope = new PosService.Scope(1, 1, "cashier");
        var retail = mock(PosService.class);
        var orders = mock(DraftRepository.class);
        var order = mock(DraftOrder.class);
        when(retail.scope()).thenReturn(scope);
        when(orders.lock(1L, "foreign-receipt")).thenReturn(java.util.Optional.of(order));
        when(order.status()).thenReturn("PAID");
        when(order.channel()).thenReturn("IN_STORE");
        when(order.branch()).thenReturn(2L);
        when(order.cashier()).thenReturn("other-cashier");
        var receipts = new CheckoutReceiptService(orders, null, null, null, null, retail);
        org.springframework.test.util.ReflectionTestUtils.setField(receipts, "em",
                mock(jakarta.persistence.EntityManager.class));

        assertThatThrownBy(() -> receipts.receipt(scope, "foreign-receipt"))
                .isInstanceOfSatisfying(org.springframework.web.server.ResponseStatusException.class,
                        error -> assertThat(error.getStatusCode().value()).isEqualTo(404));
        verify(retail, never()).authorize(scope, scope.cashier(), "POS_RECEIPT_VIEW", "POS_TENDER_MANUAL_VERIFY");
    }
}
