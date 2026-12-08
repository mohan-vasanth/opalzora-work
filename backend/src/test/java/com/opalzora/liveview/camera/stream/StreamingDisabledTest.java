package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.config.StreamingScheduling;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;

/** The default: streaming OFF. Every new endpoint is inert and no background job exists. */
class StreamingDisabledTest extends IntegrationTestBase {

    @Autowired
    ApplicationContext context;

    @Autowired
    StreamingProperties streaming;

    private static final String WEBHOOK = "/internal/mediamtx/auth?secret=" + "x".repeat(40);

    /** An enabled camera (a test source needs nothing else) in customer A's project. */
    private String enabledCamera(TestHttp admin) {
        TestHttp.Res c = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", Map.of("name", "Demo", "identifier", "TEST 1", "testSource", true));
        String id = (String) c.at("data.id");
        assertThat(admin.send("PATCH", "/api/admin/cameras/" + id + "/status", Map.of("active", true), Map.of()).status()).isEqualTo(200);
        return id;
    }

    @Test
    void streamingIsOffByDefault() {
        assertThat(streaming.enabled()).isFalse();
    }

    @Test
    void thereIsNoBackgroundJobAndNoSweeperWhileStreamingIsOff() {
        assertThat(context.getBeanNamesForType(SessionSweeper.class)).isEmpty();
        assertThat(context.getBeanNamesForType(StreamingScheduling.class)).isEmpty();
        assertThat(context.getBeanNamesForType(ScheduledAnnotationBeanPostProcessor.class)).isEmpty();
    }

    @Test
    void theCustomerStreamEndpointsAreNotFoundEvenForAnEnabledCamera() {
        TestHttp admin = signedIn("admin@opalzora.test");
        String cam = enabledCamera(admin);
        TestHttp a = signedIn("customer.a@opalzora.test");
        String base = "/api/projects/" + PROJECT_A1 + "/cameras/" + cam;
        assertThat(a.get(base + "/status").status()).isEqualTo(404);
        assertThat(a.post(base + "/stream-sessions", Map.of("quality", "SUB")).status()).isEqualTo(404);
        assertThat(a.send("DELETE", base + "/stream-sessions/" + UUID.randomUUID(), null, Map.of()).status()).isEqualTo(404);
        assertThat(a.post(base + "/stream-sessions/" + UUID.randomUUID() + "/events", Map.of("outcome", "STARTED", "protocol", "HLS")).status()).isEqualTo(404);
        assertThat(admin.get(base + "/status").status()).as("not even for an admin").isEqualTo(404);
        assertThat(jdbc.sql("select count(*) from liveview.stream_sessions").query(Long.class).single()).isZero();
    }

    @Test
    void theCustomerCameraListAndHomeShowNothing() {
        TestHttp admin = signedIn("admin@opalzora.test");
        enabledCamera(admin);
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras").at("data")).isEqualTo(java.util.List.of());
        TestHttp.Res summary = a.get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(summary.at("data.cameraCount")).isEqualTo(0);
        assertThat(summary.at("data.cameraStatus")).isNull();
    }

    @Test
    void theMediaWebhookDoesNothingWhateverItIsSent() {
        TestHttp.Res r = http().raw("POST", WEBHOOK, "{\"action\":\"read\",\"token\":\"" + "a".repeat(43) + "\",\"path\":\"p\"}", Map.of());
        assertThat(r.status()).isEqualTo(404);
        assertThat(http().raw("POST", WEBHOOK, "{\"action\":\"api\",\"user\":\"u\",\"password\":\"p\"}", Map.of()).status()).isEqualTo(404);
        assertThat(http().raw("POST", "/internal/mediamtx/auth", "{}", Map.of()).status()).isEqualTo(404);
    }

    @Test
    void theGatewayEndpointsAreInertEvenWithATokenThatWasIssued() {
        TestHttp admin = signedIn("admin@opalzora.test");
        TestHttp.Res site = admin.post("/api/admin/camera-sites", Map.of("name", "Site", "connectionType", "BROADBAND"));
        TestHttp.Res gw = admin.post("/api/admin/camera-sites/" + site.at("data.id") + "/gateways", Map.of("name", "GW", "tunnelIp", "10.8.0.11"));
        TestHttp.Res t = admin.post("/api/admin/camera-gateways/" + gw.at("data.id") + "/token", null);
        assertThat(t.status()).as("an admin can prepare a token in advance").isEqualTo(200);
        String token = (String) t.at("data.token");
        Map<String, String> h = Map.of("Authorization", "Bearer " + token);
        assertThat(http().send("GET", "/api/gateway/config", null, h).status()).isEqualTo(401);
        assertThat(http().send("POST", "/api/gateway/heartbeat", Map.of("agentVersion", "1"), h).status()).isEqualTo(401);
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).as("nothing was recorded").isEqualTo("PENDING");
    }

    @Test
    void adminCameraChangesWorkWithoutAnyMediaServerAndTouchNoSessionData() {
        TestHttp admin = signedIn("admin@opalzora.test");
        String cam = enabledCamera(admin);
        assertThat(admin.send("PATCH", "/api/admin/cameras/" + cam + "/status", Map.of("active", false), Map.of()).status()).isEqualTo(200);
        assertThat(admin.put("/api/admin/cameras/" + cam + "/project", Map.of("projectId", PROJECT_B1)).status()).isEqualTo(200);
        assertThat(admin.post("/api/admin/camera-gateways/" + UUID.randomUUID() + "/revoke", null).status()).isEqualTo(404);
        assertThat(auditActions()).doesNotContain("STREAM_REVOKED", "STREAM_GRANTED", "STREAM_DENIED");
    }
}
