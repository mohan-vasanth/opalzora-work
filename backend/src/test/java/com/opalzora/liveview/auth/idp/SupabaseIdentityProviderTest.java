package com.opalzora.liveview.auth.idp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.opalzora.liveview.config.AppProperties;
import com.opalzora.liveview.support.FakeSupabaseAuth;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * R3 / F-06 — a rejected API key or wrong project URL is a configuration problem, not a wrong password
 * and not an expired session. Runs against the local Supabase Auth stand-in (no network, no Supabase).
 */
class SupabaseIdentityProviderTest {

    private static final FakeSupabaseAuth AUTH = FakeSupabaseAuth.shared();

    @BeforeEach
    void reset() {
        AUTH.reset();
    }

    private static SupabaseIdentityProvider provider(String baseUrl, String publishableKey, String secretKey) {
        AppProperties.Supabase s = new AppProperties.Supabase(baseUrl, publishableKey, secretKey,
                AppProperties.JwtVerification.JWKS, null, Duration.ofSeconds(5));
        return new SupabaseIdentityProvider(new AppProperties(s, null, null, null, null));
    }

    private static SupabaseIdentityProvider correctlyConfigured() {
        return provider(AUTH.baseUrl(), FakeSupabaseAuth.PUBLISHABLE_KEY, FakeSupabaseAuth.SECRET_KEY);
    }

    private static IdpException.Kind kindOf(Runnable call) {
        IdpException e = catchThrowableOfType(IdpException.class, call::run);
        assertThat(e).as("expected an IdpException").isNotNull();
        return e.kind();
    }

    @Test
    void wrongPasswordIsInvalidCredentials() {
        assertThat(kindOf(() -> correctlyConfigured().signInWithPassword("customer.a@opalzora.test", "Wrong-Passw0rd-1")))
                .isEqualTo(IdpException.Kind.INVALID_CREDENTIALS);
    }

    @Test
    void unknownRefreshTokenIsAnInvalidSession() {
        assertThat(kindOf(() -> correctlyConfigured().refresh("no-such-refresh-token")))
                .isEqualTo(IdpException.Kind.INVALID_SESSION);
    }

    @Test
    void rejectedApiKeyOnSignInIsAConfigurationProblem_notAWrongPassword() {
        SupabaseIdentityProvider wrongKey = provider(AUTH.baseUrl(), "sb_publishable_rotated_or_wrong", FakeSupabaseAuth.SECRET_KEY);
        assertThat(kindOf(() -> wrongKey.signInWithPassword("customer.a@opalzora.test", FakeSupabaseAuth.DEFAULT_PASSWORD)))
                .isEqualTo(IdpException.Kind.UNAVAILABLE);
    }

    @Test
    void rejectedApiKeyOnRefreshIsAConfigurationProblem_notAnExpiredSession() {
        SupabaseIdentityProvider wrongKey = provider(AUTH.baseUrl(), "sb_publishable_rotated_or_wrong", FakeSupabaseAuth.SECRET_KEY);
        assertThat(kindOf(() -> wrongKey.refresh("any-refresh-token"))).isEqualTo(IdpException.Kind.UNAVAILABLE);
    }

    @Test
    void wrongProjectUrlIsAConfigurationProblem() {
        SupabaseIdentityProvider wrongUrl = provider(AUTH.baseUrl() + "/not-the-project", FakeSupabaseAuth.PUBLISHABLE_KEY, FakeSupabaseAuth.SECRET_KEY);
        assertThat(kindOf(() -> wrongUrl.signInWithPassword("customer.a@opalzora.test", FakeSupabaseAuth.DEFAULT_PASSWORD)))
                .isEqualTo(IdpException.Kind.UNAVAILABLE);
    }

    @Test
    void rejectedSecretKeyOnPasswordUpdateIsAConfigurationProblem() {
        SupabaseIdentityProvider wrongSecret = provider(AUTH.baseUrl(), FakeSupabaseAuth.PUBLISHABLE_KEY, "sb_secret_wrong");
        assertThat(kindOf(() -> wrongSecret.setPassword(FakeSupabaseAuth.CUSTOMER_A, "Brand-New-2027"))).isEqualTo(IdpException.Kind.UNAVAILABLE);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.CUSTOMER_A)).isEqualTo(FakeSupabaseAuth.DEFAULT_PASSWORD);
    }
}
