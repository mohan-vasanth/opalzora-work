package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthFlowTest extends IntegrationTestBase {

    // ------------------------------------------------------------------ sign in

    @Test
    void customerLoginReturnsDatabaseProfileAndSetsHardenedCookies() {
        TestHttp h = http();
        TestHttp.Res r = h.login("customer.a@opalzora.test", PASSWORD);

        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.role")).isEqualTo("CUSTOMER");
        assertThat(r.at("data.fullName")).isEqualTo("Customer A (test)");
        assertThat(r.at("data.mustChangePassword")).isEqualTo(false);
        assertThat(r.raw()).doesNotContain("access_token", "refresh_token", "lv_at");

        String access = r.setCookie("lv_at");
        String refresh = r.setCookie("lv_rt");
        assertThat(access).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api;").contains("Max-Age=3600");
        assertThat(refresh).contains("HttpOnly", "Secure", "SameSite=Strict", "Path=/api/auth");
        assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(auditActions()).contains("LOGIN_SUCCEEDED");
    }

    @Test
    void adminLoginReturnsAdminRole() {
        TestHttp.Res r = http().login("admin@opalzora.test", PASSWORD);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.role")).isEqualTo("ADMIN");
    }

    @Test
    void emailIsCaseInsensitiveAndTrimmed() {
        assertThat(http().login("  Customer.A@Opalzora.TEST ", PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void wrongPasswordUnknownEmailInactiveAndNoProfileAllGetTheSameGenericAnswer() {
        TestHttp.Res wrongPassword = http().login("customer.a@opalzora.test", "Wrong-Passw0rd-1");
        TestHttp.Res unknownEmail = http().login("nobody@opalzora.test", PASSWORD);
        TestHttp.Res inactive = http().login("inactive@opalzora.test", PASSWORD);
        TestHttp.Res noProfile = http().login("noprofile@opalzora.test", PASSWORD);

        for (TestHttp.Res r : new TestHttp.Res[] {wrongPassword, unknownEmail, inactive, noProfile}) {
            assertThat(r.status()).isEqualTo(401);
            assertThat(r.code()).isEqualTo("INVALID_CREDENTIALS");
            assertThat(r.at("error.message")).isEqualTo("The email or password is incorrect.");
            assertThat(r.setCookie("lv_at")).isNull();
            assertThat(r.setCookie("lv_rt")).isNull();
        }
        // The session the identity provider opened for the inactive / profile-less account is closed again.
        assertThat(AUTH.calls().stream().filter(c -> c.startsWith("logout:local:")).count()).isEqualTo(2);
        assertThat(auditActions()).containsOnly("LOGIN_FAILED");
        assertThat(auditRows()).extracting(row -> (String) row.get("details"))
                .anyMatch(d -> d.contains("inactive"))
                .anyMatch(d -> d.contains("no_profile"))
                .noneMatch(d -> d.toLowerCase().contains("passw0rd"));
    }

    @Test
    void loginValidatesInput() {
        TestHttp.Res r = http().post("/api/auth/login", Map.of("email", "invalid@@example.test", "password", ""));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.at("error.fieldErrors.email")).isEqualTo("Enter a valid email address or username.");
        assertThat(r.at("error.fieldErrors.password")).isEqualTo("Enter your password.");
    }

    @Test
    void loginRequiresCsrfToken() {
        TestHttp h = http().withoutAutoCsrf();
        TestHttp.Res r = h.post("/api/auth/login", Map.of("email", "customer.a@opalzora.test", "password", PASSWORD));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("CSRF_INVALID");
        assertThat(AUTH.calls()).isEmpty(); // credentials never reached the identity provider
    }

    @Test
    void repeatedFailuresForOneEmailAreRateLimited() {
        TestHttp h = http();
        for (int i = 0; i < 5; i++) assertThat(h.login("customer.a@opalzora.test", "Wrong-" + i).status()).isEqualTo(401);
        TestHttp.Res limited = h.login("customer.a@opalzora.test", PASSWORD);
        assertThat(limited.status()).isEqualTo(429);
        assertThat(limited.code()).isEqualTo("RATE_LIMITED");
        assertThat(limited.headers().firstValue("Retry-After")).isPresent();
    }

    // ------------------------------------------------------------------ session

    @Test
    void meRequiresSignInAndReflectsTheDatabase() {
        TestHttp anonymous = http();
        assertThat(anonymous.get("/api/auth/me").status()).isEqualTo(401);
        assertThat(anonymous.get("/api/auth/me").code()).isEqualTo("UNAUTHENTICATED");

        TestHttp h = signedIn("customer.a@opalzora.test");
        assertThat(h.get("/api/auth/me").at("data.email")).isEqualTo("customer.a@opalzora.test");

        jdbc.sql("update liveview.profiles set full_name = 'Renamed (test)' where id = :id")
                .param("id", FakeSupabaseAuth.CUSTOMER_A).update();
        assertThat(h.get("/api/auth/me").at("data.fullName")).isEqualTo("Renamed (test)");
    }

    @Test
    void logoutClearsCookiesRevokesTheSessionAndOldTokensStopWorking() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        String stolenAccess = h.cookie("lv_at");
        String stolenRefresh = h.cookie("lv_rt");

        TestHttp.Res out = h.post("/api/auth/logout", null);
        assertThat(out.status()).isEqualTo(200);
        assertThat(out.setCookie("lv_at")).contains("Max-Age=0");
        assertThat(out.setCookie("lv_rt")).contains("Max-Age=0");
        assertThat(h.get("/api/auth/me").status()).isEqualTo(401);
        assertThat(AUTH.calls()).anyMatch(c -> c.startsWith("logout:local:"));

        // Replaying the old cookies after sign-out is rejected immediately (not only after expiry).
        TestHttp attacker = http();
        attacker.setCookie("lv_at", stolenAccess, "/api");
        attacker.setCookie("lv_rt", stolenRefresh, "/api/auth");
        assertThat(attacker.get("/api/auth/me").status()).isEqualTo(401);
        assertThat(attacker.post("/api/auth/refresh", null).status()).isEqualTo(401);
        assertThat(auditActions()).contains("LOGOUT");
    }

    @Test
    void logoutWithoutSessionIsHarmless() {
        TestHttp.Res r = http().post("/api/auth/logout", null);
        assertThat(r.status()).isEqualTo(200);
    }

    @Test
    void expiredAccessTokenIsRejectedAndRefreshStartsANewOne() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        Instant past = Instant.now().minusSeconds(7200);
        String expired = AUTH.mintAccessToken(FakeSupabaseAuth.CUSTOMER_A, UUID.randomUUID(), past, past.plusSeconds(3600), Map.of());
        h.setCookie("lv_at", expired, "/api");

        TestHttp.Res me = h.get("/api/auth/me");
        assertThat(me.status()).isEqualTo(401);
        assertThat(me.code()).isEqualTo("UNAUTHENTICATED");

        TestHttp.Res refreshed = h.post("/api/auth/refresh", null);
        assertThat(refreshed.status()).isEqualTo(200);
        assertThat(refreshed.setCookie("lv_at")).contains("HttpOnly");
        assertThat(h.get("/api/auth/me").status()).isEqualTo(200);
    }

    @Test
    void refreshTokensAreSingleUse() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        String firstRefresh = h.cookie("lv_rt");
        assertThat(h.post("/api/auth/refresh", null).status()).isEqualTo(200);

        TestHttp replay = http();
        replay.setCookie("lv_rt", firstRefresh, "/api/auth");
        TestHttp.Res r = replay.post("/api/auth/refresh", null);
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.setCookie("lv_rt")).contains("Max-Age=0");
    }

    @Test
    void refreshWithoutCookieIsUnauthenticated() {
        assertThat(http().post("/api/auth/refresh", null).status()).isEqualTo(401);
    }

    @Test
    void staleCookieNeverBlocksSigningInAgain() {
        TestHttp h = http();
        h.setCookie("lv_at", "garbage.token.value", "/api");
        assertThat(h.login("customer.a@opalzora.test", PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void identityProviderOutageGivesAGenericServiceUnavailable() {
        AUTH.setUnavailable(true);
        TestHttp.Res r = http().login("customer.a@opalzora.test", PASSWORD);
        assertThat(r.status()).isEqualTo(503);
        assertThat(r.code()).isEqualTo("SERVICE_UNAVAILABLE");
        assertThat(r.raw()).doesNotContain("fake", "127.0.0.1", "Exception");
    }
}
