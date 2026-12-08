package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the central media server is told when it asks whether a viewer may read a path. */
class MediaAuthWebhookTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    /** A live camera and a freshly granted session for customer A on its sub stream. */
    private record Live(Rig rig, String token, String path, String sessionId, Instant sessionEnds) {}

    private Live granted() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).as(g.raw()).isEqualTo(201);
        return new Live(r, (String) g.at("data.token"), (String) g.at("data.path"), (String) g.at("data.sessionId"), Instant.parse((String) g.at("data.sessionEndsAt")));
    }

    private void assertDenied(TestHttp.Res r) {
        assertThat(r.status()).isEqualTo(401);
        assertThat(r.at("error")).isEqualTo("denied");
    }

    // ------------------------------------------------------------------ the allow path

    @Test
    void aLiveTokenForItsOwnPathIsAllowedWithAValidFutureExpiry() {
        Live l = granted();
        TestHttp.Res r = webhook(read(l.token(), l.path()));
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type").orElse("")).startsWith("application/json");
        Instant expireAt = Instant.parse((String) r.at("expireAt")); // must parse: an unreadable body would be "allowed without expiry"
        assertThat(expireAt).isAfter(now());
        assertThat(expireAt).isBeforeOrEqualTo(l.sessionEnds());
        assertThat(r.raw()).doesNotContain(l.token());
    }

    @Test
    void theFirstConnectionIsRecordedAndTheSameTokenWorksAgainWithinItsStartDeadline() {
        Live l = granted();
        assertThat(webhook(read(l.token(), l.path())).status()).isEqualTo(200);
        Map<String, Object> row = jdbc.sql("select protocol::text as protocol, host(ip) as ip, user_agent, last_seen_at from liveview.stream_sessions").query().singleRow();
        assertThat(row).containsEntry("protocol", "WEBRTC").containsEntry("ip", "203.0.113.7").containsEntry("user_agent", "test-browser");
        assertThat(row.get("last_seen_at")).isNotNull();
        advance(Duration.ofMinutes(2));
        assertThat(webhook(read(l.token(), l.path())).status()).as("MediaMTX may ask several times while one player starts").isEqualTo(200);
    }

    @Test
    void theExpiryNeverPassesTheEndOfTheViewingHours() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        hoursClosingIn(PROJECT_A1, Duration.ofMinutes(3));
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        TestHttp.Res r2 = webhook(read((String) g.at("data.token"), (String) g.at("data.path")));
        assertThat(r2.status()).isEqualTo(200);
        assertThat(Instant.parse((String) r2.at("expireAt"))).isBeforeOrEqualTo(now().plus(Duration.ofMinutes(3)));
    }

    // ------------------------------------------------------------------ what must be refused

    @Test
    void anUnknownMalformedOrMissingTokenIsRefused() {
        Live l = granted();
        for (String bad : new String[] {"x".repeat(43), "short", "", "a".repeat(44), "user:" + "a".repeat(38), null}) {
            assertDenied(webhook(read(bad, l.path())));
        }
        Map<String, Object> noToken = read(null, l.path());
        noToken.remove("token");
        assertDenied(webhook(noToken));
    }

    @Test
    void aTokenIsOnlyGoodForExactlyTheCameraAndQualityItWasIssuedFor() {
        Live l = granted();
        Rig other = liveRig(admin(), PROJECT_A1, "Back", "CAM 02", "10.8.0.12");
        assertDenied(webhook(read(l.token(), other.slug() + "-sub")));
        assertDenied(webhook(read(l.token(), l.rig().slug() + "-main")));
        assertDenied(webhook(read(l.token(), l.rig().slug())));
        assertDenied(webhook(read(l.token(), "")));
        assertDenied(webhook(read(l.token(), l.path() + "/../" + other.slug() + "-sub")));
        assertThat(webhook(read(l.token(), l.path())).status()).as("still works for its own path").isEqualTo(200);
    }

    @Test
    void theTokenStopsWorkingAfterItsStartDeadlineEvenThoughTheSessionHasNotEnded() {
        Live l = granted();
        advance(Duration.ofMinutes(5).plusSeconds(1));
        assertDenied(webhook(read(l.token(), l.path())));
    }

    @Test
    void aSessionThatEndedOrWasRevokedIsRefused() {
        Live l = granted();
        customerA().send("DELETE", "/api/projects/" + PROJECT_A1 + "/cameras/" + l.rig().cameraId() + "/stream-sessions/" + l.sessionId(), null, Map.of());
        assertDenied(webhook(read(l.token(), l.path())));
    }

    @Test
    void aTokenIsRefusedOnceTheViewingHoursHaveClosed() {
        Live l = granted();
        closeHoursNow(PROJECT_A1);
        assertDenied(webhook(read(l.token(), l.path())));
    }

    @Test
    void aTokenIsRefusedWhenTheCameraIsDisabledOrTheUserIsNoLongerAllowed() {
        Live l = granted();
        jdbc.sql("update liveview.cameras set is_active = false").update();
        assertDenied(webhook(read(l.token(), l.path())));
        jdbc.sql("update liveview.cameras set is_active = true").update();
        assertThat(webhook(read(l.token(), l.path())).status()).isEqualTo(200);
        jdbc.sql("update liveview.profiles set is_active = false where email = 'customer.a@opalzora.test'").update();
        assertDenied(webhook(read(l.token(), l.path())));
    }

    @Test
    void aTokenIsRefusedWhenTheProjectNowBelongsToSomeoneElse() {
        Live l = granted();
        jdbc.sql("update liveview.projects set customer_id = (select id from liveview.profiles where email = 'customer.b@opalzora.test') where id = cast(:p as uuid)")
                .param("p", PROJECT_A1).update();
        assertDenied(webhook(read(l.token(), l.path())));
    }

    @Test
    void everyActionExceptReadIsRefusedEvenWithAValidToken() {
        Live l = granted();
        for (String action : List.of("publish", "playback", "metrics", "pprof", "PUBLISH", "", "delete", "api-read")) {
            Map<String, Object> m = read(l.token(), l.path());
            m.put("action", action);
            assertDenied(webhook(m));
        }
        Map<String, Object> noAction = read(l.token(), l.path());
        noAction.remove("action");
        assertDenied(webhook(noAction));
    }

    @Test
    void theApiActionNeedsTheServiceAccountAndNothingElse() {
        Map<String, Object> ok = new LinkedHashMap<>();
        ok.put("user", API_USER);
        ok.put("password", API_PASSWORD);
        ok.put("action", "api");
        ok.put("ip", "127.0.0.1");
        TestHttp.Res allowed = webhook(ok);
        assertThat(allowed.status()).isEqualTo(200);
        assertThat(allowed.json()).as("a valid JSON object, never an empty body").isNotNull();

        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("user", API_USER, "password", "wrong", "action", "api"),
                Map.<String, Object>of("user", "someone", "password", API_PASSWORD, "action", "api"),
                Map.<String, Object>of("user", "", "password", "", "action", "api"),
                Map.<String, Object>of("action", "api"),
                Map.<String, Object>of("user", API_USER, "action", "api"))) {
            assertDenied(webhook(bad));
        }
        // a customer's stream token is not an API credential
        Live l = granted();
        Map<String, Object> asToken = new LinkedHashMap<>();
        asToken.put("user", "");
        asToken.put("password", l.token());
        asToken.put("token", l.token());
        asToken.put("action", "api");
        assertDenied(webhook(asToken));
    }

    // ------------------------------------------------------------------ who may call, and how

    @Test
    void aMissingOrWrongSecretIsRefusedBeforeAnythingIsLookedUp() {
        Live l = granted();
        String body = JsonText.of(read(l.token(), l.path()));
        assertDenied(webhookTo("/internal/mediamtx/auth", body));
        assertDenied(webhookTo("/internal/mediamtx/auth?secret=", body));
        assertDenied(webhookTo("/internal/mediamtx/auth?secret=wrong", body));
        assertDenied(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET.substring(1), body));
        assertDenied(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET + "x", body));
        assertThat(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, body).status()).isEqualTo(200);
    }

    @Test
    void theSecretCannotBeSuppliedInThePathOrByAnotherMethod() {
        Live l = granted();
        String body = JsonText.of(read(l.token(), l.path()));
        assertThat(webhookTo("/internal/mediamtx/auth/" + WEBHOOK_SECRET, body).status()).isNotEqualTo(200);
        assertThat(http().get("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET).status()).isNotEqualTo(200);
        assertThat(http().send("PUT", "/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, body, Map.of()).status()).isNotEqualTo(200);
        assertThat(webhookTo("/internal/mediamtx/other?secret=" + WEBHOOK_SECRET, body).status()).isNotEqualTo(200);
    }

    @Test
    void theWebhookDoesNotNeedACsrfTokenOrACookie() {
        Live l = granted();
        TestHttp fresh = http(); // no cookies, no CSRF token
        TestHttp.Res r = fresh.raw("POST", "/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, JsonText.of(read(l.token(), l.path())), Map.of());
        assertThat(r.status()).isEqualTo(200);
    }

    @Test
    void aBodyThatIsNotJsonIsNeverAnAllow() {
        granted();
        assertThat(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, "not json").status()).isBetween(400, 499);
        assertThat(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, "").status()).isBetween(400, 499);
        assertThat(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, "[1,2,3]").status()).isBetween(400, 499);
        TestHttp.Res wrongType = http().raw("POST", "/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, "{}", Map.of("Content-Type", "text/plain"));
        assertThat(wrongType.status()).isBetween(400, 499);
    }

    @Test
    void anEmptyJsonObjectIsRefusedBecauseThereIsNoAction() {
        assertDenied(webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, "{}"));
    }

    @Test
    void everyAnswerIsEitherAValidAllowOrA401NeverAnythingElse() {
        Live l = granted();
        List<Map<String, Object>> probes = List.of(read(l.token(), l.path()), read("x".repeat(43), l.path()), read(l.token(), "nope"), Map.of("action", "api"),
                Map.of("action", "publish"), Map.<String, Object>of());
        for (Map<String, Object> p : probes) {
            TestHttp.Res r = webhook(p);
            assertThat(r.status()).isIn(200, 401);
            if (r.status() == 200) assertThat(r.json()).isNotNull();
            else assertThat(r.json()).containsKey("error");
        }
    }

    @Test
    void refusalsOfAKnownSessionAreAuditedWithTheReasonButNeverTheToken() {
        Live l = granted();
        advance(Duration.ofMinutes(6));
        assertDenied(webhook(read(l.token(), l.path())));
        List<Map<String, Object>> denied = auditRows().stream().filter(a -> "STREAM_DENIED".equals(a.get("action"))).toList();
        assertThat(denied).isNotEmpty();
        assertThat(denied.toString()).contains("TOKEN_EXPIRED").doesNotContain(l.token());
    }
}
