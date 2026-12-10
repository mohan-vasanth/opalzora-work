package com.opalzora.liveview.security;

import com.opalzora.liveview.profile.Profile;
import com.opalzora.liveview.profile.ProfileRepository;
import java.time.Instant;
import java.util.UUID;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.stereotype.Component;

/**
 * Runs after the JWT signature, issuer, audience and expiry have been verified. Loads the profile from
 * the database on every request, so deactivation, role changes and revocations take effect immediately.
 * Any claim in the token about roles (e.g. app_metadata, user_role) is deliberately ignored.
 */
@Component
public class ProfileJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final ProfileRepository profiles;
    private final RevokedSessionRepository revoked;

    public ProfileJwtConverter(ProfileRepository profiles, RevokedSessionRepository revoked) {
        this.profiles = profiles;
        this.revoked = revoked;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        UUID userId = parseUuid(jwt.getSubject());
        if (userId == null) throw new InvalidBearerTokenException("Invalid token subject");

        Profile p = profiles.findById(userId).orElseThrow(() -> new InvalidBearerTokenException("No profile"));
        if (!p.active()) throw new InvalidBearerTokenException("Account inactive");
        if (p.mustCompleteAccountSetup()) throw new InvalidBearerTokenException("Account setup is pending");

        UUID sessionId = sessionId(jwt);
        if (issuedBeforeCredentialChange(p, jwt.getIssuedAt(), sessionId)) {
            throw new InvalidBearerTokenException("Token issued before credentials changed");
        }
        if (sessionId != null && revoked.isRevoked(sessionId)) {
            throw new InvalidBearerTokenException("Session signed out");
        }

        return new LiveViewAuthentication(new LiveViewPrincipal(
                p.id(), p.email(), p.fullName(), p.username(),
                p.role(), p.mustChangePassword(), false, sessionId, jwt.getIssuedAt(),
                jwt.getExpiresAt()));
    }

    /**
     * Token issue times have one-second precision. Tokens from before the password change are rejected; a token
     * from the very same second is accepted only if it belongs to the session the change itself created.
     */
    public static boolean issuedBeforeCredentialChange(Profile p, Instant issuedAt, UUID sessionId) {
        Instant validAfter = p.tokensValidAfter();
        if (validAfter == null) return false;
        if (issuedAt == null || issuedAt.isBefore(validAfter)) return true;
        return issuedAt.equals(validAfter) && !java.util.Objects.equals(sessionId, p.tokensValidSessionId());
    }

    public static UUID sessionId(Jwt jwt) {
        Object v = jwt.getClaims().get("session_id");
        return v == null ? null : parseUuid(v.toString());
    }

    private static UUID parseUuid(String s) {
        try {
            return s == null ? null : UUID.fromString(s);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
