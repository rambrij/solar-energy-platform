package com.saumya.pos.checkout;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class TenderReviewServiceAuthorizationBoundaryTest {
    @Test
    void rejectedEvidenceAuthorizationNeverReachesVerifiedFinalization() {
        var payments = mock(PaymentCheckoutService.class);
        var denied = new ResponseStatusException(HttpStatus.FORBIDDEN, "Payment review access denied");
        var request = new PaymentCheckoutService.Review(
            "attempt-1", "CONFIRM", "provider-reference", "evidence-reference", "review reason");
        when(payments.verifyEvidence("customer@example.test", "order-1", request))
            .thenThrow(denied);
        var service = new TenderReviewService(payments);

        assertThatThrownBy(() -> service.review("customer@example.test", "order-1", request))
            .isSameAs(denied);

        verify(payments).verifyEvidence("customer@example.test", "order-1", request);
        verify(payments, never()).finalizeVerified(anyString(), anyString(), anyString());
        verifyNoMoreInteractions(payments);
    }
}
