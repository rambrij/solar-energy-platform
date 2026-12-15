package com.saumya.pos.identity;

import com.saumya.pos.identity.internal.GlobalUserRepository;
import com.saumya.pos.identity.internal.PlatformGrantRepository;
import com.saumya.pos.security.AuthorizationContext;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.FORBIDDEN;
import java.util.List;
import org.springframework.stereotype.Service;

/** Read-only application boundary for platform identity administration. */
@Service
public class PlatformIdentityQueryService {
    private final GlobalUserRepository users;
    private final PlatformGrantRepository grants;
    private final AuthorizationContext authorization;

    public PlatformIdentityQueryService(GlobalUserRepository users, PlatformGrantRepository grants,
            AuthorizationContext authorization) {
        this.users = users;
        this.grants = grants;
        this.authorization = authorization;
    }

    public record Identity(String username, boolean mfaEnrolled, int failedMfaAttempts,
                           String lockedUntil, List<String> permissions) {}

    public List<Identity> list() {
        var actor = authorization.current();
        if (!actor.isPlatformUser()) {
            throw new ResponseStatusException(FORBIDDEN, "Platform identity required");
        }
        actor.requirePermission("PLATFORM_IDENTITY_MANAGE");
        return grants.usernames().stream().map(username -> {
            var user = users.findByUsername(username).orElseThrow();
            return new Identity(username, user.platformMfaEnrolled(), user.platformMfaFailedAttempts(),
                user.platformMfaLockedUntil() == null ? null : user.platformMfaLockedUntil().toString(),
                grants.permissions(username));
        }).toList();
    }
}
