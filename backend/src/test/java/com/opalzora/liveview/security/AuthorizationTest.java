package com.opalzora.liveview.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AuthorizationTest extends IntegrationTestBase {

    @Test
    void everyProtectedEndpointRequiresSignIn() {
        TestHttp anonymous = http();
        for (String path : List.of("/api/auth/me", "/api/projects", "/api/projects/" + PROJECT_A1,
                "/api/projects/" + PROJECT_A1 + "/summary", "/api/projects/" + PROJECT_A1 + "/stages", "/api/admin/audit-logs")) {
            TestHttp.Res r = anonymous.get(path);
            assertThat(r.status()).as(path).isEqualTo(401);
            assertThat(r.code()).as(path).isEqualTo("UNAUTHENTICATED");
        }
    }

    @Test
    void customersCannotUseAdminEndpoints() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/admin/audit-logs");
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("FORBIDDEN");
    }

    @Test
    void adminCanReadTheAuditLog() {
        signedIn("customer.a@opalzora.test");
        TestHttp.Res r = signedIn("admin@opalzora.test").get("/api/admin/audit-logs?limit=10");
        assertThat(r.status()).isEqualTo(200);
        assertThat((List<?>) r.at("data")).isNotEmpty();
        assertThat(auditActions()).contains("AUDIT_LOG_VIEWED");
    }

    @Test
    void roleClaimsInsideTheTokenAreIgnored_roleComesFromTheDatabase() {
        // A validly signed customer token that *claims* admin rights in every common way.
        Instant now = Instant.now();
        String forged = AUTH.mintAccessToken(FakeSupabaseAuth.CUSTOMER_A, UUID.randomUUID(), now, now.plusSeconds(600), Map.of(
                "user_role", "ADMIN",
                "app_metadata", Map.of("role", "ADMIN"),
                "user_metadata", Map.of("role", "ADMIN"),
                "roles", List.of("ADMIN")));
        TestHttp h = http();
        h.setCookie("lv_at", forged, "/api");
        assertThat(h.get("/api/admin/audit-logs").status()).isEqualTo(403);
        assertThat(h.get("/api/auth/me").at("data.role")).isEqualTo("CUSTOMER");

        // Changing the role in the database takes effect on the very next request — same token.
        jdbc.sql("update liveview.profiles set role = 'ADMIN' where id = :id").param("id", FakeSupabaseAuth.CUSTOMER_A).update();
        assertThat(h.get("/api/admin/audit-logs").status()).isEqualTo(200);
    }

    @Test
    void deactivatedCustomerIsSignedOutOnTheNextRequest() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        assertThat(h.get("/api/projects").status()).isEqualTo(200);
        jdbc.sql("update liveview.profiles set is_active = false where id = :id").param("id", FakeSupabaseAuth.CUSTOMER_A).update();
        assertThat(h.get("/api/projects").status()).isEqualTo(401);
        assertThat(h.post("/api/auth/refresh", null).status()).isEqualTo(401);
    }

    @Test
    void tokensThatAreNotGenuineAreRejected() {
        Map<String, String> bad = Map.of(
                "foreign signing key", AUTH.mintWithForeignKey(FakeSupabaseAuth.CUSTOMER_A),
                "wrong issuer", AUTH.mintWithIssuerAndAudience(FakeSupabaseAuth.CUSTOMER_A, "https://evil.example/auth/v1", "authenticated"),
                "wrong audience", AUTH.mintWithIssuerAndAudience(FakeSupabaseAuth.CUSTOMER_A, AUTH.issuer(), "anon"),
                "unsigned (alg none)", unsigned(FakeSupabaseAuth.CUSTOMER_A),
                "garbage", "not-a-jwt");
        bad.forEach((name, token) -> {
            TestHttp h = http();
            h.setCookie("lv_at", token, "/api");
            assertThat(h.get("/api/auth/me").status()).as(name).isEqualTo(401);
        });
    }

    @Test
    void tokenForAnAccountWithoutAProfileIsRejected() {
        Instant now = Instant.now();
        TestHttp h = http();
        h.setCookie("lv_at", AUTH.mintAccessToken(FakeSupabaseAuth.NO_PROFILE, UUID.randomUUID(), now, now.plusSeconds(600), Map.of()), "/api");
        assertThat(h.get("/api/auth/me").status()).isEqualTo(401);
    }

    @Test
    void bearerHeaderIsIgnored_onlyTheHttpOnlyCookieCounts() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        String token = h.cookie("lv_at");
        TestHttp.Res r = http().send("GET", "/api/auth/me", null, Map.of("Authorization", "Bearer " + token));
        assertThat(r.status()).isEqualTo(401);
    }

    @Test
    void nonApiPathsAreClosed() {
        assertThat(http().get("/").status()).isIn(401, 403);
        assertThat(signedIn("admin@opalzora.test").get("/actuator/env").status()).isIn(401, 403, 404);
    }

    private static String unsigned(UUID userId) {
        java.util.Base64.Encoder b64 = java.util.Base64.getUrlEncoder().withoutPadding();
        String header = b64.encodeToString("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes());
        long now = Instant.now().getEpochSecond();
        String payload = b64.encodeToString(("{\"sub\":\"" + userId + "\",\"aud\":\"authenticated\",\"role\":\"authenticated\",\"iat\":"
                + now + ",\"exp\":" + (now + 600) + "}").getBytes());
        return header + "." + payload + ".";
    }
}
