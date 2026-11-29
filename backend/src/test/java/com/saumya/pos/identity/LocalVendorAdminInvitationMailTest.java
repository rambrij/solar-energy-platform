package com.saumya.pos.identity;

import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class LocalVendorAdminInvitationMailTest {
    private final JavaMailSender mail = mock(JavaMailSender.class);
    private final LocalVendorAdminInvitationMail service =
        new LocalVendorAdminInvitationMail(mail, "noreply@somya.local", "http://localhost:8080");

    @AfterEach
    void clearSynchronization() {
        TransactionSynchronizationManager.clear();
    }

    @Test
    void sendsOneTimeActivationLinkToSelectedRecipientOnlyAfterCommit() {
        TransactionSynchronization callback = schedule("contact@vendor.test");

        verifyNoInteractions(mail);
        callback.afterCommit();

        ArgumentCaptor<SimpleMailMessage> sent = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().getFrom()).isEqualTo("noreply@somya.local");
        assertThat(sent.getValue().getTo()).containsExactly("contact@vendor.test");
        assertThat(sent.getValue().getSubject()).contains("Demo Vendor");
        assertThat(sent.getValue().getText())
            .contains("admin@vendor.test")
            .contains("http://localhost:8080/vendor/invitation?token=Abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG")
            .contains("2026-12-01T10:00:00Z");
    }

    @Test
    void rollbackNeverSendsInvitationEmail() {
        TransactionSynchronization callback = schedule("admin@vendor.test");

        callback.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK);

        verifyNoInteractions(mail);
    }

    @Test
    void invalidEmailOrMissingTransactionDoesNotScheduleDelivery() {
        service.afterCommit("not-an-email", "Demo Vendor", "admin@vendor.test",
            "Abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG", Instant.parse("2026-12-01T10:00:00Z"));
        verifyNoInteractions(mail);
        assertThat(TransactionSynchronizationManager.isSynchronizationActive()).isFalse();
    }

    private TransactionSynchronization schedule(String recipient) {
        TransactionSynchronizationManager.setActualTransactionActive(true);
        TransactionSynchronizationManager.initSynchronization();
        service.afterCommit(recipient, "Demo Vendor", "admin@vendor.test",
            "Abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG", Instant.parse("2026-12-01T10:00:00Z"));
        List<TransactionSynchronization> callbacks = TransactionSynchronizationManager.getSynchronizations();
        assertThat(callbacks).hasSize(1);
        return callbacks.getFirst();
    }
}
