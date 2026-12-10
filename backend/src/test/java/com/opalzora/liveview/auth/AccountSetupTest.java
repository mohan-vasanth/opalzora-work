package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.opalzora.liveview.audit.AuditService;
import com.opalzora.liveview.auth.AuthDtos.AccountSetupRequest;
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
import com.opalzora.liveview.security.PasswordChangeRequiredFilter;
import com.opalzora.liveview.security.ProfileJwtConverter;
import com.opalzora.liveview.security.RateLimiter;
import com.opalzora.liveview.security.RevokedSessionRepository;
import com.opalzora.liveview.security.SecurityErrorWriter;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.TransactionSystemException;
import org.springframework.transaction.support.SimpleTransactionStatus;
import tools.jackson.databind.json.JsonMapper;

/** Exercises the authentication service with a local, in-memory provider and profile boundary. */
class AccountSetupTest {
    private static final UUID ID = UUID.fromString("a31909e1-58d7-49a5-a920-7b114ed7c031");
    private static final String EMAIL = "new-customer@example.test";
    private static final String USERNAME = "opal.customer";
    private static final String TEMPORARY = "Temporary_test_56";
    private static final String PERMANENT = "Permanent_test_78";
    private static final String IP = "192.0.2.1";
    private static final Instant NOW = Instant.parse("2026-12-10T10:00:00Z");
    private static final String TEMPORARY_VERIFIER = new BCryptPasswordEncoder(4).encode(TEMPORARY);
    private static final String INITIAL_PROVIDER_PASSWORD = "Not_Shared_12980";

    enum Failure {
        RESERVATION_WRITE, RESERVATION_ROLLBACK, RESERVATION_ACK_LOST,
        PROVIDER_CHECK, PROVIDER_WRITE, PROVIDER_ACK_LOST, PROVIDER_PROOF, PROVIDER_TOKEN,
        OTHER_SESSIONS, ACTIVATION_WRITE, ACTIVATION_READ, ACTIVATION_ROLLBACK, ACTIVATION_ACK_LOST
    }

    private record SetupCookie(byte[] digest, Instant expiresAt) {
        boolean accepts(byte[] presented, Instant now) {
            return Arrays.equals(digest, presented) && now.isBefore(expiresAt);
        }
    }

    private record DatabaseSnapshot(Profile profile, SetupCookie setupCookie) {}

    private final ProfileRepository profiles = mock(ProfileRepository.class);
    private final IdentityProvider provider = mock(IdentityProvider.class);
    private final JwtDecoder decoder = mock(JwtDecoder.class);
    private final RevokedSessionRepository revoked = mock(RevokedSessionRepository.class);
    private final Clock clock = mock(Clock.class);
    private final AccountSetupSessions setupSessions = new AccountSetupSessions(profiles, clock);
    private final Map<String, Jwt> issuedTokens = new HashMap<>();
    private Profile profile = profile(null, null, true, null, null);
    private SetupCookie setupCookie;
    private Instant now = NOW;
    private String providerPassword = INITIAL_PROVIDER_PASSWORD;
    private UUID providerSubject = ID;
    private Failure failure;
    private AuthService auth;

    @BeforeEach
    void setup() {
        when(clock.instant()).thenAnswer(call -> now);
        when(profiles.findById(ID)).thenAnswer(call -> {
            if (!profile.mustCompleteAccountSetup() && failOnceAt(Failure.ACTIVATION_READ)) throw databaseFailure();
            return Optional.of(profile);
        });
        when(profiles.findByEmail(EMAIL)).thenAnswer(call -> Optional.of(profile));
        when(profiles.startSetupSession(eq(ID), anyString(), any(byte[].class), any(Instant.class))).thenAnswer(call -> {
            if (!profile.mustCompleteAccountSetup() || !Objects.equals(profile.temporaryPasswordVerifier(), call.getArgument(1))) {
                return false;
            }
            setupCookie = new SetupCookie(call.getArgument(2), call.getArgument(3));
            return true;
        });
        when(profiles.findSetupSession(any(byte[].class), any(Instant.class))).thenAnswer(call ->
                findSetupProfile(call.getArgument(0), call.getArgument(1)));
        when(profiles.lockSetupSession(eq(ID), any(byte[].class), any(Instant.class))).thenAnswer(call ->
                findSetupProfile(call.getArgument(1), call.getArgument(2)));
        when(profiles.endSetupSession(any(byte[].class))).thenAnswer(call -> {
            if (setupCookie == null || !Arrays.equals(setupCookie.digest(), call.getArgument(0))) return Optional.empty();
            setupCookie = null;
            return Optional.of(ID);
        });
        when(profiles.findByUsername(anyString())).thenAnswer(call -> Optional.of(profile)
                .filter(p -> !p.mustCompleteAccountSetup() && Objects.equals(p.username(), call.getArgument(0))));
        when(profiles.reserveAccountSetup(eq(ID), eq(USERNAME), anyString())).thenAnswer(call -> {
            if (failOnceAt(Failure.RESERVATION_WRITE)) throw databaseFailure();
            profile = profile(call.getArgument(1), call.getArgument(2), true, null, null);
            return true;
        });
        when(profiles.clearAccountSetupReservation(ID, USERNAME)).thenAnswer(call -> {
            profile = profile(null, null, true, null, null);
            return true;
        });
        when(profiles.completeAccountSetup(eq(ID), eq(USERNAME), any(Instant.class))).thenAnswer(call -> {
            if (failOnceAt(Failure.ACTIVATION_WRITE)) throw databaseFailure();
            profile = profile(USERNAME, null, false, call.getArgument(2), null);
            setupCookie = null;
            return true;
        });
        when(provider.signInWithPassword(anyString(), anyString())).thenAnswer(call -> {
            if (failOnceAt(Failure.PROVIDER_CHECK)) throw providerFailure();
            if (!EMAIL.equals(call.getArgument(0)) || !providerPassword.equals(call.getArgument(1))) {
                throw new IdpException(IdpException.Kind.INVALID_CREDENTIALS, null);
            }
            if (failOnceAt(Failure.PROVIDER_PROOF)) throw providerFailure();
            String token = "local-access-" + issuedTokens.size();
            Jwt jwt = Jwt.withTokenValue(token).header("alg", "RS256").subject(providerSubject.toString())
                    .issuedAt(NOW).expiresAt(NOW.plusSeconds(3600)).claim("session_id", UUID.randomUUID().toString()).build();
            issuedTokens.put(token, jwt);
            return new Tokens(token, "local-refresh-" + issuedTokens.size(), 3600);
        });
        when(decoder.decode(anyString())).thenAnswer(call -> {
            if (failOnceAt(Failure.PROVIDER_TOKEN)) throw new BadJwtException("Invalid test token");
            return issuedTokens.get(call.getArgument(0));
        });
        when(provider.signOut(anyString(), any())).thenAnswer(call ->
                call.getArgument(1) != SignOutScope.OTHERS || !failOnceAt(Failure.OTHER_SESSIONS));
        doAnswer(call -> {
            if (failOnceAt(Failure.PROVIDER_WRITE)) throw providerFailure();
            providerPassword = call.getArgument(1);
            if (failOnceAt(Failure.PROVIDER_ACK_LOST)) throw providerFailure();
            return null;
        }).when(provider).setPassword(eq(ID), anyString());

        Duration window = Duration.ofMinutes(15);
        AppProperties properties = new AppProperties(null, new AppProperties.Cookies(false, window), null,
                new AppProperties.RateLimits(100, 100, 100, window, 100, window, 100, window), null);
        auth = new AuthService(provider, decoder, profiles, revoked, mock(StreamRevocationService.class),
                mock(AuditService.class), mock(RateLimiter.class), properties, clock, transactions());
    }

    private PlatformTransactionManager transactions() {
        PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
        Map<TransactionStatus, DatabaseSnapshot> snapshots = new HashMap<>();
        when(transactions.getTransaction(any())).thenAnswer(call -> {
            var status = new SimpleTransactionStatus();
            snapshots.put(status, new DatabaseSnapshot(profile, setupCookie));
            return status;
        });
        doAnswer(call -> {
            restore(snapshots.remove(call.getArgument(0)));
            return null;
        }).when(transactions).rollback(any());
        doAnswer(call -> {
            DatabaseSnapshot before = snapshots.remove(call.getArgument(0));
            boolean reservation = before.profile().username() == null && profile.username() != null;
            boolean activation = before.profile().mustCompleteAccountSetup() && !profile.mustCompleteAccountSetup();
            if ((reservation && failOnceAt(Failure.RESERVATION_ROLLBACK)) || (activation && failOnceAt(Failure.ACTIVATION_ROLLBACK))) {
                restore(before);
                throw new TransactionSystemException("Local test commit rolled back");
            }
            if ((reservation && failOnceAt(Failure.RESERVATION_ACK_LOST)) || (activation && failOnceAt(Failure.ACTIVATION_ACK_LOST))) {
                throw new TransactionSystemException("Local test commit acknowledged late");
            }
            return null;
        }).when(transactions).commit(any());
        return transactions;
    }

    private void restore(DatabaseSnapshot before) {
        profile = before.profile();
        setupCookie = before.setupCookie();
    }

    private Optional<Profile> findSetupProfile(byte[] digest, Instant at) {
        return setupCookie != null && setupCookie.accepts(digest, at) && profile.mustCompleteAccountSetup()
                ? Optional.of(profile) : Optional.empty();
    }

    private boolean failOnceAt(Failure boundary) {
        if (failure != boundary) return false;
        failure = null;
        return true;
    }

    private static DataAccessResourceFailureException databaseFailure() {
        return new DataAccessResourceFailureException("Local test database failure");
    }

    private static IdpException providerFailure() {
        return new IdpException(IdpException.Kind.UNAVAILABLE, "Local test provider failure");
    }

    @Test
    void completesSetupThenAuthenticatesUsingUsernameAndRejectsTemporaryPassword() {
        AuthService.Session initialSession = auth.login(EMAIL, TEMPORARY, IP);
        assertThat(initialSession.user().mustCompleteAccountSetup()).isTrue();
        assertThat(initialSession.user().username()).isNull();
        assertThat(initialSession.tokens().refreshToken()).isNull();
        verify(provider, never()).signInWithPassword(anyString(), anyString());

        AuthService.Session completed = complete(initialSession, request(PERMANENT));
        assertThat(completed.user().username()).isEqualTo(USERNAME);
        assertThat(completed.user().mustCompleteAccountSetup()).isFalse();
        assertThat(completed.user().mustChangePassword()).isFalse();
        assertThat(profile.setupPasswordVerifier()).isNull();
        assertThat(profile.temporaryPasswordVerifier()).isNull();
        assertThat(setupCookie).isNull();
        assertThat(principal(completed).mustCompleteAccountSetup()).isFalse();
        assertThatThrownBy(() -> principal(initialSession)).isInstanceOf(InvalidBearerTokenException.class);

        assertThat(principal(auth.login(" Opal.Customer ", PERMANENT, IP)).id()).isEqualTo(ID);
        rejectsLogin(EMAIL, PERMANENT);
        rejectsLogin(EMAIL, TEMPORARY);
        verify(provider).setPassword(ID, PERMANENT);
        rejectsLogin(USERNAME, TEMPORARY);

        providerSubject = UUID.randomUUID();
        rejectsLogin(USERNAME, PERMANENT);
    }

    @Test
    void existingEmailBasedAccountsStillAuthenticate() {
        profile = profile(null, null, false, null, null);
        assertThat(auth.login(EMAIL, INITIAL_PROVIDER_PASSWORD, IP).user().role()).isEqualTo(Role.CUSTOMER);

        profile = new Profile(ID, "Local Admin", EMAIL, null, Role.ADMIN, true, false, false, null, null, null, null);
        assertThat(auth.login(EMAIL, INITIAL_PROVIDER_PASSWORD, IP).user().role()).isEqualTo(Role.ADMIN);
        verify(profiles, never()).findByUsername(anyString());
    }

    @Test
    void rejectsDuplicateUsernameBeforeUpdatingProvider() {
        AuthService.Session session = auth.login(EMAIL, TEMPORARY, IP);
        when(profiles.reserveAccountSetup(eq(ID), eq(USERNAME), anyString()))
                .thenThrow(new DuplicateKeyException("local duplicate"));

        assertThatThrownBy(() -> complete(session, request(PERMANENT)))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.code()).isEqualTo(ErrorCode.CONFLICT);
                    assertThat(error.fieldErrors()).containsKey("username");
                });
        verify(provider, never()).setPassword(any(), anyString());
        assertThat(profile.mustCompleteAccountSetup()).isTrue();
    }

    @Test
    void validatesFormatPolicyConfirmationAndRejectsTemporaryPasswordReuse() {
        AuthService.Session session = auth.login(EMAIL, TEMPORARY, IP);
        AccountSetupRequest invalid = new AccountSetupRequest("x!", "weak", PERMANENT);
        assertThatThrownBy(() -> complete(session, invalid))
                .isInstanceOfSatisfying(ApiException.class, error ->
                        assertThat(error.fieldErrors()).containsKeys("username", "newPassword", "confirmNewPassword"));

        assertThatThrownBy(() -> complete(session, request(TEMPORARY)))
                .isInstanceOfSatisfying(ApiException.class, error -> {
                    assertThat(error.code()).isEqualTo(ErrorCode.VALIDATION_FAILED);
                    assertThat(error.fieldErrors()).containsKey("newPassword");
                });
        verify(profiles, never()).reserveAccountSetup(any(), anyString(), anyString());
        verify(provider, never()).setPassword(any(), anyString());
    }

    @ParameterizedTest
    @EnumSource(value = Failure.class, names = "ACTIVATION_ACK_LOST", mode = EnumSource.Mode.EXCLUDE)
    void retriesFromTemporaryLoginAfterAnInterruptedActivation(Failure boundary) {
        AuthService.Session first = auth.login(EMAIL, TEMPORARY, IP);
        failure = boundary;
        assertUnavailable(() -> complete(first, request(PERMANENT)));
        assertThat(profile.mustCompleteAccountSetup()).isTrue();
        assertThat(profile.temporaryPasswordVerifier()).isEqualTo(TEMPORARY_VERIFIER);
        rejectsLogin(USERNAME, PERMANENT);
        rejectsLogin(EMAIL, PERMANENT);
        if (boundary == Failure.RESERVATION_WRITE || boundary == Failure.RESERVATION_ROLLBACK || boundary == Failure.RESERVATION_ACK_LOST) {
            verify(provider, never()).setPassword(any(), anyString());
        }
        if (profile.username() != null) {
            assertThat(profile.setupPasswordVerifier()).isNotBlank().isNotEqualTo(PERMANENT);
        }
        if (boundary == Failure.PROVIDER_TOKEN || boundary == Failure.OTHER_SESSIONS || boundary == Failure.ACTIVATION_WRITE
                || boundary == Failure.ACTIVATION_READ || boundary == Failure.ACTIVATION_ROLLBACK) {
            verify(provider).signOut(anyString(), eq(SignOutScope.LOCAL));
        }

        AuthService.Session retry = auth.login(EMAIL, TEMPORARY, IP);
        assertThatThrownBy(() -> principal(first)).isInstanceOf(InvalidBearerTokenException.class);
        assertThat(complete(retry, request(PERMANENT)).user().username()).isEqualTo(USERNAME);
        verify(provider, times(boundary == Failure.PROVIDER_WRITE ? 2 : 1)).setPassword(ID, PERMANENT);
        rejectsLogin(EMAIL, TEMPORARY);
    }

    @Test
    void lostActivationCommitReplyLeavesUsernameSignInAvailableAndTemporarySignInClosed() {
        AuthService.Session first = auth.login(EMAIL, TEMPORARY, IP);
        failure = Failure.ACTIVATION_ACK_LOST;
        assertUnavailable(() -> complete(first, request(PERMANENT)));
        assertThat(profile.mustCompleteAccountSetup()).isFalse();
        assertThat(setupCookie).isNull();
        verify(provider).signOut(anyString(), eq(SignOutScope.LOCAL));
        rejectsLogin(EMAIL, TEMPORARY);
        rejectsLogin(EMAIL, PERMANENT);
        assertThat(principal(auth.login(USERNAME, PERMANENT, IP)).id()).isEqualTo(ID);
    }

    @Test
    void bindsAnInterruptedAttemptToTheOriginalUsernameAndPassword() {
        AuthService.Session first = auth.login(EMAIL, TEMPORARY, IP);
        failure = Failure.PROVIDER_ACK_LOST;
        assertUnavailable(() -> complete(first, request(PERMANENT)));

        AuthService.Session retry = auth.login(EMAIL, TEMPORARY, IP);
        assertThatThrownBy(() -> complete(retry, new AccountSetupRequest("different", PERMANENT, PERMANENT)))
                .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.fieldErrors()).containsKey("username"));
        assertThatThrownBy(() -> complete(retry, request("Different_password_91")))
                .isInstanceOfSatisfying(ApiException.class, error ->
                        assertThat(error.fieldErrors()).containsKey("newPassword"));
        assertThat(complete(retry, request(PERMANENT)).user().username()).isEqualTo(USERNAME);
        verify(provider).setPassword(ID, PERMANENT);
    }

    @Test
    void releasesTheReservationAfterAnExplicitProviderPasswordRejection() {
        AuthService.Session session = auth.login(EMAIL, TEMPORARY, IP);
        doThrow(new IdpException(IdpException.Kind.WEAK_PASSWORD, null)).when(provider).setPassword(ID, PERMANENT);
        assertThatThrownBy(() -> complete(session, request(PERMANENT)))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.fieldErrors()).containsKey("newPassword"));
        assertThat(profile.username()).isNull();
        assertThat(profile.setupPasswordVerifier()).isNull();
        assertThat(profile.temporaryPasswordVerifier()).isEqualTo(TEMPORARY_VERIFIER);
        assertThat(complete(session, request("Different_password_91")).user().username()).isEqualTo(USERNAME);
    }

    @Test
    void pendingSetupRejectsProviderAccessAndRefreshEvenAfterTheProviderPasswordChanges() {
        AuthService.Session first = auth.login(EMAIL, TEMPORARY, IP);
        failure = Failure.ACTIVATION_WRITE;
        assertUnavailable(() -> complete(first, request(PERMANENT)));

        Tokens providerSession = provider.signInWithPassword(EMAIL, PERMANENT);
        Jwt jwt = decoder.decode(providerSession.accessToken());
        assertThatThrownBy(() -> new ProfileJwtConverter(profiles, revoked).convert(jwt))
                .isInstanceOf(InvalidBearerTokenException.class);
        when(provider.refresh(providerSession.refreshToken())).thenReturn(providerSession);
        assertThatThrownBy(() -> auth.refresh(providerSession.refreshToken(), IP)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(ErrorCode.UNAUTHENTICATED));
    }

    @Test
    void setupSessionsExpireAndLogoutRevokesTheCurrentSession() {
        rejectsLogin(EMAIL, "é".repeat(37));
        AuthService.Session first = auth.login(EMAIL, TEMPORARY, IP);
        now = NOW.plus(AccountSetupSessions.LIFETIME);
        assertThatThrownBy(() -> principal(first)).isInstanceOf(InvalidBearerTokenException.class);

        AuthService.Session second = auth.login(EMAIL, TEMPORARY, IP);
        LiveViewPrincipal beforeLogout = principal(second);
        auth.logout(second.tokens().accessToken(), null, IP);
        assertThatThrownBy(() -> auth.completeAccountSetup(beforeLogout, second.tokens().accessToken(), request(PERMANENT), IP))
                .isInstanceOfSatisfying(ApiException.class, e -> assertThat(e.code()).isEqualTo(ErrorCode.UNAUTHENTICATED));
        verify(provider, never()).setPassword(any(), anyString());
    }

    @Test
    void rejectsDirectCustomerAndLegacyPasswordApiRequestsWhileSetupIsPending() throws Exception {
        AuthService.Session session = auth.login(EMAIL, TEMPORARY, IP);
        var authentication = setupSessions.authenticate(session.tokens().accessToken());
        assertThat(authentication.getAuthorities()).isEmpty();
        SecurityContextHolder.getContext().setAuthentication(authentication);
        try {
            var filter = new PasswordChangeRequiredFilter(new SecurityErrorWriter(JsonMapper.builder().build()));
            for (MockHttpServletRequest blocked : new MockHttpServletRequest[] {
                    new MockHttpServletRequest("GET", "/api/projects"),
                    new MockHttpServletRequest("PUT", "/api/auth/password")
            }) {
                var response = new MockHttpServletResponse();
                var chain = new MockFilterChain();
                filter.doFilter(blocked, response, chain);
                assertThat(response.getStatus()).isEqualTo(403);
                assertThat(response.getContentAsString()).contains("PASSWORD_CHANGE_REQUIRED");
                assertThat(chain.getRequest()).isNull();
            }

            var setup = new MockHttpServletRequest("PUT", "/api/auth/account-setup");
            var response = new MockHttpServletResponse();
            var chain = new MockFilterChain();
            filter.doFilter(setup, response, chain);
            assertThat(chain.getRequest()).isSameAs(setup);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    private LiveViewPrincipal principal(AuthService.Session session) {
        if (AccountSetupSessions.isSetupToken(session.tokens().accessToken())) {
            return setupSessions.authenticate(session.tokens().accessToken()).getPrincipal();
        }
        var converter = new ProfileJwtConverter(profiles, revoked);
        return (LiveViewPrincipal) converter.convert(decoder.decode(session.tokens().accessToken())).getPrincipal();
    }

    private AuthService.Session complete(AuthService.Session session, AccountSetupRequest request) {
        return auth.completeAccountSetup(principal(session), session.tokens().accessToken(), request, IP);
    }

    private void rejectsLogin(String identifier, String password) {
        assertThatThrownBy(() -> auth.login(identifier, password, IP)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(ErrorCode.INVALID_CREDENTIALS));
    }

    private static void assertUnavailable(Runnable call) {
        assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.code()).isEqualTo(ErrorCode.SERVICE_UNAVAILABLE));
    }

    private static AccountSetupRequest request(String password) {
        return new AccountSetupRequest(USERNAME, password, password);
    }

    private static Profile profile(String username, String verifier, boolean pending, Instant cutOff, UUID session) {
        return new Profile(ID, "Local Customer", EMAIL, username, Role.CUSTOMER, true, pending, pending,
                pending ? TEMPORARY_VERIFIER : null, verifier, cutOff, session);
    }
}
