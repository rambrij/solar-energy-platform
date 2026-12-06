package com.saumya.pos.identity;

import com.saumya.pos.identity.internal.GlobalUserRepository;
import com.saumya.pos.identity.internal.PlatformGrantRepository;
import com.saumya.pos.security.AuthorizationContext;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

class PlatformIdentityQueryServiceAuthorizationBoundaryTest {
    @Test
    void vendorActorCannotEnumeratePlatformIdentitiesEvenWithForgedPlatformGrant() {
        var users = mock(GlobalUserRepository.class);
        var grants = mock(PlatformGrantRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "vendor@example.test", 7L, 11L, "7:vendor@example.test",
            Set.of("PLATFORM_IDENTITY_MANAGE"), false, false, true
        ));

        var service = new PlatformIdentityQueryService(users, grants, authorization);

        assertThatThrownBy(service::list)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verify(authorization).current();
        verifyNoInteractions(users, grants);
    }

    @Test
    void platformActorNeedsIdentityManagementPermissionBeforeRepositoryReads() {
        var users = mock(GlobalUserRepository.class);
        var grants = mock(PlatformGrantRepository.class);
        var authorization = mock(AuthorizationContext.class);
        when(authorization.current()).thenReturn(new AuthorizationContext.Context(
            "operator@platform.test", null, null, null,
            Set.of("PLATFORM_AUDIT_VIEW"), true, false, false
        ));

        var service = new PlatformIdentityQueryService(users, grants, authorization);

        assertThatThrownBy(service::list)
            .isInstanceOfSatisfying(ResponseStatusException.class,
                error -> org.assertj.core.api.Assertions.assertThat(error.getStatusCode())
                    .isEqualTo(org.springframework.http.HttpStatus.FORBIDDEN));
        verify(authorization).current();
        verifyNoInteractions(users, grants);
    }
}
