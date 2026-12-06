package com.saumya.pos.platform;

import org.springframework.security.core.Authentication;

/**
 * Platform-module entry point for the shared platform actor and permission guard.
 *
 * The security module owns the canonical checks so platform authorization
 * cannot drift from the actor-context enforcement used by other modules.
 */
public final class PlatformAuthorization {
    private PlatformAuthorization() {}

    public static Authentication require(String permission, String expectedActor) {
        return com.saumya.pos.security.PlatformAuthorization.require(permission, expectedActor);
    }
}
