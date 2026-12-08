package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * The default setting trusts X-Forwarded-For only from the loopback proxy (these tests connect from 127.0.0.1, so here the
 * connection IS from the trusted proxy). What the proxy reports is the client address that every allow-list sees, which is
 * why the real proxy must overwrite the header and never pass on what a client sent (docs/cctv-phase-c.md section 9).
 */
@TestPropertySource(properties = {
        "liveview.streaming.media.webhook-allowed-ips=10.9.9.9",
        "liveview.streaming.media.gateway-allowed-cidrs=10.99.0.0/16"})
class ForwardedHeaderTrustedProxyTest extends StreamIntegrationTestBase {

    private static final String PATH = "/internal/mediamtx/auth?secret=" + WEBHOOK_SECRET;

    private TestHttp.Res api(Map<String, String> headers) {
        return http().raw("POST", PATH, JsonText.of(Map.of("user", API_USER, "password", API_PASSWORD, "action", "api")), headers);
    }

    @Test
    void theClientAddressTheTrustedProxyReportsIsTheOneThatCounts() {
        assertThat(api(Map.of()).status()).as("the proxy's own address (127.0.0.1) is not in the allow-list").isEqualTo(401);
        assertThat(api(Map.of("X-Forwarded-For", "203.0.113.50")).status()).isEqualTo(401);
        assertThat(api(Map.of("X-Forwarded-For", "10.9.9.9")).status()).as("a reported allowed address is believed").isEqualTo(200);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private org.springframework.core.env.Environment env;

    @Test
    void theShippedDefaultTrustsOnlyLoopbackNotTomcatsWholePrivateRanges() {
        assertThat(env.getProperty("server.tomcat.remoteip.internal-proxies")).isEqualTo("127\\.0\\.0\\.1|::1|0:0:0:0:0:0:0:1");
    }

    @Test
    void theGatewayNetworksFollowTheSameRule() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        String token = agentToken(admin, r.gatewayId());
        assertThat(gatewayConfig(token).status()).as("no forwarded address: the caller is 127.0.0.1, outside 10.99.0.0/16").isEqualTo(401);
        TestHttp.Res viaProxy = http().send("GET", "/api/gateway/config", null, Map.of("Authorization", "Bearer " + token, "X-Forwarded-For", "10.99.1.1"));
        assertThat(viaProxy.status()).isEqualTo(200);
    }
}
