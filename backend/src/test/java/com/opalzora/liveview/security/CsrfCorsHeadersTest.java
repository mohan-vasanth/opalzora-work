package com.opalzora.liveview.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;

class CsrfCorsHeadersTest extends IntegrationTestBase {

    @Test
    void csrfCookieIsReadableByTheAppButLockedToTheSite() {
        TestHttp.Res r = http().get("/api/auth/csrf");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.headerName")).isEqualTo("X-XSRF-TOKEN");
        String cookie = r.setCookie("XSRF-TOKEN");
        assertThat(cookie).contains("Secure", "SameSite=Strict", "Path=/").doesNotContain("HttpOnly");
    }

    @Test
    void stateChangingRequestsNeedTheMatchingCsrfHeader() {
        TestHttp h = signedIn("customer.a@opalzora.test").withoutAutoCsrf();

        TestHttp.Res missing = h.post("/api/auth/logout", null);
        assertThat(missing.status()).isEqualTo(403);
        assertThat(missing.code()).isEqualTo("CSRF_INVALID");

        TestHttp.Res wrong = h.send("POST", "/api/auth/logout", null, Map.of("X-XSRF-TOKEN", "forged-token"));
        assertThat(wrong.status()).isEqualTo(403);

        // still signed in after the forged attempts
        assertThat(h.get("/api/auth/me").status()).isEqualTo(200);

        TestHttp.Res ok = h.send("POST", "/api/auth/logout", null, Map.of("X-XSRF-TOKEN", h.cookie("XSRF-TOKEN")));
        assertThat(ok.status()).isEqualTo(200);
    }

    /**
     * Regression test: with Spring's resource-server support, a cookie-based token exempted every signed-in
     * request from CSRF. Every state-changing method on every authenticated route must require the header.
     */
    @Test
    void signedInRequestsAreNeverExemptFromCsrf() {
        TestHttp h = signedIn("admin@opalzora.test").withoutAutoCsrf();
        for (String method : new String[] {"POST", "PUT", "PATCH", "DELETE"}) {
            for (String path : new String[] {"/api/auth/password", "/api/projects", "/api/projects/" + PROJECT_A1, "/api/admin/audit-logs"}) {
                TestHttp.Res r = h.send(method, path, "{}", Map.of());
                assertThat(r.status()).as(method + " " + path).isEqualTo(403);
                assertThat(r.code()).as(method + " " + path).isEqualTo("CSRF_INVALID");
            }
        }
        assertThat(h.get("/api/auth/me").status()).isEqualTo(200);
    }

    @Test
    void crossOriginRequestsFromUnlistedSitesAreRefused() {
        TestHttp.Res preflight = http().send("OPTIONS", "/api/auth/login", null, Map.of(
                "Origin", "https://evil.example",
                "Access-Control-Request-Method", "POST",
                "Access-Control-Request-Headers", "content-type,x-xsrf-token"));
        assertThat(preflight.status()).isEqualTo(403);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();

        TestHttp.Res simple = signedIn("customer.a@opalzora.test").send("GET", "/api/projects", null, Map.of("Origin", "https://evil.example"));
        assertThat(simple.status()).isEqualTo(403);
        assertThat(simple.headers().firstValue("Access-Control-Allow-Origin")).isEmpty();
    }

    @Test
    void listedOriginMayCallWithCredentials() {
        TestHttp.Res preflight = http().send("OPTIONS", "/api/auth/login", null, Map.of(
                "Origin", ALLOWED_ORIGIN,
                "Access-Control-Request-Method", "POST",
                "Access-Control-Request-Headers", "content-type,x-xsrf-token"));
        assertThat(preflight.status()).isEqualTo(200);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Origin")).hasValue(ALLOWED_ORIGIN);
        assertThat(preflight.headers().firstValue("Access-Control-Allow-Credentials")).hasValue("true");
    }

    @Test
    void apiResponsesCarrySecurityHeaders() {
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/projects");
        assertThat(r.headers().firstValue("X-Content-Type-Options")).hasValue("nosniff");
        assertThat(r.headers().firstValue("X-Frame-Options")).hasValue("DENY");
        assertThat(r.headers().firstValue("Content-Security-Policy")).hasValue("default-src 'none'; frame-ancestors 'none'");
        assertThat(r.headers().firstValue("Referrer-Policy")).hasValue("no-referrer");
        assertThat(r.headers().firstValue("Cache-Control").orElse("")).contains("no-store");
        assertThat(r.headers().firstValue("X-Request-Id")).isPresent();
        assertThat(r.headers().firstValue("Set-Cookie").orElse("")).doesNotContain("JSESSIONID");
    }
}
