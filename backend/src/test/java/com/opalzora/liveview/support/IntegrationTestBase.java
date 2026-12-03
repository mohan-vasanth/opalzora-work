package com.opalzora.liveview.support;

import com.opalzora.liveview.security.RateLimiter;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Starts the real application on a random port against the local test database (as the least-privilege
 * liveview_app role) and the local Supabase Auth stand-in. Seed data is restored before every test.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
public abstract class IntegrationTestBase {

    protected static final String PASSWORD = FakeSupabaseAuth.DEFAULT_PASSWORD;
    protected static final String ALLOWED_ORIGIN = "https://app.allowed.test";

    /** base64 of the bytes 0..31: a fixed test-only AES-256 key, never used outside the test run. */
    protected static final String TEST_CAMERA_KEY = "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=";

    protected static final String PROJECT_A1 = "10000000-0000-4000-8000-00000000000a";
    protected static final String PROJECT_A2 = "10000000-0000-4000-8000-00000000000b";
    protected static final String PROJECT_B1 = "10000000-0000-4000-8000-00000000000c";

    protected static final LocalDatabase DB = LocalDatabase.shared();
    protected static final FakeSupabaseAuth AUTH = FakeSupabaseAuth.shared();

    static {
        // Real Supabase creates the auth.users row itself when a user is created; the local stub database needs it.
        AUTH.onUserCreated((id, email) -> DB.exec("insert into auth.users (id, email) values ('" + id + "', '" + email.replace("'", "''") + "')"));
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", DB::appJdbcUrl);
        r.add("spring.datasource.username", () -> LocalDatabase.APP_USER);
        r.add("spring.datasource.password", () -> LocalDatabase.APP_PASSWORD);
        r.add("liveview.supabase.url", AUTH::baseUrl);
        r.add("liveview.supabase.publishable-key", () -> FakeSupabaseAuth.PUBLISHABLE_KEY);
        r.add("liveview.supabase.secret-key", () -> FakeSupabaseAuth.SECRET_KEY);
        r.add("liveview.supabase.jwt-verification", () -> "JWKS");
        r.add("liveview.cors.allowed-origins", () -> ALLOWED_ORIGIN);
        r.add("liveview.rate-limits.login-per-email", () -> "5");
        r.add("liveview.rate-limits.login-per-email-global", () -> "8");
        // A throwaway, obviously fake camera key (bytes 0..31) so the admin camera tests can seal credentials. Not a secret.
        r.add("liveview.streaming.camera-keys.1", () -> TEST_CAMERA_KEY);
    }

    @LocalServerPort
    protected int port;

    @Autowired
    protected RateLimiter rateLimiter;

    @Autowired
    protected JdbcClient jdbc;

    @BeforeEach
    void resetState() {
        DB.reset();
        AUTH.reset();
        rateLimiter.reset();
        // the two seeded photos of project A have real (tiny) files in the local storage stand-in
        for (String p : List.of("projects/a/photos/2026-12-01/1.jpg", "projects/a/photos/2026-12-01/2.jpg")) {
            AUTH.storage().put("project-photos", p, TestImages.jpeg(2, 2), "image/jpeg");
        }
    }

    protected TestHttp http() {
        return new TestHttp("http://localhost:" + port);
    }

    protected TestHttp signedIn(String email) {
        TestHttp h = http();
        TestHttp.Res r = h.login(email, email.startsWith("new.") ? FakeSupabaseAuth.TEMP_PASSWORD : PASSWORD);
        if (r.status() != 200) throw new IllegalStateException("login failed for " + email + ": " + r.raw());
        return h;
    }

    /** Audit actions recorded so far (superuser read, independent of the app's permissions). */
    protected List<Map<String, Object>> auditRows() {
        return JdbcClient.create(DB.superuser())
                .sql("select action, actor_id::text as actor, entity_type, entity_id, details::text as details from liveview.audit_logs order by id")
                .query()
                .listOfRows();
    }

    protected List<String> auditActions() {
        return auditRows().stream().map(r -> (String) r.get("action")).toList();
    }
}
