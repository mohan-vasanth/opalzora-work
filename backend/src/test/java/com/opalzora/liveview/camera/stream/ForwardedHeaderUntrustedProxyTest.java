package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * A connection from any address other than the configured proxy cannot choose its own client address with a forged
 * X-Forwarded-For: here the proxy is 10.200.0.1 and the tests connect from 127.0.0.1.
 */
@TestPropertySource(properties = {
        "liveview.streaming.media.webhook-allowed-ips=10.9.9.9",
        "liveview.streaming.media.gateway-allowed-cidrs=10.99.0.0/16",
        "server.tomcat.remoteip.internal-proxies=10\\.200\\.0\\.1"})
class ForwardedHeaderUntrustedProxyTest extends StreamIntegrationTestBase {

    private static final String PATH = "/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET;

    @Test
    void aForgedForwardedForIsIgnoredByTheWebhook() {
        String body = JsonText.of(Map.of("user", API_USER, "password", API_PASSWORD, "action", "api"));
        for (String forged : new String[] {"10.9.9.9", "10.9.9.9, 10.200.0.1", "127.0.0.1", "10.200.0.1, 10.9.9.9"}) {
            TestHttp.Res r = http().raw("POST", PATH, body, Map.of("X-Forwarded-For", forged));
            assertThat(r.status()).as("X-Forwarded-For: " + forged).isEqualTo(401);
        }
    }

    @Test
    void aForgedForwardedForIsIgnoredByTheGatewayEndpoints() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String token = agentToken(admin, r.gatewayId());
        TestHttp.Res forged = http().send("GET", "/api/gateway/config", null, Map.of("Authorization", "Bearer " + token, "X-Forwarded-For", "10.99.1.1"));
        assertThat(forged.status()).isEqualTo(401);
        assertThat(heartbeat(token, r.cameraId(), "READY").status()).isEqualTo(401);
    }
}
