package com.opalzora.liveview.profile;

import java.time.Instant;
import java.util.UUID;

/**
 * Row of liveview.profiles — the only source of truth for role and account status.
 *
 * @param tokensValidAfter     tokens issued before this instant are rejected (set on password change)
 * @param tokensValidSessionId the session created by that change; the only session whose tokens issued in the
 *                             same second as {@code tokensValidAfter} are still accepted
 */
public record Profile(
        UUID id,
        String fullName,
        String email,
        Role role,
        boolean active,
        boolean mustChangePassword,
        Instant tokensValidAfter,
        UUID tokensValidSessionId) {}
