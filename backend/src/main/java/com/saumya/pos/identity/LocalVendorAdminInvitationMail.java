package com.saumya.pos.identity;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Profile;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Local-profile SMTP delivery, captured by Mailpit in the Docker Compose workbench. */
@Component
@Profile("local & !prod & !production")
class LocalVendorAdminInvitationMail implements VendorAdminInvitationNotifications {
    private static final Logger LOG = LoggerFactory.getLogger(LocalVendorAdminInvitationMail.class);
    private static final DateTimeFormatter EXPIRY =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.withZone(ZoneOffset.UTC);
    private static final String EMAIL = "[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}";

    private final JavaMailSender mail;
    private final String from;
    private final String publicUrl;

    LocalVendorAdminInvitationMail(JavaMailSender mail,
                                   @Value("${app.mail.from:noreply@somya.local}") String from,
                                   @Value("${app.public-url:http://localhost:8080}") String publicUrl) {
        this.mail = mail;
        this.from = from;
        this.publicUrl = publicUrl;
    }

    @Override
    public void afterCommit(String recipient, String vendorName, String adminUsername, String token,
                            Instant expiresAt) {
        if (recipient == null || !recipient.strip().matches(EMAIL)
            || vendorName == null || vendorName.isBlank()
            || adminUsername == null || !adminUsername.matches(EMAIL)
            || token == null || !token.matches("[A-Za-z0-9_-]{43}") || expiresAt == null
            || !TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()) {
            return;
        }

        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                send(recipient.strip(), vendorName, adminUsername, token, expiresAt);
            }
        });
    }

    private void send(String recipient, String vendorName, String adminUsername, String token, Instant expiresAt) {
        try {
            String safeVendorName = vendorName.replaceAll("[\\r\\n]+", " ").strip();
            String baseUrl = publicUrl == null ? "" : publicUrl.replaceAll("/+$", "");
            String activationUrl = baseUrl + "/vendor/invitation?token=" + token;

            SimpleMailMessage message = new SimpleMailMessage();
            message.setFrom(from);
            message.setTo(recipient);
            message.setSubject("Your " + safeVendorName + " Vendor Admin invitation");
            message.setText("""
                Hello,

                %s has created a Vendor workspace for you.

                Vendor Admin account: %s

                Activate your account and choose your password using this one-time invitation link:
                %s

                This invitation expires at %s (UTC) and can only be used once.

                If you were not expecting this invitation, please contact the vendor or platform administrator.
                """.formatted(safeVendorName, adminUsername, activationUrl, EXPIRY.format(expiresAt)));
            mail.send(message);
        } catch (RuntimeException ex) {
            // Email delivery must never roll back a successfully committed tenant and membership.
            LOG.warn("Vendor Admin invitation email could not be delivered for the newly provisioned account");
        }
    }
}
