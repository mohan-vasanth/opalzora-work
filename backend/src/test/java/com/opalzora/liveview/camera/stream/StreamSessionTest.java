package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Issuing, ending and reporting live-view sessions: the grant order, isolation, caps and lifetimes. */
class StreamSessionTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    private static String token(TestHttp.Res g) {
        return (String) g.at("data.token");
    }

    private String sessionsUrl(String cameraId) {
        return "/api/projects/" + PROJECT_A1 + "/cameras/" + cameraId + "/stream-sessions";
    }

    private List<String> deniedReasons() {
        return auditRows().stream().filter(r -> "STREAM_DENIED".equals(r.get("action"))).map(r -> String.valueOf(r.get("details"))).toList();
    }

    // ------------------------------------------------------------------ the grant

    @Test
    void aGrantReturnsTheTokenOnceTheUrlsAndShortLivedTimes() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).as(g.raw()).isEqualTo(201);
        assertThat(g.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(token(g)).matches("^[A-Za-z0-9_-]{43}$");
        String path = r.slug() + "-sub";
        assertThat(g.at("data.path")).isEqualTo(path);
        assertThat(g.at("data.whepUrl")).isEqualTo("https://stream.example.test:8889/" + path + "/whep");
        assertThat(g.at("data.hlsUrl")).isEqualTo("https://stream.example.test:8888/" + path + "/index.m3u8");
        assertThat(g.at("data.quality")).isEqualTo("SUB");
        assertThat(g.at("data.isTestSource")).isEqualTo(false);
        Instant tokenEnds = Instant.parse((String) g.at("data.tokenExpiresAt"));
        Instant sessionEnds = Instant.parse((String) g.at("data.sessionEndsAt"));
        assertThat(tokenEnds).isBetween(now().plusSeconds(280), now().plusSeconds(301));
        assertThat(sessionEnds).isBetween(now().plus(Duration.ofMinutes(30)).minusSeconds(20), now().plus(Duration.ofMinutes(30)).plusSeconds(1));
        // nothing about the camera's address, gateway or credentials is in the answer
        assertThat(g.raw()).doesNotContain("rtsp").doesNotContain(CAMERA_PASSWORD).doesNotContain(r.tunnelIp()).doesNotContain(API_PASSWORD).doesNotContain(WEBHOOK_SECRET);
    }

    @Test
    void onlyTheHashOfTheTokenIsStoredAndItIsNotInTheAuditTrail() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), null);
        assertThat(g.status()).isEqualTo(201);
        byte[] stored = jdbc.sql("select token_hash from liveview.stream_sessions").query((rs, n) -> rs.getBytes(1)).single();
        assertThat(stored).isEqualTo(StreamTokenService.sha256(token(g))).hasSize(32);
        assertThat(auditRows().toString()).doesNotContain(token(g));
        assertThat(countWhere("select count(*) from liveview.stream_sessions")).isEqualTo(1);
        assertThat(auditActions()).contains("STREAM_GRANTED");
    }

    @Test
    void theTokenIsNeverReturnedByAnyOtherEndpoint() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res g = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        String t = token(g);
        for (String url : List.of("/api/projects/" + PROJECT_A1 + "/cameras", "/api/projects/" + PROJECT_A1 + "/summary",
                "/api/projects/" + PROJECT_A1 + "/cameras/" + r.cameraId() + "/status", "/api/auth/me")) {
            assertThat(a.get(url).raw()).as(url).doesNotContain(t);
        }
        TestHttp adminHttp = admin();
        assertThat(adminHttp.get("/api/admin/cameras").raw()).doesNotContain(t);
        assertThat(adminHttp.get("/api/admin/audit-logs").raw()).doesNotContain(t);
    }

    @Test
    void theIceServersCarryStunAndPerSessionTurnLoginsButNeverTheSharedSecret() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> ice = (List<Map<String, Object>>) g.at("data.iceServers");
        assertThat(ice).hasSize(2);
        assertThat(ice.get(0)).containsEntry("urls", List.of("stun:stun.example.test:3478")).doesNotContainKeys("username", "credential");
        assertThat(ice.get(1).get("urls")).isEqualTo(List.of("turns:turn.example.test:443?transport=tcp"));
        assertThat((String) ice.get(1).get("username")).endsWith(":" + g.at("data.sessionId"));
        assertThat((String) ice.get(1).get("credential")).isNotBlank();
        assertThat(g.raw()).doesNotContain(TURN_SECRET);
    }

    @Test
    void theMainStreamNeedsToBeTurnedOnAndStored() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "MAIN").at("error.fieldErrors.quality")).isEqualTo("This camera has no full-quality stream.");
        // turn the main stream on and store its address (disable first: an enabled camera cannot start needing a missing stream)
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", false), Map.of());
        Map<String, Object> edit = new java.util.LinkedHashMap<>();
        edit.put("name", "Front");
        edit.put("identifier", "CAM 01");
        edit.put("siteId", r.siteId());
        edit.put("gatewayId", r.gatewayId());
        edit.put("mainEnabled", true);
        assertThat(admin.put("/api/admin/cameras/" + r.cameraId(), edit).status()).isEqualTo(200);
        assertThat(admin.put("/api/admin/cameras/" + r.cameraId() + "/credentials/MAIN", Map.of("rtspUrl", RTSP_MAIN)).status()).isEqualTo(200);
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of());
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        TestHttp.Res g = grant(a, PROJECT_A1, r.cameraId(), "MAIN");
        assertThat(g.status()).as(g.raw()).isEqualTo(201);
        assertThat(g.at("data.path")).isEqualTo(r.slug() + "-main");
        assertThat(g.at("data.quality")).isEqualTo("MAIN");
    }

    @Test
    void anUnknownQualityIsRejected() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "ULTRA");
        assertThat(g.status()).isEqualTo(400);
        assertThat(g.at("error.fieldErrors.quality")).isEqualTo("Choose SUB or MAIN.");
        assertThat(countWhere("select count(*) from liveview.stream_sessions")).isZero();
    }

    // ------------------------------------------------------------------ isolation

    @Test
    void anotherCustomerAndAnonymousVisitorsGetNothing() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res other = grant(customerB(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(other.status()).isEqualTo(404);
        assertThat(grant(customerB(), PROJECT_A1, UUID.randomUUID().toString(), "SUB").code()).as("same answer as a camera that does not exist").isEqualTo(other.code());
        assertThat(grant(http(), PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(401);
        assertThat(countWhere("select count(*) from liveview.stream_sessions")).isZero();
        assertThat(deniedReasons()).anyMatch(d -> d.contains("NOT_FOUND"));
    }

    @Test
    void aCameraCannotBeOpenedThroughTheWrongProjectOrByAForgedId() {
        TestHttp admin = admin();
        Rig a1 = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Rig b1 = liveRig(admin, PROJECT_B1, "Yard", "CAM 09", "10.8.0.12");
        TestHttp a = customerA();
        assertThat(grant(a, PROJECT_A2, a1.cameraId(), "SUB").status()).as("own other project, wrong camera").isEqualTo(404);
        assertThat(grant(a, PROJECT_A1, b1.cameraId(), "SUB").status()).as("another customer's camera under my project id").isEqualTo(404);
        assertThat(a.post("/api/projects/" + PROJECT_B1 + "/cameras/" + b1.cameraId() + "/stream-sessions", Map.of("quality", "SUB")).status()).isEqualTo(404);
        assertThat(a.post("/api/projects/not-a-uuid/cameras/" + a1.cameraId() + "/stream-sessions", Map.of("quality", "SUB")).status()).isEqualTo(404);
        assertThat(countWhere("select count(*) from liveview.stream_sessions")).isZero();
    }

    @Test
    void aDeactivatedCustomerCannotOpenAStream() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201);
        jdbc.sql("update liveview.profiles set is_active = false where email = 'customer.a@opalzora.test'").update();
        TestHttp.Res after = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(after.status()).isIn(401, 403);
    }

    @Test
    void anAdminMayWatchButIsHeldToTheSameViewingHours() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(grant(admin, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201);
        closeHoursNow(PROJECT_A1);
        TestHttp.Res closed = grant(admin, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(closed.status()).isEqualTo(403);
        assertThat(closed.code()).isEqualTo("OUTSIDE_VIEWING_HOURS");
    }

    // ------------------------------------------------------------------ the gates, in order

    @Test
    void outsideViewingHoursIsRefusedOnTheServer() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        closeHoursNow(PROJECT_A1);
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).isEqualTo(403);
        assertThat(g.code()).isEqualTo("OUTSIDE_VIEWING_HOURS");
        assertThat(countWhere("select count(*) from liveview.stream_sessions")).isZero();
        assertThat(deniedReasons()).anyMatch(d -> d.contains("OUTSIDE_VIEWING_HOURS"));
    }

    @Test
    void aCameraThatIsNotReadyIsUnavailable() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "ERROR").status()).isEqualTo(204);
        TestHttp.Res g = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).isEqualTo(503);
        assertThat(g.code()).isEqualTo("CAMERA_UNAVAILABLE");
        advance(Duration.ofSeconds(200)); // evidence goes stale
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("fresh evidence again").isEqualTo(201);
        assertThat(deniedReasons()).anyMatch(d -> d.contains("CAMERA_UNAVAILABLE"));
    }

    @Test
    void aDisabledCameraIsNotFoundEvenWithAnOldGoodStatus() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", false), Map.of());
        assertThat(grant(customerA(), PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(404);
    }

    @Test
    void viewingHoursAreCheckedBeforeTheCameraState() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        heartbeat(r.agentToken(), r.cameraId(), "ERROR");
        closeHoursNow(PROJECT_A1);
        assertThat(grant(customerA(), PROJECT_A1, r.cameraId(), "SUB").code()).isEqualTo("OUTSIDE_VIEWING_HOURS");
    }

    // ------------------------------------------------------------------ lifetimes

    @Test
    void theSessionNeverOutlivesTheViewingHoursAndTheTokenNeverOutlivesTheSession() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        hoursClosingIn(PROJECT_A1, Duration.ofMinutes(2));
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).as(g.raw()).isEqualTo(201);
        Instant sessionEnds = Instant.parse((String) g.at("data.sessionEndsAt"));
        Instant tokenEnds = Instant.parse((String) g.at("data.tokenExpiresAt"));
        assertThat(sessionEnds).isBetween(now().plusSeconds(55), now().plusSeconds(121));
        assertThat(tokenEnds).isBeforeOrEqualTo(sessionEnds);
    }

    // ------------------------------------------------------------------ caps and rate limits

    @Test
    void eachUserHasAnOpenSessionCapAndAFreedSlotWorksAgain() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res first = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201);
        TestHttp.Res third = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(third.status()).isEqualTo(429);
        assertThat(third.code()).isEqualTo("RATE_LIMITED");
        assertThat(third.headers().firstValue("Retry-After")).isPresent();
        TestHttp.Res end = a.send("DELETE", sessionsUrl(r.cameraId()) + "/" + first.at("data.sessionId"), null, Map.of());
        assertThat(end.status()).isEqualTo(200);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("the freed slot").isEqualTo(201);
    }

    @Test
    void aCameraHasAViewerCapAcrossAllUsers() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        grant(a, PROJECT_A1, r.cameraId(), "SUB");
        grant(a, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(grant(admin, PROJECT_A1, r.cameraId(), "SUB").status()).as("third viewer of the camera").isEqualTo(201);
        TestHttp.Res fourth = grant(admin, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(fourth.status()).as("camera cap reached, admin still under their own cap").isEqualTo(429);
    }

    @Test
    void sessionsThatEndedOrExpiredNoLongerCount() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        grant(a, PROJECT_A1, r.cameraId(), "SUB");
        grant(a, PROJECT_A1, r.cameraId(), "SUB");
        advance(Duration.ofMinutes(31));
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201);
    }

    @Test
    void aGrantThatNeverConnectedStopsHoldingASlotOnceTheTokenCanNoLongerStartAnything() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201); // e.g. a page that was reloaded before connecting
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("both slots are held while the tokens can still start").isEqualTo(429);

        advance(Duration.ofMinutes(5).plusSeconds(1)); // the start window (token-ttl) is over; the sessions themselves last 30 minutes
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("the abandoned grants no longer hold capacity").isEqualTo(201);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).isEqualTo(201);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("but the new ones do").isEqualTo(429);
    }

    @Test
    void aSessionThatDidConnectKeepsItsSlotUntilItEndsAndEndingItFreesTheSlot() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res first = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        TestHttp.Res second = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(webhook(read((String) first.at("data.token"), (String) first.at("data.path"))).status()).isEqualTo(200);
        assertThat(webhook(read((String) second.at("data.token"), (String) second.at("data.path"))).status()).isEqualTo(200);

        advance(Duration.ofMinutes(6)); // past the start window, well inside the 30-minute session
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("connected sessions still count").isEqualTo(429);

        assertThat(a.send("DELETE", "/api/projects/" + PROJECT_A1 + "/cameras/" + r.cameraId() + "/stream-sessions/" + first.at("data.sessionId"), null, Map.of()).status()).isEqualTo(200);
        assertThat(grant(a, PROJECT_A1, r.cameraId(), "SUB").status()).as("a viewer who left (the pagehide call) frees the slot at once").isEqualTo(201);
    }

    @Test
    void theSweeperStillEndsSessionsWhoseTimeIsUpEvenIfNoViewerEverSaidGoodbye() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(webhook(read((String) g.at("data.token"), (String) g.at("data.path"))).status()).isEqualTo(200);
        advance(Duration.ofMinutes(31));
        sweeper.run();
        assertThat(countWhere("select count(*) from liveview.stream_sessions where ended_at is not null")).isEqualTo(1);
    }

    @Test
    void grantRequestsAreRateLimitedPerUser() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        int last = 0;
        for (int i = 0; i < 31; i++) last = grant(a, PROJECT_A1, r.cameraId(), "ULTRA").status(); // cheap invalid requests still count
        assertThat(last).isEqualTo(429);
    }

    // ------------------------------------------------------------------ ending and reporting

    @Test
    void theOwnerEndsASessionOnceAndOnlyTheOwnerCan() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res g = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        String url = sessionsUrl(r.cameraId()) + "/" + g.at("data.sessionId");
        assertThat(customerB().send("DELETE", url, null, Map.of()).status()).as("another customer").isEqualTo(404);
        assertThat(admin().send("DELETE", url, null, Map.of()).status()).as("not even an admin ends someone else's view this way").isEqualTo(404);
        assertThat(a.send("DELETE", url, null, Map.of()).status()).isEqualTo(200);
        assertThat(a.send("DELETE", url, null, Map.of()).status()).as("ending twice is harmless").isEqualTo(200);
        assertThat(auditActions().stream().filter("STREAM_SESSION_ENDED"::equals).count()).isEqualTo(1);
        assertThat(countWhere("select count(*) from liveview.stream_sessions where ended_at is not null")).isEqualTo(1);
    }

    @Test
    void aSessionIdFromAnotherCameraOrProjectIsNotFound() {
        TestHttp admin = admin();
        Rig r1 = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Rig r2 = liveRig(admin, PROJECT_A1, "Back", "CAM 02", "10.8.0.12");
        TestHttp a = customerA();
        TestHttp.Res g = grant(a, PROJECT_A1, r1.cameraId(), "SUB");
        assertThat(a.send("DELETE", sessionsUrl(r2.cameraId()) + "/" + g.at("data.sessionId"), null, Map.of()).status()).isEqualTo(404);
        assertThat(a.send("DELETE", sessionsUrl(r1.cameraId()) + "/" + UUID.randomUUID(), null, Map.of()).status()).isEqualTo(404);
    }

    @Test
    void thePlayerReportsHowTheSessionWent() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res g = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        String url = sessionsUrl(r.cameraId()) + "/" + g.at("data.sessionId") + "/events";
        TestHttp.Res ok = a.post(url, Map.of("outcome", "STARTED", "protocol", "WEBRTC", "startupMs", 840));
        assertThat(ok.status()).isEqualTo(200);
        Map<String, Object> row = jdbc.sql("select protocol::text as protocol, startup_ms, outcome from liveview.stream_sessions").query().singleRow();
        assertThat(row).containsEntry("protocol", "WEBRTC").containsEntry("outcome", "STARTED");
        assertThat(((Number) row.get("startup_ms")).intValue()).isEqualTo(840);
        assertThat(a.post(url, Map.of("outcome", "FALLBACK", "protocol", "HLS")).status()).isEqualTo(200);
        assertThat(jdbc.sql("select protocol::text from liveview.stream_sessions").query(String.class).single()).isEqualTo("HLS");
    }

    @Test
    void reportedValuesAreRestrictedToAFixedList() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res g = grant(a, PROJECT_A1, r.cameraId(), "SUB");
        String url = sessionsUrl(r.cameraId()) + "/" + g.at("data.sessionId") + "/events";
        assertThat(a.post(url, Map.of("outcome", "WORKED<script>", "protocol", "WEBRTC")).status()).isEqualTo(400);
        assertThat(a.post(url, Map.of("outcome", "STARTED", "protocol", "RTMP")).status()).isEqualTo(400);
        assertThat(a.post(url, Map.of("outcome", "STARTED", "protocol", "HLS", "startupMs", -5)).status()).isEqualTo(400);
        assertThat(a.post(url, Map.of("outcome", "STARTED", "protocol", "HLS", "startupMs", 999999)).status()).isEqualTo(400);
        assertThat(countWhere("select count(*) from liveview.stream_sessions where outcome is not null")).isZero();
    }

    @Test
    void onlyTheOwnerCanReportOnASession() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        String url = sessionsUrl(r.cameraId()) + "/" + g.at("data.sessionId") + "/events";
        Map<String, Object> body = Map.of("outcome", "FAILED", "protocol", "HLS");
        assertThat(customerB().post(url, body).status()).isEqualTo(404);
        assertThat(admin().post(url, body).status()).isEqualTo(404);
        assertThat(http().post(url, body).status()).isEqualTo(401);
    }

    @Test
    void writesNeedTheCsrfToken() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        TestHttp.Res g = a.withoutAutoCsrf().post(sessionsUrl(r.cameraId()), Map.of("quality", "SUB"));
        assertThat(g.status()).isEqualTo(403);
        assertThat(g.code()).isEqualTo("CSRF_INVALID");
        assertThat(countWhere("select count(*) from liveview.stream_sessions")).isZero();
    }
}
