package com.saumya.pos.platform;

import com.saumya.pos.identity.IdentityProvisioningService;
import com.saumya.pos.identity.VendorAdminInvitationNotifications;
import com.saumya.pos.membership.MembershipService;
import com.saumya.pos.retail.BranchProvisioningService;
import com.saumya.pos.security.AuthorizationContext;
import com.saumya.pos.subscription.TenantSubscriptionService;
import com.saumya.pos.tenant.TenantLifecycleService;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.HealthEndpoint;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class PlatformAdminServiceInvitationDeliveryTest {
    private static final Instant EXPIRY = Instant.parse("2026-12-01T10:00:00Z");
    private static final String TOKEN = "Abcdefghijklmnopqrstuvwxyz0123456789ABCDEFG";

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void sendsInvitationToContactEmailWhenProvided() {
        var fixtures = new Fixtures();
        var request = new TenantLifecycleService.Registration("demo-vendor", "Demo Vendor", "Demo Vendor Ltd",
            "contact@demo.test", null, null, null, "admin@demo.test", false);

        var result = fixtures.service.onboard(request, "platform@somya.test", null);

        assertThat(result.invitationEmailRecipient()).isEqualTo("contact@demo.test");
        verify(fixtures.notifications).afterCommit("contact@demo.test", "Demo Vendor", "admin@demo.test", TOKEN, EXPIRY);
    }

    @Test
    void fallsBackToInitialVendorAdminEmailWhenContactEmailIsBlank() {
        var fixtures = new Fixtures();
        var request = new TenantLifecycleService.Registration("demo-vendor", "Demo Vendor", "Demo Vendor Ltd",
            "  ", null, null, null, "admin@demo.test", false);

        var result = fixtures.service.onboard(request, "platform@somya.test", null);

        assertThat(result.invitationEmailRecipient()).isEqualTo("admin@demo.test");
        verify(fixtures.notifications).afterCommit("admin@demo.test", "Demo Vendor", "admin@demo.test", TOKEN, EXPIRY);
    }

    @Test
    void doesNotSendAnotherInvitationForAnAlreadyActiveIdentity() {
        var fixtures = new Fixtures();
        when(fixtures.identities.issueInvitation("admin@demo.test"))
            .thenReturn(new com.saumya.pos.security.IdentityInvitationPort.Invitation("admin@demo.test", null, null, true));
        var request = new TenantLifecycleService.Registration("demo-vendor", "Demo Vendor", "Demo Vendor Ltd",
            "contact@demo.test", null, null, null, "admin@demo.test", false);

        var result = fixtures.service.onboard(request, "platform@somya.test", null);

        assertThat(result.accountAlreadyActive()).isTrue();
        assertThat(result.invitationEmailRecipient()).isNull();
        verifyNoInteractions(fixtures.notifications);
    }

    private static final class Fixtures {
        final TenantLifecycleService tenants = mock(TenantLifecycleService.class);
        final BranchProvisioningService branches = mock(BranchProvisioningService.class);
        final MembershipService memberships = mock(MembershipService.class);
        final IdentityProvisioningService identities = mock(IdentityProvisioningService.class);
        final PlatformAuditService audit = mock(PlatformAuditService.class);
        final HealthEndpoint health = mock(HealthEndpoint.class);
        final TenantSubscriptionService subscriptions = mock(TenantSubscriptionService.class);
        final VendorAdminInvitationNotifications notifications = mock(VendorAdminInvitationNotifications.class);
        final PlatformAdminService service;

        Fixtures() {
            SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("platform@somya.test", "n/a", List.of(
                    new SimpleGrantedAuthority("PLATFORM_TENANT_CREATE"),
                    new SimpleGrantedAuthority(AuthorizationContext.ACTOR_CONTEXT_PLATFORM))));
            var tenant = new TenantLifecycleService.TenantSummary(11, "demo-vendor", "Demo Vendor",
                "Demo Vendor Ltd", "contact@demo.test", null, null, null, "PENDING", null,
                "admin@demo.test", Instant.EPOCH, Instant.EPOCH, 0, null);
            when(tenants.create(any())).thenReturn(tenant);
            when(tenants.assignOnlineBranch(11, 101)).thenReturn(tenant);
            when(tenants.get(11)).thenReturn(tenant);
            when(branches.createInitialBranch(11, "Main Branch")).thenReturn(101L);
            when(identities.issueInvitation("admin@demo.test")).thenReturn(
                new com.saumya.pos.security.IdentityInvitationPort.Invitation("admin@demo.test", TOKEN, EXPIRY, false));
            when(memberships.provisionInitialVendorAdmin(11, 101, "admin@demo.test"))
                .thenReturn(new MembershipService.Provisioning("admin@demo.test", 11, 101, true, 30));

            service = new PlatformAdminService(tenants, branches, memberships, identities, audit, health,
                Clock.systemUTC(), subscriptions, notifications);
        }
    }
}
