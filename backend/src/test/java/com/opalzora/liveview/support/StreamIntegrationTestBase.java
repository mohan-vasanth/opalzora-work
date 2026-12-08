package com.opalzora.liveview.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.camera.stream.SessionSweeper;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.json.JsonMapper;

/**
 * Real application with live streaming switched ON against a fake central media server, an adjustable clock and the
 * fixtures every streaming test needs (site, gateway, camera, agent token, heartbeats, grants, webhook calls).
 * Nothing here talks to a real media server, camera or Supabase.
 */
@Import(StreamIntegrationTestBase.TestClockConfig.class)
public abstract class StreamIntegrationTestBase extends IntegrationTestBase {

    @TestConfiguration
    static class TestClockConfig {
        @Bean
        @Primary
        MutableClock testClock() {
            return new MutableClock();
        }
    }

    protected static final FakeMediaMtx MEDIA = new FakeMediaMtx();
    protected static final String WEBHOOK_SECRET = "test-webhook-secret-0123456789abcdef-0123456789";
    protected static final String API_USER = "backend-service";
    protected static final String API_PASSWORD = "Api-Pass-Never-Shown-To-Customers-7731";
    protected static final String TURN_SECRET = "turn-shared-secret-never-sent-to-browsers";
    protected static final String CAMERA_PASSWORD = "Cam-Pw-Zq7-Distinct-4418";
    protected static final String RTSP_SUB = "rtsp://viewer:" + CAMERA_PASSWORD + "@192.168.1.64:554/Streaming/Channels/102";
    protected static final String RTSP_MAIN = "rtsp://viewer:" + CAMERA_PASSWORD + "@192.168.1.64:554/Streaming/Channels/101";
    protected static final JsonMapper JSON = JsonMapper.builder().build();

    @DynamicPropertySource
    static void streaming(DynamicPropertyRegistry r) {
        r.add("liveview.streaming.enabled", () -> "true");
        r.add("liveview.streaming.sweeper-interval-ms", () -> "3600000"); // the schedule never fires during a test; tests call run()
        r.add("liveview.streaming.media.api-url", MEDIA::baseUrl);
        r.add("liveview.streaming.media.api-user", () -> API_USER);
        r.add("liveview.streaming.media.api-password", () -> API_PASSWORD);
        r.add("liveview.streaming.media.whep-base-url", () -> "https://stream.example.test:8889/");
        r.add("liveview.streaming.media.hls-base-url", () -> "https://stream.example.test:8888");
        r.add("liveview.streaming.media.webhook-secret", () -> WEBHOOK_SECRET);
        r.add("liveview.streaming.media.max-sessions-per-user", () -> "2");
        r.add("liveview.streaming.media.max-sessions-per-camera", () -> "3");
        r.add("liveview.streaming.media.ice.stun-urls", () -> "stun:stun.example.test:3478");
        r.add("liveview.streaming.media.ice.turn-urls", () -> "turns:turn.example.test:443?transport=tcp");
        r.add("liveview.streaming.media.ice.turn-secret", () -> TURN_SECRET);
    }

    @Autowired
    protected MutableClock clock;

    @Autowired
    protected SessionSweeper sweeper;

    @BeforeEach
    void resetStreamingState() {
        clock.reset();
        MEDIA.reset();
    }

    // ------------------------------------------------------------------ people

    protected TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    protected TestHttp customerA() {
        return signedIn("customer.a@opalzora.test");
    }

    protected TestHttp customerB() {
        return signedIn("customer.b@opalzora.test");
    }

    // ------------------------------------------------------------------ rig: site, gateway, camera, address

    /** A camera wired up the way an admin would, plus (for live rigs) the gateway's agent token. */
    protected record Rig(String siteId, String gatewayId, String cameraId, String slug, String tunnelIp, String agentToken) {}

    /** Site, gateway and a disabled camera with a stored sub-stream address. Returns without enabling. */
    protected Rig rig(TestHttp admin, String projectId, String name, String identifier, String tunnelIp) {
        TestHttp.Res site = admin.post("/api/admin/camera-sites", Map.of("name", "Site " + name, "connectionType", "BROADBAND"));
        assertThat(site.status()).as(site.raw()).isEqualTo(201);
        String siteId = (String) site.at("data.id");
        TestHttp.Res gw = admin.post("/api/admin/camera-sites/" + siteId + "/gateways", Map.of("name", "Gateway " + name, "tunnelIp", tunnelIp));
        assertThat(gw.status()).as(gw.raw()).isEqualTo(201);
        String gatewayId = (String) gw.at("data.id");
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("identifier", identifier);
        body.put("siteId", siteId);
        body.put("gatewayId", gatewayId);
        TestHttp.Res cam = admin.post("/api/admin/projects/" + projectId + "/cameras", body);
        assertThat(cam.status()).as(cam.raw()).isEqualTo(201);
        String cameraId = (String) cam.at("data.id");
        assertThat(admin.put("/api/admin/cameras/" + cameraId + "/credentials/SUB", Map.of("rtspUrl", RTSP_SUB)).status()).isEqualTo(200);
        String slug = jdbc.sql("select gateway_path from liveview.cameras where id = cast(:c as uuid)").param("c", cameraId).query(String.class).single();
        return new Rig(siteId, gatewayId, cameraId, slug, tunnelIp, null);
    }

    /** A rig that is enabled, has an agent token, and has just reported READY: ready for a customer to watch. */
    protected Rig liveRig(TestHttp admin, String projectId, String name, String identifier, String tunnelIp) {
        Rig r = rig(admin, projectId, name, identifier, tunnelIp);
        assertThat(admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of()).status()).isEqualTo(200);
        Rig live = new Rig(r.siteId(), r.gatewayId(), r.cameraId(), r.slug(), r.tunnelIp(), agentToken(admin, r.gatewayId()));
        assertThat(heartbeat(live.agentToken(), live.cameraId(), "READY").status()).isEqualTo(204);
        return live;
    }

    protected String agentToken(TestHttp admin, String gatewayId) {
        TestHttp.Res r = admin.post("/api/admin/camera-gateways/" + gatewayId + "/token", null);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return (String) r.at("data.token");
    }

    // ------------------------------------------------------------------ gateway agent calls

    protected TestHttp.Res heartbeat(String token, String cameraId, String state) {
        Map<String, Object> cam = new LinkedHashMap<>();
        cam.put("cameraId", cameraId);
        cam.put("state", state);
        if ("READY".equals(state)) {
            cam.put("codec", "H264");
            cam.put("width", 1920);
            cam.put("height", 1080);
            cam.put("fps", 25.0);
            cam.put("bitrateKbps", 1500);
        }
        return heartbeat(token, Map.of("agentVersion", "1.0.0", "cpuPercent", 12, "ramPercent", 40, "diskPercent", 20, "cameras", List.of(cam)));
    }

    protected TestHttp.Res heartbeat(String token, Object body) {
        return http().send("POST", "/api/gateway/heartbeat", body, bearer(token));
    }

    protected TestHttp.Res gatewayConfig(String token) {
        return http().send("GET", "/api/gateway/config", null, bearer(token));
    }

    protected static Map<String, String> bearer(String token) {
        return token == null ? Map.of() : Map.of("Authorization", "Bearer " + token);
    }

    // ------------------------------------------------------------------ customer calls

    protected TestHttp.Res grant(TestHttp who, String projectId, String cameraId, String quality) {
        return who.post("/api/projects/" + projectId + "/cameras/" + cameraId + "/stream-sessions", quality == null ? null : Map.of("quality", quality));
    }

    protected TestHttp.Res status(TestHttp who, String projectId, String cameraId) {
        return who.get("/api/projects/" + projectId + "/cameras/" + cameraId + "/status");
    }

    // ------------------------------------------------------------------ MediaMTX webhook, as MediaMTX would call it

    protected TestHttp.Res webhook(Map<String, Object> body) {
        return webhookTo("/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET, JsonText.of(body));
    }

    protected TestHttp.Res webhookTo(String path, String json) {
        return http().raw("POST", path, json, Map.of());
    }

    protected Map<String, Object> read(String token, String path) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("user", "");
        m.put("password", "");
        m.put("token", token);
        m.put("ip", "203.0.113.7");
        m.put("action", "read");
        m.put("path", path);
        m.put("protocol", "webrtc");
        m.put("id", "11111111-1111-4111-8111-111111111111");
        m.put("query", "");
        m.put("userAgent", "test-browser");
        return m;
    }

    // ------------------------------------------------------------------ small helpers

    /**
     * A fixed-offset time zone in which "now" is about 12:00, so a window of 06:00 to 18:00 contains the current moment
     * with six hours to spare on either side, whatever time of day the test runs, and a test may move the clock forward
     * by a few hours without crossing midnight.
     */
    protected java.time.ZoneId middayZone() {
        int utcHour = clock.instant().atZone(java.time.ZoneOffset.UTC).getHour();
        int offset = 12 - utcHour;
        String id = offset == 0 ? "Etc/GMT" : offset > 0 ? "Etc/GMT-" + offset : "Etc/GMT+" + (-offset);
        return java.time.ZoneId.of(id);
    }

    protected void setHours(String projectId, String start, String end, java.time.ZoneId zone) {
        jdbc.sql("""
                update liveview.projects set viewing_start_time = cast(:s as time), viewing_end_time = cast(:e as time), timezone = :tz
                 where id = cast(:p as uuid)
                """)
                .param("s", start).param("e", end).param("tz", zone.getId()).param("p", projectId).update();
    }

    /** Viewing hours that contain the current moment with a wide margin (see {@link #middayZone()}). */
    protected void openHours(String projectId) {
        setHours(projectId, "06:00", "18:00", middayZone());
    }

    /** A window that does not contain the current moment. */
    protected void closeHoursNow(String projectId) {
        setHours(projectId, "20:00", "21:00", middayZone());
    }

    /** A window that closes roughly {@code d} from now (between d minus a minute and d). */
    protected void hoursClosingIn(String projectId, Duration d) {
        java.time.ZoneId zone = middayZone();
        java.time.LocalTime end = java.time.ZonedDateTime.ofInstant(clock.instant(), zone).toLocalTime().plus(d).withSecond(0).withNano(0);
        setHours(projectId, "06:00", end.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")), zone);
    }

    protected long countWhere(String sql) {
        Long n = jdbc.sql(sql).query(Long.class).single();
        return n == null ? 0 : n;
    }

    protected Instant now() {
        return clock.instant();
    }

    protected void advance(Duration d) {
        clock.advance(d);
    }

    /** Tiny JSON writer so a test can send exactly the body MediaMTX would. */
    public static final class JsonText {
        private JsonText() {}

        public static String of(Object o) {
            return JSON.writeValueAsString(o);
        }
    }
}
