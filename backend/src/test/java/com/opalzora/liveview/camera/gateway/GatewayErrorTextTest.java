package com.opalzora.liveview.camera.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** Free text from a gateway may contain a camera address with its password; none of it may be stored. */
class GatewayErrorTextTest {

    @Test
    void anAddressInsideTheTextIsRemoved() {
        String out = GatewayAgentService.sanitize("DESCRIBE failed for rtsp://viewer:Sup3rSecret@192.168.1.64:554/Streaming/Channels/101 (401)");
        assertThat(out).doesNotContain("Sup3rSecret").doesNotContain("viewer").doesNotContain("192.168.1.64").contains("[address hidden]").contains("(401)");
    }

    @Test
    void secureAddressesAndSeveralAddressesAreAllRemoved() {
        String out = GatewayAgentService.sanitize("tried RTSPS://u:p@cam1/x then rtsp://u2:p2@cam2/y");
        assertThat(out).doesNotContain("p2").doesNotContain("cam1").doesNotContain("cam2").isEqualTo("tried [address hidden] then [address hidden]");
    }

    @Test
    void controlCharactersAreDroppedAndLongTextIsCut() {
        assertThat(GatewayAgentService.sanitize("line1\nline2\u0000x")).doesNotContain("\n").doesNotContain("\u0000");
        assertThat(GatewayAgentService.sanitize("x".repeat(1000))).hasSize(300);
    }

    @Test
    void emptyTextBecomesNull() {
        assertThat(GatewayAgentService.sanitize("   ")).isNull();
        assertThat(GatewayAgentService.sanitize("\n\t")).isNull();
    }

    @Test
    void ordinaryMessagesPassThroughUnchanged() {
        assertThat(GatewayAgentService.sanitize("connection timed out after 10 s")).isEqualTo("connection timed out after 10 s");
    }
}
