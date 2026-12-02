package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * R1 / F-01, F-09 — sign-out must end the session even when the browser no longer has a usable access
 * cookie, and the app-side revocation must last as long as the session could, not just the access token.
 */
class LogoutRevocationTest extends IntegrationTestBase {

    private List<OffsetDateTime> revocationExpiries(UUID userId) {
        return JdbcClient.create(DB.superuser())
                .sql("select expires_at from liveview.revoked_sessions where user_id = :u")
                .param("u", userId)
                .query(OffsetDateTime.class)
                .list();
    }

    private static TestHttp.Res replayRefresh(TestHttp fresh, String refreshToken) {
        fresh.setCookie("lv_rt", refreshToken, "/api/auth");
        return fresh.post("/api/auth/refresh", null);
    }

    @Test
    void signOutWithoutAccessCookieStillEndsTheSession() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        String captured = h.cookie("lv_rt");
        h.removeCookie("lv_at"); // the browser drops it when its Max-Age (= token lifetime) ends

        TestHttp.Res out = h.post("/api/auth/logout", null);
        assertThat(out.status()).isEqualTo(200);
        assertThat(out.setCookie("lv_rt")).contains("Max-Age=0");

        assertThat(AUTH.hasActiveRefreshToken(captured)).as("captured refresh token still live at identity provider").isFalse();
        assertThat(replayRefresh(http(), captured).status()).isEqualTo(401);
        assertThat(AUTH.calls()).anyMatch(c -> c.startsWith("logout:local:"));
        assertThat(revocationExpiries(FakeSupabaseAuth.CUSTOMER_B)).hasSize(1);
    }

    @Test
    void signOutWithExpiredAccessCookieStillEndsTheSession() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        String captured = h.cookie("lv_rt");
        Instant past = Instant.now().minusSeconds(7200);
        h.setCookie("lv_at", AUTH.mintAccessToken(FakeSupabaseAuth.CUSTOMER_B, UUID.randomUUID(), past, past.plusSeconds(3600), Map.of()), "/api");

        assertThat(h.post("/api/auth/logout", null).status()).isEqualTo(200);
        assertThat(AUTH.hasActiveRefreshToken(captured)).isFalse();
        assertThat(replayRefresh(http(), captured).status()).isEqualTo(401);
    }

    @Test
    void revocationLastsForTheWholeSessionLifetimeNotJustTheAccessToken() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        assertThat(h.post("/api/auth/logout", null).status()).isEqualTo(200);
        List<OffsetDateTime> expiries = revocationExpiries(FakeSupabaseAuth.CUSTOMER_B);
        assertThat(expiries).hasSize(1);
        // refresh-max-age is 7 days in application.yml; the access token lives 1 hour
        assertThat(expiries.get(0).toInstant()).isAfter(Instant.now().plus(6, ChronoUnit.DAYS));
    }

    @Test
    void identityProviderOutageDuringSignOutIsRecordedAndTheAppStillRejectsTheSession() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        String captured = h.cookie("lv_rt");

        AUTH.setUnavailable(true);
        TestHttp.Res out = h.post("/api/auth/logout", null);
        AUTH.setUnavailable(false);

        assertThat(out.status()).isEqualTo(200);
        assertThat(out.setCookie("lv_at")).contains("Max-Age=0");
        // The identity provider never heard about the sign-out, but the app refuses the session anyway.
        assertThat(AUTH.hasActiveRefreshToken(captured)).isTrue();
        assertThat(replayRefresh(http(), captured).status()).isEqualTo(401);
        assertThat(auditRows()).filteredOn(r -> "LOGOUT".equals(r.get("action")))
                .extracting(r -> (String) r.get("details"))
                .anyMatch(d -> d.replace(" ", "").contains("\"providerSignOut\":false"));
    }

    @Test
    void normalSignOutStillWorks() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        String access = h.cookie("lv_at");
        String refresh = h.cookie("lv_rt");
        assertThat(h.post("/api/auth/logout", null).status()).isEqualTo(200);
        TestHttp replay = http();
        replay.setCookie("lv_at", access, "/api");
        assertThat(replay.get("/api/auth/me").status()).isEqualTo(401);
        assertThat(replayRefresh(http(), refresh).status()).isEqualTo(401);
        assertThat(auditRows()).filteredOn(r -> "LOGOUT".equals(r.get("action")))
                .extracting(r -> (String) r.get("details"))
                .anyMatch(d -> d.replace(" ", "").contains("\"providerSignOut\":true"));
    }
}
