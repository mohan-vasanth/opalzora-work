package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.camera.media.MediaProperties;
import com.opalzora.liveview.camera.stream.CameraStreamRepository.CameraFacts;
import com.opalzora.liveview.support.MediaPropsFixture;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The status rule on its own: every state and every staleness boundary (gateway 90 s, camera probe 150 s). */
class CameraStatusServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-04T05:00:00Z");
    private static final MediaProperties M = MediaPropsFixture.basic();

    /** A healthy camera: usable gateway online and fresh, sub stream stored, probe READY and fresh. */
    private static CameraFacts healthy() {
        return new CameraFacts(UUID.randomUUID(), UUID.randomUUID(), "Front", true, false, false, "a".repeat(32), UUID.randomUUID(), "ONLINE",
                NOW.minusSeconds(10), "10.8.0.11", true, false, "READY", NOW.minusSeconds(10));
    }

    private static CameraFacts with(CameraFacts f, String gatewayStatus, Instant lastSeen, boolean subSet, String health, Instant checked, boolean hasGateway) {
        return new CameraFacts(f.id(), f.projectId(), f.name(), f.active(), f.testSource(), f.mainEnabled(), f.gatewayPath(),
                hasGateway ? f.gatewayId() : null, gatewayStatus, lastSeen, f.tunnelIp(), subSet, f.mainSet(), health, checked);
    }

    private static String state(CameraFacts f) {
        return CameraStatusService.derive(f, NOW, M);
    }

    @Test
    void freshEvidenceFromAnOnlineGatewayIsTheOnlyWayToBeReady() {
        assertThat(state(healthy())).isEqualTo("READY");
    }

    @Test
    void noGatewayOrARevokedGatewayOrNoSubStreamIsNotConfigured() {
        CameraFacts h = healthy();
        assertThat(state(with(h, null, null, true, "READY", NOW, false))).isEqualTo("NOT_CONFIGURED");
        assertThat(state(with(h, "REVOKED", NOW, true, "READY", NOW, true))).isEqualTo("NOT_CONFIGURED");
        assertThat(state(with(h, "ONLINE", NOW, false, "READY", NOW, true))).isEqualTo("NOT_CONFIGURED");
    }

    @Test
    void aGatewayThatIsNotOnlineOrHasNeverReportedIsOffline() {
        CameraFacts h = healthy();
        assertThat(state(with(h, "PENDING", null, true, "READY", NOW, true))).isEqualTo("OFFLINE");
        assertThat(state(with(h, "OFFLINE", NOW.minusSeconds(5), true, "READY", NOW, true))).isEqualTo("OFFLINE");
        assertThat(state(with(h, "ONLINE", null, true, "READY", NOW, true))).isEqualTo("OFFLINE");
    }

    @Test
    void theGatewayHeartbeatIsFreshForExactlyNinetySeconds() {
        CameraFacts h = healthy();
        assertThat(state(with(h, "ONLINE", NOW.minusSeconds(90), true, "READY", NOW, true))).as("exactly 90 s old").isEqualTo("READY");
        assertThat(state(with(h, "ONLINE", NOW.minusSeconds(91), true, "READY", NOW, true))).as("91 s old").isEqualTo("OFFLINE");
    }

    @Test
    void theCameraProbeIsFreshForExactlyOneHundredFiftySeconds() {
        CameraFacts h = healthy();
        assertThat(state(with(h, "ONLINE", NOW, true, "READY", NOW.minusSeconds(150), true))).as("exactly 150 s old").isEqualTo("READY");
        assertThat(state(with(h, "ONLINE", NOW, true, "READY", NOW.minusSeconds(151), true))).as("151 s old").isEqualTo("OFFLINE");
    }

    @Test
    void noProbeAtAllIsNeverTreatedAsReady() {
        CameraFacts h = healthy();
        assertThat(state(with(h, "ONLINE", NOW, true, null, null, true))).isEqualTo("OFFLINE");
        assertThat(state(with(h, "ONLINE", NOW, true, "READY", null, true))).isEqualTo("OFFLINE");
    }

    @Test
    void aFreshProbeReportsItsOwnState() {
        CameraFacts h = healthy();
        assertThat(state(with(h, "ONLINE", NOW, true, "ERROR", NOW, true))).isEqualTo("ERROR");
        assertThat(state(with(h, "ONLINE", NOW, true, "OFFLINE", NOW, true))).isEqualTo("OFFLINE");
        assertThat(state(with(h, "ONLINE", NOW, true, "NOT_CONFIGURED", NOW, true))).isEqualTo("NOT_CONFIGURED");
        assertThat(state(with(h, "ONLINE", NOW, true, "SOMETHING_ELSE", NOW, true))).isEqualTo("OFFLINE");
    }

    @Test
    void aStaleErrorProbeIsNotReportedAsAFreshError() {
        CameraFacts h = healthy();
        assertThat(state(with(h, "ONLINE", NOW, true, "ERROR", NOW.minusSeconds(400), true))).isEqualTo("OFFLINE");
    }
}
