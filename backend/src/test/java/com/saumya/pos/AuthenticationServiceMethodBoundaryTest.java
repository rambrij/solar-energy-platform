package com.saumya.pos;

import com.saumya.pos.identity.AuthenticationService;
import com.saumya.pos.identity.CustomerEmailVerificationService;
import com.saumya.pos.identity.JwtService;
import com.saumya.pos.identity.internal.CustomerRepository;
import com.saumya.pos.identity.internal.GlobalUserRepository;
import com.saumya.pos.identity.internal.IdentitySequenceRepository;
import com.saumya.pos.identity.internal.PlatformGrantRepository;
import com.saumya.pos.identity.internal.RefreshSessionRepository;
import com.saumya.pos.identity.internal.IdentitySecurityEventRepository;
import com.saumya.pos.security.ActorSessionDetails;
import com.saumya.pos.security.VendorMembershipAccess;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AuthenticationServiceMethodBoundaryTest {
    private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-09T00:00:00Z"), ZoneOffset.UTC);

    private final GlobalUserRepository users = mock(GlobalUserRepository.class);
    private final CustomerRepository customers = mock(CustomerRepository.class);
    private final IdentitySequenceRepository sequence = mock(IdentitySequenceRepository.class);
    private final RefreshSessionRepository sessions = mock(RefreshSessionRepository.class);
    private final VendorMembershipAccess memberships = mock(VendorMembershipAccess.class);
    private final PasswordEncoder passwords = mock(PasswordEncoder.class);
    private final PlatformGrantRepository platform = mock(PlatformGrantRepository.class);
    private final CustomerEmailVerificationService emailVerification = mock(CustomerEmailVerificationService.class);
    private final IdentitySecurityEventRepository securityEvents = mock(IdentitySecurityEventRepository.class);

    private AuthenticationService service;

    @BeforeEach
    void setUp() {
        when(passwords.encode(anyString())).thenReturn("dummy-hash");
        when(passwords.matches(anyString(), anyString())).thenReturn(false);
        when(users.findByUsername(anyString())).thenReturn(Optional.empty());
        when(customers.resolve(anyString())).thenReturn(Optional.empty());
        when(memberships.resolve(anyString())).thenReturn(Optional.empty());
        when(memberships.hasMembership(anyString())).thenReturn(false);
        when(platform.permissions(anyString())).thenReturn(List.of());

        var environment = new MockEnvironment();
        environment.setActiveProfiles("test");
        service = new AuthenticationService(
            users, customers, sequence, sessions, memberships, passwords,
            new JwtService("", environment, CLOCK), CLOCK, platform, environment);
        ReflectionTestUtils.setField(service, "emailVerification", emailVerification);
        ReflectionTestUtils.setField(service, "securityEvents", securityEvents);
    }

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void loginWithoutOptionalActorContextRejectsUnknownUserBeforeSessionWrite() {
        assertThatThrownBy(() -> service.login("unknown@example.test", "wrong-password"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void loginWithTotpOverloadRejectsUnknownUserBeforeSessionWrite() {
        assertThatThrownBy(() -> service.login("unknown@example.test", "wrong-password", "000000"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void loginWithExplicitActorOverloadRejectsUnknownUserBeforeSessionWrite() {
        assertThatThrownBy(() -> service.login("unknown@example.test", "wrong-password",
            "000000", AuthenticationService.ActorType.VENDOR, 10L))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void registerRejectsInvalidInputBeforeSequenceOrIdentityAccess() {
        assertThatThrownBy(() -> service.register("invalid-address", "short"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sequence, users, customers, emailVerification);
    }

    @Test
    void refreshRejectsMalformedTokenBeforeSessionLookup() {
        assertThatThrownBy(() -> service.refresh("not-a-refresh-token"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void logoutIgnoresMalformedTokenWithoutSessionLookup() {
        service.logout("not-a-refresh-token");
        verifyNoInteractions(sessions);
    }

    @Test
    void authenticateRejectsMissingSessionFamilyBeforeSessionLookup() {
        var token = org.springframework.security.oauth2.jwt.Jwt.withTokenValue("access-token")
            .header("alg", "none")
            .subject("unknown@example.test")
            .build();

        assertThatThrownBy(() -> service.authenticate(token))
            .isInstanceOf(org.springframework.security.authentication.BadCredentialsException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void switchContextRequiresAuthenticatedPrincipalBeforeSessionLookup() {
        assertThatThrownBy(() -> service.switchContext("buyer@example.test", "A".repeat(43),
            AuthenticationService.ActorType.CUSTOMER, null))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(sessions);
    }

    @Test
    void revokeOtherSessionsRejectsVendorActorDespiteForgedCustomerGrant() {
        var authentication = new UsernamePasswordAuthenticationToken("vendor@example.test", "n/a", List.of(
            new SimpleGrantedAuthority("CUSTOMER"),
            new SimpleGrantedAuthority(com.saumya.pos.security.AuthorizationContext.ACTOR_CONTEXT_VENDOR)));
        authentication.setDetails(new ActorSessionDetails("VENDOR", 10L, "10:vendor@example.test", "family"));
        SecurityContextHolder.getContext().setAuthentication(authentication);

        assertThatThrownBy(() -> service.revokeOtherSessions("vendor@example.test"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(customers, users, sessions, securityEvents);
    }

    @Test
    void meRejectsAnonymousCallerBeforeIdentityLookup() {
        assertThatThrownBy(() -> service.me("buyer@example.test"))
            .isInstanceOf(ResponseStatusException.class);
        verifyNoInteractions(users, customers, memberships, platform);
    }

    @Test
    void verifyCustomerEmailDelegatesOpaqueTokenToVerificationService() {
        service.verifyCustomerEmail("opaque-token");
        verify(emailVerification).verify("opaque-token");
    }

    @Test
    void resendCustomerVerificationDelegatesAddressToEnumerationSafeService() {
        service.resendCustomerVerification("buyer@example.test");
        verify(emailVerification).resend("buyer@example.test");
    }
}
