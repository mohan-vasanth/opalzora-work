package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Positive control: allow-lists that do contain this machine let the same calls through. */
@TestPropertySource(properties = {
        "liveview.streaming.media.webhook-allowed-ips=127.0.0.1/32,::1",
        "liveview.streaming.media.gateway-allowed-cidrs=127.0.0.0/8,::1/128"})
class NetworkRestrictionAllowedTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    @Test
    void callersInsideTheAllowListsAreServed() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(gatewayConfig(r.agentToken()).status()).isEqualTo(200);
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(webhook(read((String) g.at("data.token"), (String) g.at("data.path"))).status()).isEqualTo(200);
    }
}
