package com.opalzora.liveview.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/**
 * The CSRF token is stable for a browser session. It used to be replaced on every authenticated response (Spring's
 * CsrfAuthenticationStrategy runs on each request when authentication is never stored in a session), so two overlapping
 * requests raced: the second one sent the old token in its header and failed with CSRF_INVALID. These tests assert the
 * cause (no replacement) and the symptom (no first-attempt failure under concurrency); the check itself stays strict.
 */
class CsrfTokenStabilityTest extends IntegrationTestBase {

    private static final String XSRF = "XSRF-TOKEN";
    /** Passes the CSRF check and the project gate, then answers 404 (streaming is off), so a 403 can only be CSRF. */
    private static String write() {
        return "/api/projects/" + PROJECT_A1 + "/cameras/" + UUID.randomUUID() + "/stream-sessions/" + UUID.randomUUID() + "/events";
    }

    @Test
    void authenticatedReadsNeverReplaceTheCsrfCookie() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        h.get("/api/auth/csrf");
        String token = h.cookie(XSRF);
        assertThat(token).isNotBlank();
        for (String path : new String[] {"/api/auth/me", "/api/projects", "/api/projects/" + PROJECT_A1, "/api/auth/csrf", "/api/auth/me"}) {
            TestHttp.Res r = h.get(path);
            assertThat(r.status()).as(path).isEqualTo(200);
            assertThat(r.setCookie(XSRF)).as("GET " + path + " must not touch the CSRF cookie").isNull();
            assertThat(h.cookie(XSRF)).as(path).isEqualTo(token);
        }
    }

    @Test
    void aSuccessfulWriteDoesNotReplaceItEither() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        h.get("/api/auth/csrf");
        String token = h.cookie(XSRF);
        for (int i = 0; i < 3; i++) {
            TestHttp.Res r = h.send("POST", write(), "{\"outcome\":\"STARTED\",\"protocol\":\"HLS\"}", Map.of("X-XSRF-TOKEN", token));
            assertThat(r.status()).as(r.raw()).isEqualTo(404);
            assertThat(r.setCookie(XSRF)).isNull();
        }
        assertThat(h.cookie(XSRF)).isEqualTo(token);
    }

    @Test
    void overlappingReadsAndWritesNeverFailTheCsrfCheckOnTheFirstAttempt() throws Exception {
        TestHttp h = signedIn("admin@opalzora.test");
        h.get("/api/auth/csrf");
        String token = h.cookie(XSRF);
        int threads = 8;
        int rounds = 25;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<int[]>> jobs = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                jobs.add(() -> {
                    int csrfFailures = 0;
                    int replacedCookies = 0;
                    for (int i = 0; i < rounds; i++) {
                        TestHttp.Res read = h.get("/api/auth/me");
                        if (read.setCookie(XSRF) != null) replacedCookies++;
                        // each write takes the token from the cookie jar exactly as the browser app does
                        TestHttp.Res w = h.send("POST", write(), "{\"outcome\":\"STARTED\",\"protocol\":\"HLS\"}", Map.of("X-XSRF-TOKEN", h.cookie(XSRF)));
                        if (w.status() == 403) csrfFailures++;
                        if (w.setCookie(XSRF) != null) replacedCookies++;
                    }
                    return new int[] {csrfFailures, replacedCookies};
                });
            }
            int failures = 0;
            int replaced = 0;
            for (Future<int[]> f : pool.invokeAll(jobs, 120, TimeUnit.SECONDS)) {
                int[] r = f.get();
                failures += r[0];
                replaced += r[1];
            }
            assertThat(failures).as("first-attempt CSRF_INVALID among " + threads * rounds + " overlapping writes").isZero();
            assertThat(replaced).as("responses that replaced the CSRF cookie").isZero();
            assertThat(h.cookie(XSRF)).isEqualTo(token);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void theCheckIsStillStrictAfterManyRequests() {
        TestHttp h = signedIn("customer.a@opalzora.test").withoutAutoCsrf();
        h.get("/api/auth/csrf");
        for (int i = 0; i < 5; i++) h.get("/api/auth/me");
        TestHttp.Res missing = h.send("POST", write(), "{}", Map.of());
        assertThat(missing.status()).isEqualTo(403);
        assertThat(missing.code()).isEqualTo("CSRF_INVALID");
        TestHttp.Res wrong = h.send("POST", write(), "{}", Map.of("X-XSRF-TOKEN", "forged-" + UUID.randomUUID()));
        assertThat(wrong.status()).isEqualTo(403);
        assertThat(wrong.code()).isEqualTo("CSRF_INVALID");
        TestHttp.Res right = h.send("POST", write(), "{}", Map.of("X-XSRF-TOKEN", h.cookie(XSRF)));
        assertThat(right.status()).as("the right token passes the check").isNotEqualTo(403);
    }

    @Test
    void signInAndSignOutStillWorkWithTheStableToken() {
        TestHttp h = http();
        h.get("/api/auth/csrf");
        String before = h.cookie(XSRF);
        TestHttp.Res login = h.login("customer.a@opalzora.test", PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        assertThat(h.get("/api/auth/me").status()).isEqualTo(200);
        TestHttp.Res out = h.post("/api/auth/logout", null);
        assertThat(out.status()).isEqualTo(200);
        assertThat(h.get("/api/auth/me").status()).as("signed out").isEqualTo(401);
        assertThat(h.cookie(XSRF)).as("the anonymous CSRF token is untouched by sign-in and sign-out").isEqualTo(before);
    }
}
