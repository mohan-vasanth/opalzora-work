package com.opalzora.liveview.camera.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.camera.stream.StreamTokenService;
import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The site gateway's side: agent token, camera config (the only place addresses are decrypted) and heartbeat. */
class GatewayAgentTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> cams(TestHttp.Res r) {
        return (List<Map<String, Object>>) r.at("data.cameras");
    }

    // ------------------------------------------------------------------ the token

    @Test
    void anAdminIssuesAnAgentTokenOnceAndOnlyItsHashIsStored() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res t = admin.post("/api/admin/camera-gateways/" + r.gatewayId() + "/token", null);
        assertThat(t.status()).isEqualTo(200);
        assertThat(t.headers().firstValue("Cache-Control")).hasValue("no-store");
        String token = (String) t.at("data.token");
        assertThat(token).matches("^lvgw_[A-Za-z0-9_-]{43}$");
        byte[] stored = jdbc.sql("select agent_token_hash from liveview.site_gateways").query((rs, n) -> rs.getBytes(1)).single();
        assertThat(stored).isEqualTo(StreamTokenService.sha256(token)).hasSize(32);
        assertThat(auditActions()).contains("GATEWAY_TOKEN_ISSUED");
        assertThat(auditRows().toString()).doesNotContain(token);
        // no later read of the gateway shows it
        assertThat(admin.get("/api/admin/camera-gateways/" + r.gatewayId()).raw()).doesNotContain(token).doesNotContain("agentToken").doesNotContain("agent_token");
        assertThat(admin.get("/api/admin/camera-gateways").raw()).doesNotContain(token);
    }

    @Test
    void aNewTokenReplacesTheOldOneImmediately() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String second = agentToken(admin, r.gatewayId());
        assertThat(gatewayConfig(r.agentToken()).status()).as("the old token").isEqualTo(401);
        assertThat(gatewayConfig(second).status()).isEqualTo(200);
    }

    @Test
    void onlyAdminsMayIssueATokenAndItNeedsCsrfAndAKnownUsableGateway() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String url = "/api/admin/camera-gateways/" + r.gatewayId() + "/token";
        assertThat(customerA().post(url, null).status()).isEqualTo(403);
        assertThat(http().post(url, null).status()).isEqualTo(401);
        TestHttp.Res noCsrf = admin().withoutAutoCsrf().post(url, null);
        assertThat(noCsrf.status()).isEqualTo(403);
        assertThat(noCsrf.code()).isEqualTo("CSRF_INVALID");
        assertThat(admin.post("/api/admin/camera-gateways/" + UUID.randomUUID() + "/token", null).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/camera-gateways/not-a-uuid/token", null).status()).isEqualTo(404);
        admin.post("/api/admin/camera-gateways/" + r.gatewayId() + "/revoke", null);
        assertThat(admin.post(url, null).status()).as("a revoked gateway gets no token").isEqualTo(409);
        assertThat(jdbc.sql("select agent_token_hash is null from liveview.site_gateways").query(Boolean.class).single()).isTrue();
    }

    @Test
    void aRevokedGatewaysTokenStopsWorking() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(gatewayConfig(r.agentToken()).status()).isEqualTo(200);
        admin.post("/api/admin/camera-gateways/" + r.gatewayId() + "/revoke", null);
        assertThat(gatewayConfig(r.agentToken()).status()).isEqualTo(401);
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(401);
        assertThat(jdbc.sql("select agent_token_hash is null from liveview.site_gateways").query(Boolean.class).single()).as("the hash is wiped").isTrue();
    }

    // ------------------------------------------------------------------ who may call the machine endpoints

    @Test
    void theGatewayEndpointsRefuseEveryoneWithoutAValidAgentToken() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(gatewayConfig(null).status()).isEqualTo(401);
        assertThat(gatewayConfig("lvgw_" + "a".repeat(43)).status()).isEqualTo(401);
        assertThat(gatewayConfig("lvgw_short").status()).isEqualTo(401);
        assertThat(gatewayConfig(r.agentToken().substring(5)).status()).as("without the prefix").isEqualTo(401);
        assertThat(http().send("GET", "/api/gateway/config", null, Map.of("Authorization", "Basic " + r.agentToken())).status()).isEqualTo(401);
        assertThat(http().send("GET", "/api/gateway/config", null, Map.of("Authorization", "bearer")).status()).isEqualTo(401);
        // a signed-in browser user, even an admin, is not a gateway
        assertThat(customerA().get("/api/gateway/config").status()).isEqualTo(403);
        assertThat(admin().get("/api/gateway/config").status()).isEqualTo(403);
        assertThat(customerA().post("/api/gateway/heartbeat", Map.of()).status()).isEqualTo(403);
    }

    @Test
    void anAgentTokenIsUselessOnEveryOtherEndpoint() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        for (String url : List.of("/api/admin/cameras", "/api/admin/camera-gateways", "/api/projects/" + PROJECT_A1 + "/cameras", "/api/auth/me",
                "/api/projects/" + PROJECT_A1 + "/cameras/" + r.cameraId() + "/status")) {
            assertThat(http().send("GET", url, null, bearer(r.agentToken())).status()).as(url).isEqualTo(401);
        }
        assertThat(http().send("POST", "/api/projects/" + PROJECT_A1 + "/cameras/" + r.cameraId() + "/stream-sessions", Map.of("quality", "SUB"), bearer(r.agentToken())).status())
                .isIn(401, 403);
    }

    @Test
    void theGatewayEndpointsNeedNoCsrfTokenBecauseTheyCarryNoCookie() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
    }

    // ------------------------------------------------------------------ config: the only decrypt path

    @Test
    void theConfigCarriesTheDecryptedAddressOfThisGatewaysEnabledCamerasAndNothingElse() {
        TestHttp admin = admin();
        Rig mine = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Rig other = liveRig(admin, PROJECT_A1, "Back", "CAM 02", "10.8.0.12");
        rig(admin, PROJECT_A1, "Idle", "CAM 03", "10.8.0.13"); // disabled, own gateway
        TestHttp.Res c = gatewayConfig(mine.agentToken());
        assertThat(c.status()).isEqualTo(200);
        assertThat(c.headers().firstValue("Cache-Control")).hasValue("no-store");
        assertThat(c.at("data.gatewayId")).isEqualTo(mine.gatewayId());
        assertThat(c.at("data.generatedAt")).isNotNull();
        List<Map<String, Object>> cameras = cams(c);
        assertThat(cameras).hasSize(1);
        assertThat(cameras.get(0)).containsEntry("cameraId", mine.cameraId()).containsEntry("path", mine.slug() + "-sub")
                .containsEntry("kind", "SUB").containsEntry("sourceUrl", RTSP_SUB);
        assertThat(c.raw()).doesNotContain(other.cameraId()).doesNotContain(other.slug());
        assertThat(cams(gatewayConfig(other.agentToken() == null ? agentToken(admin, other.gatewayId()) : other.agentToken())).get(0))
                .containsEntry("cameraId", other.cameraId());
    }

    @Test
    void theMainStreamAddressIsDeliveredOnlyWhenTheMainStreamIsOn() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        admin.put("/api/admin/cameras/" + r.cameraId() + "/credentials/SUB", Map.of("rtspUrl", RTSP_SUB));
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("name", "Front");
        edit.put("identifier", "CAM 01");
        edit.put("siteId", r.siteId());
        edit.put("gatewayId", r.gatewayId());
        edit.put("mainEnabled", true);
        admin.put("/api/admin/cameras/" + r.cameraId(), edit);
        admin.put("/api/admin/cameras/" + r.cameraId() + "/credentials/MAIN", Map.of("rtspUrl", RTSP_MAIN));
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of());
        String token = agentToken(admin, r.gatewayId());
        List<Map<String, Object>> both = cams(gatewayConfig(token));
        assertThat(both).extracting(m -> m.get("kind")).containsExactly("MAIN", "SUB");
        assertThat(both).filteredOn(m -> "MAIN".equals(m.get("kind"))).extracting(m -> m.get("sourceUrl")).containsExactly(RTSP_MAIN);
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", false), Map.of());
        edit.put("mainEnabled", false);
        admin.put("/api/admin/cameras/" + r.cameraId(), edit);
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of());
        assertThat(cams(gatewayConfig(token))).extracting(m -> m.get("kind")).containsExactly("SUB");
    }

    @Test
    void fetchingTheConfigIsAuditedByCountNeverByContent() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        gatewayConfig(r.agentToken());
        String details = auditRows().stream().filter(a -> "GATEWAY_CONFIG_FETCHED".equals(a.get("action"))).map(a -> String.valueOf(a.get("details"))).findFirst().orElse("");
        assertThat(details).contains("\"cameras\"").doesNotContain(CAMERA_PASSWORD).doesNotContain("rtsp").doesNotContain("192.168.1.64");
    }

    @Test
    void anAddressThatCannotBeRecoveredIsSkippedWithoutBreakingTheOthers() {
        TestHttp admin = admin();
        Rig good = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Rig bad = rig(admin, PROJECT_A1, "Back", "CAM 02", "10.8.0.12");
        admin.send("PATCH", "/api/admin/cameras/" + bad.cameraId() + "/status", Map.of("active", true), Map.of());
        // both cameras are on the SAME gateway for this check
        jdbc.sql("update liveview.cameras set site_id = cast(:s as uuid), gateway_id = cast(:g as uuid) where id = cast(:c as uuid)")
                .param("s", good.siteId()).param("g", good.gatewayId()).param("c", bad.cameraId()).update();
        jdbc.sql("update liveview.camera_sources set key_version = 9 where camera_id = cast(:c as uuid)").param("c", bad.cameraId()).update();
        TestHttp.Res c = gatewayConfig(good.agentToken());
        assertThat(c.status()).isEqualTo(200);
        assertThat(cams(c)).extracting(m -> m.get("cameraId")).containsExactly(good.cameraId());
    }

    @Test
    void theConfigIsRateLimitedPerGateway() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        int last = 0;
        for (int i = 0; i < 13; i++) last = gatewayConfig(r.agentToken()).status();
        assertThat(last).isEqualTo(429);
    }

    // ------------------------------------------------------------------ heartbeat

    @Test
    void aHeartbeatMarksTheGatewayOnlineAndStoresItsMetricsAndTheCameraProbe() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String token = agentToken(admin, r.gatewayId());
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("PENDING");
        Map<String, Object> cam = new LinkedHashMap<>();
        cam.put("cameraId", r.cameraId());
        cam.put("state", "READY");
        cam.put("codec", "H265");
        cam.put("width", 2560);
        cam.put("height", 1440);
        cam.put("fps", 15.5);
        cam.put("bitrateKbps", 3200);
        TestHttp.Res hb = heartbeat(token, Map.of("agentVersion", "1.4.2", "cpuPercent", 33, "ramPercent", 55, "diskPercent", 61,
                "wgHandshakeAgeSeconds", 14, "uplinkLatencyMs", 48, "cameras", List.of(cam)));
        assertThat(hb.status()).isEqualTo(204);
        Map<String, Object> g = jdbc.sql("select status::text as status, agent_version, cpu_percent, ram_percent, disk_percent, wg_handshake_age_seconds, uplink_latency_ms, last_seen_at from liveview.site_gateways")
                .query().singleRow();
        assertThat(g).containsEntry("status", "ONLINE").containsEntry("agent_version", "1.4.2");
        assertThat(((Number) g.get("cpu_percent")).intValue()).isEqualTo(33);
        assertThat(((Number) g.get("ram_percent")).intValue()).isEqualTo(55);
        assertThat(((Number) g.get("disk_percent")).intValue()).isEqualTo(61);
        assertThat(((Number) g.get("wg_handshake_age_seconds")).intValue()).isEqualTo(14);
        assertThat(((Number) g.get("uplink_latency_ms")).intValue()).isEqualTo(48);
        assertThat(g.get("last_seen_at")).isNotNull();
        Map<String, Object> h = jdbc.sql("select state::text as state, measured_codec::text as codec, measured_width, measured_height, measured_fps, measured_bitrate_kbps, consecutive_failures, last_ok_at from liveview.camera_health")
                .query().singleRow();
        assertThat(h).containsEntry("state", "READY").containsEntry("codec", "H265");
        assertThat(((Number) h.get("measured_width")).intValue()).isEqualTo(2560);
        assertThat(((Number) h.get("measured_bitrate_kbps")).intValue()).isEqualTo(3200);
        assertThat(((Number) h.get("consecutive_failures")).intValue()).isZero();
        assertThat(h.get("last_ok_at")).isNotNull();
    }

    @Test
    void stateChangesAreRecordedOnceAndFailuresAreCounted() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        heartbeat(r.agentToken(), r.cameraId(), "READY"); // unchanged: no new event
        heartbeat(r.agentToken(), r.cameraId(), "ERROR");
        heartbeat(r.agentToken(), r.cameraId(), "ERROR");
        assertThat(((Number) jdbc.sql("select consecutive_failures from liveview.camera_health").query().singleRow().get("consecutive_failures")).intValue()).isEqualTo(2);
        heartbeat(r.agentToken(), r.cameraId(), "READY");
        List<Map<String, Object>> events = jdbc.sql("select from_state::text as f, to_state::text as t from liveview.camera_status_events order by id").query().listOfRows();
        assertThat(events).extracting(e -> e.get("t")).containsExactly("READY", "ERROR", "READY");
        assertThat(events.get(0).get("f")).isNull();
        assertThat(((Number) jdbc.sql("select consecutive_failures from liveview.camera_health").query().singleRow().get("consecutive_failures")).intValue()).isZero();
    }

    @Test
    void aGatewayCanOnlyReportOnItsOwnCameras() {
        TestHttp admin = admin();
        Rig mine = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Rig other = rig(admin, PROJECT_A1, "Back", "CAM 02", "10.8.0.12");
        List<Object> reports = new ArrayList<>();
        reports.add(Map.of("cameraId", other.cameraId(), "state", "READY"));
        reports.add(Map.of("cameraId", UUID.randomUUID().toString(), "state", "READY"));
        assertThat(heartbeat(mine.agentToken(), Map.of("cameras", reports)).status()).isEqualTo(204);
        assertThat(countWhere("select count(*) from liveview.camera_health where camera_id = cast('" + other.cameraId() + "' as uuid)")).isZero();
        assertThat(countWhere("select count(*) from liveview.camera_health")).as("only our own camera has a probe").isEqualTo(1);
    }

    @Test
    void anAddressInsideAnErrorTextIsNeverStored() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Map<String, Object> cam = new LinkedHashMap<>();
        cam.put("cameraId", r.cameraId());
        cam.put("state", "ERROR");
        cam.put("lastError", "DESCRIBE failed for " + RTSP_SUB + " status 401");
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", List.of(cam))).status()).isEqualTo(204);
        String stored = jdbc.sql("select last_error from liveview.camera_health").query(String.class).single();
        assertThat(stored).contains("[address hidden]").contains("status 401").doesNotContain(CAMERA_PASSWORD).doesNotContain("192.168.1.64");
        assertThat(jdbc.sql("select detail from liveview.camera_status_events order by id desc limit 1").query(String.class).single()).doesNotContain(CAMERA_PASSWORD);
    }

    @Test
    void invalidHeartbeatsAreRejectedWholesale() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String id = r.cameraId();
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", List.of(Map.of("cameraId", id, "state", "ALIVE")))).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", List.of(Map.of("state", "READY")))).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("cpuPercent", 101)).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("cpuPercent", -1)).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", List.of(Map.of("cameraId", id, "state", "READY", "width", 0)))).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", List.of(Map.of("cameraId", id, "state", "READY", "fps", 0)))).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", List.of(Map.of("cameraId", id, "state", "READY", "codec", "VP9")))).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), Map.of("agentVersion", "v".repeat(41))).status()).isEqualTo(400);
        List<Object> tooMany = new ArrayList<>();
        for (int i = 0; i < 201; i++) tooMany.add(Map.of("cameraId", UUID.randomUUID().toString(), "state", "READY"));
        assertThat(heartbeat(r.agentToken(), Map.of("cameras", tooMany)).status()).isEqualTo(400);
        assertThat(heartbeat(r.agentToken(), "not json").status()).isBetween(400, 499);
    }

    @Test
    void heartbeatsAreRateLimitedPerGateway() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        int last = 0;
        for (int i = 0; i < 21; i++) last = heartbeat(r.agentToken(), Map.of("agentVersion", "1")).status();
        assertThat(last).isEqualTo(429);
    }
}
