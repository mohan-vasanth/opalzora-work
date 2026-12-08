package com.opalzora.liveview.auth;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.auth.AuthDtos.UserDto;
import com.opalzora.liveview.auth.idp.IdentityProvider;
import com.opalzora.liveview.auth.idp.IdentityProvider.SignOutScope;
import com.opalzora.liveview.auth.idp.IdentityProvider.Tokens;
import com.opalzora.liveview.auth.idp.IdpException;
import com.opalzora.liveview.camera.stream.StreamRevocationService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.config.AppProperties;
import com.opalzora.liveview.profile.Profile;
import com.opalzora.liveview.profile.ProfileRepository;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.ProfileJwtConverter;
import com.opalzora.liveview.security.RateLimiter;
import com.opalzora.liveview.security.RevokedSessionRepository;
import com.opalzora.liveview.common.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** Result of a successful sign-in / refresh / password change: new tokens for the cookies and the user. */
    public record Session(Tokens tokens, UserDto user) {}

    private final IdentityProvider idp;
    private final JwtDecoder jwtDecoder;
    private final ProfileRepository profiles;
    private final RevokedSessionRepository revoked;
    private final StreamRevocationService streams;
    private final AuditService audit;
    private final RateLimiter rateLimiter;
    private final AppProperties.RateLimits limits;
    private final Duration sessionLifetime;
    private final Clock clock;

    public AuthService(IdentityProvider idp, JwtDecoder jwtDecoder, ProfileRepository profiles, RevokedSessionRepository revoked,
                       StreamRevocationService streams, AuditService audit, RateLimiter rateLimiter, AppProperties props, Clock clock) {
        this.idp = idp;
        this.jwtDecoder = jwtDecoder;
        this.profiles = profiles;
        this.revoked = revoked;
        this.streams = streams;
        this.audit = audit;
        this.rateLimiter = rateLimiter;
        this.limits = props.rateLimits();
        this.sessionLifetime = props.cookies().refreshMaxAge();
        this.clock = clock;
    }

    // ------------------------------------------------------------------ sign in

    public Session login(String rawEmail, String password, String ip) {
        String email = rawEmail.trim().toLowerCase(Locale.ROOT);
        rateLimiter.check("login-ip:" + ip, limits.loginPerIp(), limits.loginWindow());
        // Per account *and* address: failures from one address cannot lock the real user out elsewhere.
        rateLimiter.check("login-email-ip:" + email + "|" + ip, limits.loginPerEmail(), limits.loginWindow());
        // Account-wide ceiling: guessing spread over many addresses is still stopped.
        rateLimiter.check("login-email:" + email, limits.loginPerEmailGlobal(), limits.loginWindow());

        Tokens tokens;
        try {
            tokens = idp.signInWithPassword(email, password);
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.INVALID_CREDENTIALS) {
                failedLogin(email, ip, "invalid_credentials");
                throw ApiException.invalidCredentials();
            }
            throw mapUnavailable(e);
        }

        Jwt jwt = verify(tokens.accessToken());
        Optional<Profile> profile = profiles.findById(UUID.fromString(jwt.getSubject()));
        if (profile.isEmpty() || !profile.get().active()) {
            // Same answer as a wrong password: never reveal that the account exists but is disabled.
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            failedLogin(email, ip, profile.isEmpty() ? "no_profile" : "inactive");
            throw ApiException.invalidCredentials();
        }

        Profile p = profile.get();
        audit.record(new AuditService.Entry(p.id(), p.role(), AuditAction.LOGIN_SUCCEEDED, "session",
                String.valueOf(ProfileJwtConverter.sessionId(jwt)), null, Map.of(), ip));
        return new Session(tokens, UserDto.of(p));
    }

    private void failedLogin(String email, String ip, String reason) {
        audit.record(new AuditService.Entry(null, null, AuditAction.LOGIN_FAILED, "session", null, null,
                Map.of("email", email, "reason", reason), ip));
    }

    // ------------------------------------------------------------------ refresh

    public Session refresh(String refreshToken, String ip) {
        rateLimiter.check("refresh-ip:" + ip, limits.refreshPerIp(), limits.refreshWindow());
        Tokens tokens;
        try {
            tokens = idp.refresh(refreshToken);
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.INVALID_SESSION || e.kind() == IdpException.Kind.INVALID_CREDENTIALS) {
                throw ApiException.unauthenticated();
            }
            throw mapUnavailable(e);
        }
        Jwt jwt = verify(tokens.accessToken());
        Optional<Profile> profile = profiles.findById(UUID.fromString(jwt.getSubject()));
        UUID sessionId = ProfileJwtConverter.sessionId(jwt);
        boolean sessionRevoked = (sessionId != null && revoked.isRevoked(sessionId))
                || profile.map(p -> ProfileJwtConverter.issuedBeforeCredentialChange(p, jwt.getIssuedAt(), sessionId)).orElse(false);
        if (profile.isEmpty() || !profile.get().active() || sessionRevoked) {
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            audit.record(new AuditService.Entry(profile.map(Profile::id).orElse(null), profile.map(Profile::role).orElse(null),
                    AuditAction.SESSION_REFRESH_FAILED, "session", String.valueOf(sessionId), null,
                    Map.of("reason", profile.isEmpty() ? "no_profile" : sessionRevoked ? "revoked" : "inactive"), ip));
            throw ApiException.unauthenticated();
        }
        return new Session(tokens, UserDto.of(profile.get()));
    }

    // ------------------------------------------------------------------ sign out

    /**
     * Ends the browser's session, both in this app and at the identity provider.
     * The access cookie is usually gone or expired after an idle hour (its Max-Age equals the token lifetime),
     * so the refresh cookie — which the browser always sends to /api/auth — is used to identify the session.
     * Exchanging it also invalidates that refresh token immediately (rotation). Safe to call with no cookies.
     */
    public void logout(String accessToken, String refreshToken, String ip) {
        String via = "access_token";
        String providerToken = accessToken;
        Jwt jwt = decodeQuietly(accessToken);
        if (jwt == null && refreshToken != null) {
            via = "refresh_token";
            try {
                rateLimiter.check("refresh-ip:" + ip, limits.refreshPerIp(), limits.refreshWindow());
                Tokens t = idp.refresh(refreshToken);
                providerToken = t.accessToken();
                jwt = decodeQuietly(providerToken);
            } catch (IdpException | ApiException e) {
                // already invalid, provider unreachable or rate-limited: nothing identifiable to revoke
            }
        }
        if (jwt == null) return;

        UUID userId;
        try {
            userId = UUID.fromString(jwt.getSubject());
        } catch (IllegalArgumentException e) {
            return;
        }
        UUID sessionId = ProfileJwtConverter.sessionId(jwt);
        Optional<Profile> p = profiles.findById(userId);
        if (sessionId != null && p.isPresent()) {
            // Kept for the whole session lifetime, so the session stays refused even if the provider never
            // learns about this sign-out (the app's refresh path checks this table).
            revoked.revoke(sessionId, userId, revocationExpiry());
        }
        endLiveViews(userId, "LOGOUT");
        boolean providerSignedOut = idp.signOut(providerToken, SignOutScope.LOCAL);
        if (!providerSignedOut) {
            log.warn("Identity provider did not confirm sign-out of session {}; it remains revoked in this app", sessionId);
        }
        audit.record(new AuditService.Entry(userId, p.map(Profile::role).orElse(null), AuditAction.LOGOUT, "session",
                String.valueOf(sessionId), null, Map.of("providerSignOut", providerSignedOut, "via", via), ip));
    }

    // ------------------------------------------------------------------ password

    public Session changePassword(LiveViewPrincipal user, String current, String next, String ip) {
        rateLimiter.check("password-user:" + user.id(), limits.passwordChangePerUser(), limits.passwordChangeWindow());

        Map<String, String> problems = PasswordPolicy.check(current, next);
        if (!problems.isEmpty()) throw ApiException.validation(problems);

        // Re-authenticate with the current password before changing anything.
        Tokens verification;
        try {
            verification = idp.signInWithPassword(user.email(), current);
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.INVALID_CREDENTIALS) {
                audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.PASSWORD_CHANGE_FAILED, "profile",
                        user.id().toString(), null, Map.of("reason", "wrong_current_password"), ip));
                throw ApiException.validation("currentPassword", "Current password is incorrect.");
            }
            throw mapUnavailable(e);
        }
        Jwt verificationJwt = verify(verification.accessToken());
        idp.signOut(verification.accessToken(), SignOutScope.LOCAL);
        // Never change a password unless the provider proved it is this user (guards against email drift).
        requireSameUser(verificationJwt, user, ip, "reauthentication");

        try {
            idp.setPassword(user.id(), next);
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.WEAK_PASSWORD) {
                throw ApiException.validation("newPassword", "This password is not allowed. Please choose a stronger one.");
            }
            throw mapUnavailable(e);
        }

        // The password is now changed at the provider. Cut off older sessions straight away, before anything
        // else can fail: every token issued up to the re-authentication is rejected (no session exempt yet),
        // the first-login flag is cleared, and the current session is revoked by id.
        profiles.completePasswordChange(user.id(), verificationJwt.getIssuedAt(), null);
        if (user.sessionId() != null) revoked.revoke(user.sessionId(), user.id(), revocationExpiry());
        endLiveViews(user.id(), "PASSWORD_CHANGED");

        // New session with the new password; its own issue time becomes the final cut-off.
        Tokens fresh;
        try {
            fresh = idp.signInWithPassword(user.email(), next);
        } catch (IdpException e) {
            audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.PASSWORD_CHANGED, "profile",
                    user.id().toString(), null, Map.of("firstLogin", user.mustChangePassword(), "newSession", false), ip));
            throw new ApiException(ErrorCode.SERVICE_UNAVAILABLE,
                    "Your password was changed. Please sign in again with your new password.", null, null);
        }
        Jwt freshJwt = verify(fresh.accessToken());
        requireSameUser(freshJwt, user, ip, "new_session");
        profiles.completePasswordChange(user.id(), freshJwt.getIssuedAt(), ProfileJwtConverter.sessionId(freshJwt));
        boolean othersSignedOut = idp.signOut(fresh.accessToken(), SignOutScope.OTHERS); // ends every other session's refresh token
        if (!othersSignedOut) {
            log.warn("Identity provider did not confirm sign-out of other sessions after a password change (user {})", user.id());
        }

        audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.PASSWORD_CHANGED, "profile",
                user.id().toString(), null, Map.of("firstLogin", user.mustChangePassword(), "othersSignedOut", othersSignedOut), ip));
        Profile updated = profiles.findById(user.id()).orElseThrow(ApiException::unauthenticated);
        return new Session(fresh, UserDto.of(updated));
    }

    private void requireSameUser(Jwt jwt, LiveViewPrincipal user, String ip, String step) {
        if (user.id().toString().equals(jwt.getSubject())) return;
        audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.PASSWORD_CHANGE_FAILED, "profile",
                user.id().toString(), null, Map.of("reason", "identity_mismatch", "step", step), ip));
        log.error("Password change aborted: identity provider returned a different account at step {} (user {})", step, user.id());
        throw ApiException.unavailable();
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Ends the user's live-view sessions (database revoke, then a disconnect of the media sessions). A failure here must not
     * block signing out or changing the password, which have already taken effect, but it is logged as an error: until the
     * stream sessions expire (30 minutes at most) their tokens could still start a picture.
     */
    private void endLiveViews(UUID userId, String reason) {
        try {
            streams.revokeUser(userId, reason);
        } catch (RuntimeException e) {
            log.error("Live-view sessions of user {} could not be revoked after {} ({})", userId, reason, e.getClass().getSimpleName());
        }
    }

    /** How long a revoked session id is remembered: the longest a session can live (refresh-cookie lifetime). */
    private Instant revocationExpiry() {
        return clock.instant().plus(sessionLifetime);
    }

    /** Fully verified token, or null if missing, expired, malformed or not genuine. */
    private Jwt decodeQuietly(String accessToken) {
        if (accessToken == null) return null;
        try {
            return jwtDecoder.decode(accessToken);
        } catch (JwtException e) {
            return null;
        }
    }

    private Jwt verify(String accessToken) {
        try {
            return jwtDecoder.decode(accessToken);
        } catch (JwtException e) {
            throw ApiException.unavailable(); // the identity provider returned a token we cannot verify
        }
    }

    private static ApiException mapUnavailable(IdpException e) {
        if (e.kind() == IdpException.Kind.RATE_LIMITED) return ApiException.rateLimited(60);
        return ApiException.unavailable();
    }
}
