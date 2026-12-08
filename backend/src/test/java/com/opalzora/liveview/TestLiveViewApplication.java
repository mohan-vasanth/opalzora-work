package com.opalzora.liveview;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.LocalDatabase;

/**
 * LOCAL / TEST ONLY — lives in src/test, so it is never part of the production jar.
 * Runs the real backend against a throwaway local PostgreSQL (real migrations + labelled test data) and
 * the local Supabase Auth stand-in. Used for frontend integration tests and local development:
 *
 *   ./mvnw spring-boot:test-run -Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication
 *
 * Test accounts (password Test-Passw0rd-2026; new.customer uses Temp-Passw0rd-2026):
 *   admin@opalzora.test, customer.a@opalzora.test (2 projects), customer.b@opalzora.test (1 project),
 *   new.customer@opalzora.test (must change password), inactive@opalzora.test (deactivated).
 */
public final class TestLiveViewApplication {

    private TestLiveViewApplication() {}

    public static void main(String[] args) {
        LocalDatabase db = LocalDatabase.shared();
        FakeSupabaseAuth auth = FakeSupabaseAuth.shared();

        auth.onUserCreated((id, email) -> db.exec("insert into auth.users (id, email) values ('" + id + "', '" + email.replace("'", "''") + "')"));
        // the two seeded photos of project A get real (tiny) image files in the local storage stand-in
        for (String p : java.util.List.of("projects/a/photos/2026-12-01/1.jpg", "projects/a/photos/2026-12-01/2.jpg")) {
            auth.storage().put("project-photos", p, com.opalzora.liveview.support.TestImages.jpeg(64, 48), "image/jpeg");
        }

        System.setProperty("spring.profiles.active", "local");
        System.setProperty("spring.datasource.url", db.appJdbcUrl());
        System.setProperty("spring.datasource.username", LocalDatabase.APP_USER);
        System.setProperty("spring.datasource.password", LocalDatabase.APP_PASSWORD);
        System.setProperty("liveview.supabase.url", auth.baseUrl());
        System.setProperty("liveview.supabase.publishable-key", FakeSupabaseAuth.PUBLISHABLE_KEY);
        System.setProperty("liveview.supabase.secret-key", FakeSupabaseAuth.SECRET_KEY);
        System.setProperty("liveview.supabase.jwt-verification", "JWKS");
        // a fixed, obviously fake camera key (bytes 0..31) so the admin camera screens can store credentials locally.
        // Streaming itself stays off (liveview.streaming.enabled defaults to false). Never a real key.
        System.setProperty("liveview.streaming.camera-keys.1", "AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8=");
        // Optional (-Dliveview.test.streaming=true): switch live streaming ON against an in-process FAKE media server, for the
        // frontend's live-view tests. The public stream addresses point at a closed port on purpose, so no video can ever
        // play here: the screens show their "could not play" states. Never used by the default run.
        // With -Dliveview.test.real-media=true the media settings are NOT faked: pass -Dliveview.streaming.media.* yourself to
        // point the backend at a real MediaMTX running on this machine (see tools/cctv-local-test).
        if ("true".equals(System.getProperty("liveview.test.streaming"))) {
            boolean real = "true".equals(System.getProperty("liveview.test.real-media"));
            System.setProperty("liveview.streaming.enabled", "true");
            if (!real) {
                com.opalzora.liveview.support.FakeMediaMtx media = new com.opalzora.liveview.support.FakeMediaMtx();
                System.setProperty("liveview.streaming.media.api-url", media.baseUrl());
                System.setProperty("liveview.streaming.media.api-user", "local-test-service");
                System.setProperty("liveview.streaming.media.api-password", "local-test-only-api-password");
                System.setProperty("liveview.streaming.media.whep-base-url", "http://127.0.0.1:9");
                System.setProperty("liveview.streaming.media.hls-base-url", "http://127.0.0.1:9");
                System.setProperty("liveview.streaming.media.webhook-secret", "local-test-only-webhook-secret-0123456789abcdef");
            }
        }
        // generous limits so repeated end-to-end runs do not trip the sign-in rate limiter
        System.setProperty("liveview.rate-limits.login-per-email", "500");
        System.setProperty("liveview.rate-limits.login-per-email-global", "1000");
        System.setProperty("liveview.rate-limits.login-per-ip", "1000");
        if (System.getProperty("server.port") == null && System.getenv("PORT") == null) System.setProperty("server.port", "8081");

        LiveViewApplication.main(args);
    }
}
