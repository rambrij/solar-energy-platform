package com.saumya.pos.checkout.internal;

import com.saumya.pos.checkout.DraftExpiryJob;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.*;

class ReservationCleanupTest {

    @Test
    void compatibilitySweepDelegatesOnlyToTheTrustedDraftExpiryJob() {
        var expiry = mock(DraftExpiryJob.class);
        var cleanup = new ReservationCleanup(expiry);

        cleanup.sweep();

        verify(expiry).scheduledCleanup();
        verifyNoMoreInteractions(expiry);
    }
}
