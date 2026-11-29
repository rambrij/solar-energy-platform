package com.saumya.pos.identity;

import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * Production-safe default. A live email provider must be explicitly approved and configured
 * before invitation delivery is enabled outside the local profile.
 */
@Component
@Profile("!local | prod | production")
class DisabledVendorAdminInvitationNotifications implements VendorAdminInvitationNotifications {
    @Override
    public void afterCommit(String recipient, String vendorName, String adminUsername, String token,
                            java.time.Instant expiresAt) {
        // Intentionally disabled until an approved production email provider is configured.
    }
}
