package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * One complete live-viewing flow, then a scan: every secret appears only in the single response that is meant to carry
 * it, and nowhere else (other responses, audit rows, database text, log output).
 */
@ExtendWith(OutputCaptureExtension.class)
class StreamSecretLeakTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    private record Seen(String label, String body, Set<String> mayCarry) {}

    private final List<Seen> seen = new ArrayList<>();

    private TestHttp.Res rec(String label, TestHttp.Res r, String... mayCarry) {
        seen.add(new Seen(label, r.raw() == null ? "" : r.raw(), Set.of(mayCarry)));
        return r;
    }

    @Test
    void everySecretStaysInTheOneResponseThatIsMeantToCarryIt(CapturedOutput output) {
        TestHttp admin = admin();
        TestHttp a = customerA();

        // set up and enable a camera, give its gateway a token
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        admin.put("/api/admin/cameras/" + r.cameraId() + "/credentials/MAIN", Map.of("rtspUrl", RTSP_MAIN)); // refused (main off), must not echo
        rec("enable", admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of()));
        TestHttp.Res tokenRes = rec("agent-token", admin.post("/api/admin/camera-gateways/" + r.gatewayId() + "/token", null), "AGENT");
        String agentToken = (String) tokenRes.at("data.token");

        // the gateway fetches its config (the only response with camera credentials) and reports, including an error text with an address
        rec("gateway-config", gatewayConfig(agentToken), "CAMERA");
        Map<String, Object> bad = new LinkedHashMap<>();
        bad.put("cameraId", r.cameraId());
        bad.put("state", "ERROR");
        bad.put("lastError", "DESCRIBE failed for " + RTSP_SUB);
        rec("heartbeat-error", heartbeat(agentToken, Map.of("agentVersion", "1.0", "cameras", List.of(bad))));
        rec("heartbeat-ready", heartbeat(agentToken, r.cameraId(), "READY"));
        rec("heartbeat-invalid", heartbeat(agentToken, Map.of("cpuPercent", 500, "cameras", List.of(Map.of("cameraId", r.cameraId(), "state", RTSP_SUB)))));

        // the customer opens a stream (the only response with the stream token)
        TestHttp.Res g = rec("grant", grant(a, PROJECT_A1, r.cameraId(), "SUB"), "STREAM");
        String streamToken = (String) g.at("data.token");
        String path = (String) g.at("data.path");
        rec("grant-denied-quality", grant(a, PROJECT_A1, r.cameraId(), "ULTRA"));
        rec("status", status(a, PROJECT_A1, r.cameraId()));
        rec("list", a.get("/api/projects/" + PROJECT_A1 + "/cameras"));
        rec("summary", a.get("/api/projects/" + PROJECT_A1 + "/summary"));

        // MediaMTX asks: allowed, wrong path, wrong secret, api with and without the service account, malformed body
        rec("webhook-allow", webhook(read(streamToken, path)));
        rec("webhook-wrong-path", webhook(read(streamToken, "nope")));
        rec("webhook-wrong-secret", webhookTo("/internal/mediamtx/auth?secret=wrong", JsonText.of(read(streamToken, path))));
        Map<String, Object> api = new LinkedHashMap<>();
        api.put("user", API_USER);
        api.put("password", API_PASSWORD);
        api.put("action", "api");
        rec("webhook-api", webhook(api));
        api.put("password", "bad");
        rec("webhook-api-bad", webhook(api));
        rec("webhook-garbage", webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, "{\"token\":\"" + streamToken + "\", broken"));

        // the player reports, an admin reads everything, then access is taken away
        rec("event", a.post("/api/projects/" + PROJECT_A1 + "/cameras/" + r.cameraId() + "/stream-sessions/" + g.at("data.sessionId") + "/events",
                Map.of("outcome", "STARTED", "protocol", "WEBRTC", "startupMs", 700)));
        rec("admin-cameras", admin.get("/api/admin/cameras"));
        rec("admin-camera", admin.get("/api/admin/cameras/" + r.cameraId()));
        rec("admin-gateways", admin.get("/api/admin/camera-gateways"));
        rec("admin-sites", admin.get("/api/admin/camera-sites"));
        rec("admin-settings", admin.get("/api/admin/camera-settings"));
        rec("audit", admin.get("/api/admin/audit-logs?limit=500"));
        rec("disable", admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", false), Map.of()));
        rec("revoke-gateway", admin.post("/api/admin/camera-gateways/" + r.gatewayId() + "/revoke", null));
        rec("old-token-config", gatewayConfig(agentToken));
        rec("grant-after", grant(a, PROJECT_A1, r.cameraId(), "SUB"));
        sweeper.run();
        sweeper.reconcile();

        // what must never appear anywhere
        byte[] sealed = jdbc.sql("select rtsp_ciphertext from liveview.camera_sources limit 1").query((rs, n) -> rs.getBytes(1)).optional().orElse(new byte[0]);
        List<String> neverAnywhere = new ArrayList<>(List.of(API_PASSWORD, WEBHOOK_SECRET, TURN_SECRET, TEST_CAMERA_KEY));
        if (sealed.length > 0) {
            neverAnywhere.add(Base64.getEncoder().encodeToString(sealed));
            neverAnywhere.add(HexFormat.of().formatHex(sealed));
        }
        Map<String, List<String>> onlyWhereIntended = Map.of(
                "CAMERA", List.of(CAMERA_PASSWORD, "viewer:", "192.168.1.64", "Channels/10", RTSP_SUB, RTSP_MAIN),
                "STREAM", List.of(streamToken),
                "AGENT", List.of(agentToken));

        for (Seen s : seen) {
            for (String secret : neverAnywhere) assertThat(s.body()).as(s.label() + " must not contain a server secret").doesNotContain(secret);
            for (Map.Entry<String, List<String>> e : onlyWhereIntended.entrySet()) {
                if (s.mayCarry().contains(e.getKey())) continue;
                for (String secret : e.getValue()) assertThat(s.body()).as(s.label() + " must not contain a " + e.getKey() + " secret").doesNotContain(secret);
            }
        }
        // the intended carriers do carry theirs (so the scan above is not vacuous)
        assertThat(seen.stream().filter(s -> s.label().equals("gateway-config")).findFirst().orElseThrow().body()).contains(RTSP_SUB);
        assertThat(seen.stream().filter(s -> s.label().equals("grant")).findFirst().orElseThrow().body()).contains(streamToken);
        assertThat(seen.stream().filter(s -> s.label().equals("agent-token")).findFirst().orElseThrow().body()).contains(agentToken);

        // audit rows, the database text of every table that holds streaming data, and the log output
        List<String> everywhere = new ArrayList<>();
        everywhere.add(auditRows().toString());
        everywhere.add(output.getAll());
        for (String table : List.of("stream_sessions", "camera_health", "camera_status_events", "site_gateways", "camera_sites", "cameras")) {
            everywhere.add(jdbc.sql("select coalesce(string_agg(cast(t as text), ' '), '') from liveview." + table + " t").query(String.class).single());
        }
        List<String> noSecretAtAll = new ArrayList<>(neverAnywhere);
        noSecretAtAll.addAll(List.of(CAMERA_PASSWORD, "viewer:", "192.168.1.64", "Channels/10", streamToken, agentToken));
        for (String text : everywhere) for (String secret : noSecretAtAll) assertThat(text).doesNotContain(secret);
    }
}
