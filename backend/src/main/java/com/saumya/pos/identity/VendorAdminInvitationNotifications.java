package com.saumya.pos.identity;

import java.time.Instant;

/** Delivery boundary for initial Vendor Admin invitations. */
@FunctionalInterface
public interface VendorAdminInvitationNotifications {
    void afterCommit(String recipient, String vendorName, String adminUsername, String token, Instant expiresAt);
}
