package com.opalzora.liveview.security;

import com.opalzora.liveview.profile.Role;
import java.time.Instant;
import java.util.UUID;

/**
 * The signed-in user for the current request. Built from the database profile on every request —
 * role and status are never taken from the token or the browser.
 */
public record LiveViewPrincipal(
        UUID id,
        String email,
        String fullName,
        String username,
        Role role,
        boolean mustChangePassword,
        boolean mustCompleteAccountSetup,
        UUID sessionId,
        Instant tokenIssuedAt,
        Instant tokenExpiresAt) {

    public boolean isAdmin() {
        return role == Role.ADMIN;
    }
}
