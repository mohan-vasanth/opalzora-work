package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** With the allow-lists set to networks this machine is not in, the machine endpoints refuse even correct credentials. */
@TestPropertySource(properties = {
        "liveview.streaming.media.webhook-allowed-ips=10.9.9.9",
        "liveview.streaming.media.gateway-allowed-cidrs=10.99.0.0/16"})
class NetworkRestrictionDeniedTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    /** A ready camera, with the "online and ready" evidence written directly (the gateway endpoints are closed to this machine). */
    private Rig seededLiveRig(TestHttp admin) {
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of());
        jdbc.sql("update liveview.site_gateways set status = 'ONLINE', last_seen_at = :now").param("now", java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)).update();
        jdbc.sql("insert into liveview.camera_health (camera_id, state, checked_at) values (cast(:c as uuid), 'READY', :now)")
                .param("c", r.cameraId()).param("now", java.time.OffsetDateTime.now(java.time.ZoneOffset.UTC)).update();
        return r;
    }

    @Test
    void theWebhookRefusesACallerOutsideItsAllowListEvenWithTheRightSecretAndToken() {
        Rig r = seededLiveRig(admin());
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).as("grants are customer requests, not machine calls").isEqualTo(201);
        TestHttp.Res w = webhook(read((String) g.at("data.token"), (String) g.at("data.path")));
        assertThat(w.status()).isEqualTo(401);
        Map<String, Object> api = Map.of("user", API_USER, "password", API_PASSWORD, "action", "api");
        assertThat(webhook(api).status()).as("not even the service account").isEqualTo(401);
    }

    @Test
    void theGatewayEndpointsRefuseACallerOutsideTheGatewayNetworks() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String token = agentToken(admin, r.gatewayId());
        assertThat(gatewayConfig(token).status()).isEqualTo(401);
        assertThat(heartbeat(token, r.cameraId(), "READY").status()).isEqualTo(401);
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("PENDING");
    }
}
