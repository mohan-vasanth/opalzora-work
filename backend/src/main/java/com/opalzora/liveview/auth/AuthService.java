package com.opalzora.liveview.auth;

import com.opalzora.liveview.audit.AuditAction;
import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.auth.AuthDtos.AccountSetupRequest;
import com.opalzora.liveview.auth.AuthDtos.UserDto;
import com.opalzora.liveview.auth.idp.IdentityProvider;
import com.opalzora.liveview.auth.idp.IdentityProvider.SignOutScope;
import com.opalzora.liveview.auth.idp.IdentityProvider.Tokens;
import com.opalzora.liveview.auth.idp.IdpException;
import com.opalzora.liveview.camera.stream.StreamRevocationService;
import com.opalzora.liveview.common.ApiException;
import com.opalzora.liveview.common.ErrorCode;
import com.opalzora.liveview.config.AppProperties;
import com.opalzora.liveview.profile.Profile;
import com.opalzora.liveview.profile.ProfileRepository;
import com.opalzora.liveview.profile.Role;
import com.opalzora.liveview.security.AccountSetupSessions;
import com.opalzora.liveview.security.LiveViewPrincipal;
import com.opalzora.liveview.security.ProfileJwtConverter;
import com.opalzora.liveview.security.RateLimiter;
import com.opalzora.liveview.security.RevokedSessionRepository;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthService.class);

    /** Result of a successful sign-in / refresh / password change: new tokens for the cookies and the user. */
    public record Session(Tokens tokens, UserDto user) {}

    private record VerifiedSignIn(Tokens tokens, Jwt jwt) {}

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
    private final TransactionTemplate setupTransaction;
    private final BCryptPasswordEncoder passwordVerifier = new BCryptPasswordEncoder();

    public AuthService(IdentityProvider idp, JwtDecoder jwtDecoder, ProfileRepository profiles, RevokedSessionRepository revoked,
                       StreamRevocationService streams, AuditService audit, RateLimiter rateLimiter, AppProperties props,
                       Clock clock, PlatformTransactionManager transactions) {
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
        this.setupTransaction = new TransactionTemplate(transactions);
        this.setupTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    // ------------------------------------------------------------------ sign in

    public Session login(String rawIdentifier, String password, String ip) {
        String identifier = rawIdentifier.strip().toLowerCase(Locale.ROOT);
        rateLimiter.check("login-ip:" + ip, limits.loginPerIp(), limits.loginWindow());
        boolean usernameLogin = !identifier.contains("@");
        Optional<Profile> target = usernameLogin ? profiles.findByUsername(identifier) : profiles.findByEmail(identifier);
        String accountKey = target.map(Profile::email).orElse(identifier);
        // Per account *and* address: failures from one address cannot lock the real user out elsewhere.
        rateLimiter.check("login-email-ip:" + accountKey + "|" + ip, limits.loginPerEmail(), limits.loginWindow());
        // Account-wide ceiling: guessing spread over many addresses is still stopped.
        rateLimiter.check("login-email:" + accountKey, limits.loginPerEmailGlobal(), limits.loginWindow());

        if (!usernameLogin && target.isPresent()) {
            Profile profile = target.get();
            if (profile.mustCompleteAccountSetup()) return loginForSetup(profile, password, ip);
            if (profile.username() != null) throw failedLogin(identifier, ip, "invalid_credentials");
        }

        // Use the same provider grant for unknown usernames. A token from this address is never accepted.
        String email = usernameLogin ? target.map(Profile::email).orElse("unmapped-login@invalid.invalid") : identifier;

        Tokens tokens;
        try {
            tokens = idp.signInWithPassword(email, password);
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.INVALID_CREDENTIALS) {
                throw failedLogin(identifier, ip, "invalid_credentials");
            }
            throw mapUnavailable(e);
        }

        Jwt jwt = verify(tokens.accessToken());
        if (usernameLogin && target.filter(p -> p.id().toString().equals(jwt.getSubject())).isEmpty()) {
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            throw failedLogin(identifier, ip, "invalid_credentials");
        }
        Optional<Profile> profile = profiles.findById(UUID.fromString(jwt.getSubject()));
        if (profile.isEmpty() || !profile.get().active()) {
            // Same answer as a wrong password: never reveal that the account exists but is disabled.
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            throw failedLogin(identifier, ip, profile.isEmpty() ? "no_profile" : "inactive");
        }

        Profile p = profile.get();
        if (p.mustCompleteAccountSetup() || !Objects.equals(p.username(), usernameLogin ? identifier : null)
                || (usernameLogin && p.role() != Role.CUSTOMER)) {
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            throw failedLogin(identifier, ip, "invalid_credentials");
        }
        audit.record(new AuditService.Entry(p.id(), p.role(), AuditAction.LOGIN_SUCCEEDED, "session",
                String.valueOf(ProfileJwtConverter.sessionId(jwt)), null, Map.of(), ip));
        return new Session(tokens, UserDto.of(p));
    }

    private Session loginForSetup(Profile profile, String password, String ip) {
        String verifier = profile.temporaryPasswordVerifier();
        if (!profile.active() || verifier == null || password.getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES
                || !passwordVerifier.matches(password, verifier)) {
            throw failedLogin(profile.email(), ip, "invalid_credentials");
        }

        String token = AccountSetupSessions.newToken();
        Duration lifetime = AccountSetupSessions.LIFETIME;
        if (!profiles.startSetupSession(profile.id(), verifier, AccountSetupSessions.digest(token), clock.instant().plus(lifetime))) {
            throw failedLogin(profile.email(), ip, "invalid_credentials");
        }
        audit.record(new AuditService.Entry(profile.id(), profile.role(), AuditAction.LOGIN_SUCCEEDED, "profile",
                profile.id().toString(), null, Map.of("accountSetup", true), ip));
        return new Session(new Tokens(token, null, lifetime.toSeconds()), UserDto.of(profile));
    }

    private ApiException failedLogin(String identifier, String ip, String reason) {
        Map<String, String> details = identifier.contains("@")
                ? Map.of("email", identifier, "reason", reason) : Map.of("reason", reason);
        audit.record(new AuditService.Entry(null, null, AuditAction.LOGIN_FAILED, "session", null, null,
                details, ip));
        return ApiException.invalidCredentials();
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
        if (profile.isEmpty() || !profile.get().active() || profile.get().mustCompleteAccountSetup() || sessionRevoked) {
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            String reason = profile.isEmpty() ? "no_profile" : sessionRevoked ? "revoked"
                    : profile.get().mustCompleteAccountSetup() ? "pending_setup" : "inactive";
            audit.record(new AuditService.Entry(profile.map(Profile::id).orElse(null), profile.map(Profile::role).orElse(null),
                    AuditAction.SESSION_REFRESH_FAILED, "session", String.valueOf(sessionId), null,
                    Map.of("reason", reason), ip));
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
        if (AccountSetupSessions.isSetupToken(accessToken)) {
            byte[] digest = AccountSetupSessions.digest(accessToken);
            if (digest != null) profiles.endSetupSession(digest).ifPresent(userId -> audit.record(new AuditService.Entry(
                    userId, Role.CUSTOMER, AuditAction.LOGOUT, "profile", userId.toString(), null, Map.of("accountSetup", true), ip)));
            return;
        }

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

    public Session completeAccountSetup(LiveViewPrincipal user, String setupToken, AccountSetupRequest request, String ip) {
        if (!user.mustCompleteAccountSetup()) throw ApiException.conflict(null, "This account does not require first-time setup.");
        byte[] setupDigest = AccountSetupSessions.digest(setupToken);
        if (setupDigest == null) throw ApiException.unauthenticated();
        rateLimiter.check("password-user:" + user.id(), limits.passwordChangePerUser(), limits.passwordChangeWindow());

        String username = request.username().strip().toLowerCase(Locale.ROOT);
        String next = request.newPassword();
        Map<String, String> problems = PasswordPolicy.check(null, next);
        if (!username.matches(AuthDtos.USERNAME_FORMAT)) problems.put("username", AuthDtos.USERNAME_GUIDANCE);
        if (!Objects.equals(next, request.confirmNewPassword())) {
            problems.put("confirmNewPassword", "Passwords do not match.");
        }
        if (!problems.isEmpty()) throw ApiException.validation(problems);

        // Commit the reservation first. A password update can succeed remotely even if its reply or
        // our next database commit is lost. Any retry must prove it is using the same choice.
        String verifier;
        try {
            verifier = setupTransaction.execute(status -> reserveAccountSetup(user.id(), setupDigest, username, next));
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("username", "This username is already taken.");
        } catch (DataAccessException | TransactionException e) {
            throw setupUnavailable(user.id(), e);
        }

        // No session is sent to the browser until the transaction that activates it has committed.
        AtomicReference<Tokens> fresh = new AtomicReference<>();
        Optional<Session> result;
        boolean committed = false;
        try {
            result = setupTransaction.execute(status -> finishAccountSetup(user, setupDigest, username, next, verifier, ip, fresh));
            committed = true;
        } catch (DataAccessException | TransactionException e) {
            throw setupUnavailable(user.id(), e);
        } finally {
            if (!committed && fresh.get() != null) idp.signOut(fresh.get().accessToken(), SignOutScope.LOCAL);
        }

        Session session = result.orElseThrow(() ->
                ApiException.validation("newPassword", "This password is not allowed. Please choose a stronger one."));
        endLiveViews(user.id(), "PASSWORD_CHANGED");
        audit.record(new AuditService.Entry(user.id(), user.role(), AuditAction.PASSWORD_CHANGED, "profile",
                user.id().toString(), null, Map.of("firstLogin", true, "accountSetup", true), ip));
        return session;
    }

    private String reserveAccountSetup(UUID userId, byte[] setupDigest, String username, String password) {
        Profile profile = lockPendingSetup(userId, setupDigest);
        String verifier = profile.setupPasswordVerifier();
        if (verifier != null) {
            if (!username.equals(profile.username())) {
                throw ApiException.conflict("username", "Use the username from your previous setup attempt.");
            }
            if (!passwordVerifier.matches(password, verifier)) {
                throw ApiException.validation("newPassword", "Use the password from your previous setup attempt.");
            }
            return verifier;
        }

        if (passwordVerifier.matches(password, profile.temporaryPasswordVerifier())) {
            throw ApiException.validation("newPassword", "Choose a password different from your temporary password.");
        }
        verifier = passwordVerifier.encode(password);
        if (!profiles.reserveAccountSetup(userId, username, verifier)) throw ApiException.unavailable();
        return verifier;
    }

    private Optional<Session> finishAccountSetup(LiveViewPrincipal user, byte[] setupDigest, String username, String password,
                                                 String verifier, String ip, AtomicReference<Tokens> fresh) {
        Profile profile = lockPendingSetup(user.id(), setupDigest);
        if (!username.equals(profile.username()) || !Objects.equals(verifier, profile.setupPasswordVerifier())) {
            throw ApiException.conflict(null, "Your setup changed. Submit the form again.");
        }

        // A successful grant after reservation also covers the case where a prior update succeeded
        // but the profile did not commit. The reservation already proved this differs from the old credential.
        Optional<VerifiedSignIn> signedIn = signInForSetup(profile, user, password, ip);
        if (signedIn.isEmpty()) {
            try {
                idp.setPassword(user.id(), password);
            } catch (IdpException e) {
                if (e.kind() != IdpException.Kind.WEAK_PASSWORD) throw mapUnavailable(e);
                // The provider definitively rejected this candidate. Commit the reservation release.
                if (!profiles.clearAccountSetupReservation(user.id(), username)) throw ApiException.unavailable();
                return Optional.empty();
            }
            signedIn = signInForSetup(profile, user, password, ip);
        }
        VerifiedSignIn verified = signedIn.orElseThrow(ApiException::unavailable);
        fresh.set(verified.tokens());
        UUID sessionId = ProfileJwtConverter.sessionId(verified.jwt());
        Instant issuedAt = verified.jwt().getIssuedAt();
        if (sessionId == null || issuedAt == null || !idp.signOut(verified.tokens().accessToken(), SignOutScope.OTHERS)) {
            throw ApiException.unavailable();
        }
        // Bootstrap used only the app's setup cookie. Keep the provider-token cutoff at the start of the
        // proof's timestamp so a genuine username sign-in can also work immediately after activation.
        if (!profiles.completeAccountSetup(user.id(), username, issuedAt.minusMillis(1))) throw ApiException.unavailable();
        Profile updated = profiles.findById(user.id()).orElseThrow(ApiException::unavailable);
        return Optional.of(new Session(verified.tokens(), UserDto.of(updated)));
    }

    private Profile lockPendingSetup(UUID userId, byte[] setupDigest) {
        return profiles.lockSetupSession(userId, setupDigest, clock.instant()).orElseThrow(ApiException::unauthenticated);
    }

    private Optional<VerifiedSignIn> signInForSetup(Profile profile, LiveViewPrincipal user, String password, String ip) {
        Tokens tokens;
        try {
            tokens = idp.signInWithPassword(profile.email(), password);
        } catch (IdpException e) {
            if (e.kind() == IdpException.Kind.INVALID_CREDENTIALS) return Optional.empty();
            throw mapUnavailable(e);
        }
        try {
            Jwt jwt = verify(tokens.accessToken());
            requireSameUser(jwt, user, ip, "account_setup");
            return Optional.of(new VerifiedSignIn(tokens, jwt));
        } catch (RuntimeException e) {
            idp.signOut(tokens.accessToken(), SignOutScope.LOCAL);
            throw e;
        }
    }

    private static ApiException setupUnavailable(UUID userId, RuntimeException e) {
        log.error("First-time setup could not be stored for user {} ({})", userId, e.getClass().getSimpleName());
        return ApiException.unavailable();
    }

    public Session changePassword(LiveViewPrincipal user, String current, String next, String ip) {
        if (user.mustCompleteAccountSetup()) throw new ApiException(ErrorCode.PASSWORD_CHANGE_REQUIRED);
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
