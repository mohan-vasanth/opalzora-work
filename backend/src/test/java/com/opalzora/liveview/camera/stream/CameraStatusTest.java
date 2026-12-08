package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The real camera status endpoint and the Home summary that uses it. */
class CameraStatusTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    private String stateOf(TestHttp who, String projectId, String cameraId) {
        TestHttp.Res r = status(who, projectId, cameraId);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        return (String) r.at("data.state");
    }

    @Test
    void aCameraWithFreshEvidenceIsReadyAndTheAnswerHasTheDocumentedShape() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res res = status(customerA(), PROJECT_A1, r.cameraId());
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.at("data.state")).isEqualTo("READY");
        assertThat(res.at("data.cameraId")).isEqualTo(r.cameraId());
        assertThat(res.at("data.withinViewingHours")).isEqualTo(true);
        assertThat(new java.util.ArrayList<Object>(((Map<?, ?>) res.at("data.viewingHours")).keySet())).containsExactlyInAnyOrder("start", "end", "timezone");
        assertThat(Instant.parse((String) res.at("data.checkedAt"))).isBetween(now().minusSeconds(30), now().plusSeconds(30));
        // nothing internal leaks into a status answer
        assertThat(res.raw()).doesNotContain(r.slug()).doesNotContain("rtsp").doesNotContain(CAMERA_PASSWORD).doesNotContain(r.tunnelIp());
    }

    @Test
    void anEnabledCameraWhoseGatewayHasNeverReportedIsOfflineNotReady() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", true), Map.of());
        assertThat(stateOf(customerA(), PROJECT_A1, r.cameraId())).isEqualTo("OFFLINE");
    }

    @Test
    void aCameraWithoutAGatewayIsNotConfigured() {
        TestHttp admin = admin();
        TestHttp.Res cam = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", Map.of("name", "Demo", "identifier", "TEST 1", "testSource", true));
        String id = (String) cam.at("data.id");
        admin.send("PATCH", "/api/admin/cameras/" + id + "/status", Map.of("active", true), Map.of());
        assertThat(stateOf(customerA(), PROJECT_A1, id)).isEqualTo("NOT_CONFIGURED");
    }

    @Test
    void theStatusFollowsWhatTheGatewayReports() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "ERROR").status()).isEqualTo(204);
        assertThat(stateOf(a, PROJECT_A1, r.cameraId())).isEqualTo("ERROR");
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "OFFLINE").status()).isEqualTo(204);
        assertThat(stateOf(a, PROJECT_A1, r.cameraId())).isEqualTo("OFFLINE");
        assertThat(heartbeat(r.agentToken(), r.cameraId(), "READY").status()).isEqualTo(204);
        assertThat(stateOf(a, PROJECT_A1, r.cameraId())).isEqualTo("READY");
    }

    @Test
    void aSilentGatewayTurnsEveryCameraOfflineAfterNinetySeconds() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        advance(Duration.ofSeconds(80));
        assertThat(stateOf(a, PROJECT_A1, r.cameraId())).isEqualTo("READY");
        advance(Duration.ofSeconds(11)); // 91 s since the heartbeat
        assertThat(stateOf(a, PROJECT_A1, r.cameraId())).isEqualTo("OFFLINE");
    }

    @Test
    void aCameraProbeOlderThanOneHundredFiftySecondsIsNotTrustedEvenWhileTheGatewayKeepsReporting() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        advance(Duration.ofSeconds(80));
        assertThat(heartbeat(r.agentToken(), Map.of("agentVersion", "1.0.0", "cameras", List.of())).status()).isEqualTo(204); // gateway alive, no camera news
        advance(Duration.ofSeconds(80)); // probe now 160 s old, gateway 80 s old
        assertThat(stateOf(a, PROJECT_A1, r.cameraId())).isEqualTo("OFFLINE");
    }

    @Test
    void outsideViewingHoursIsReportedSeparatelyFromTheCameraState() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        closeHoursNow(PROJECT_A1);
        TestHttp.Res res = status(customerA(), PROJECT_A1, r.cameraId());
        assertThat(res.status()).isEqualTo(200);
        assertThat(res.at("data.state")).isEqualTo("READY");
        assertThat(res.at("data.withinViewingHours")).isEqualTo(false);
    }

    @Test
    void aDisabledCameraAndAnUnknownOneAreNotFound() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11"); // created disabled
        assertThat(status(customerA(), PROJECT_A1, r.cameraId()).status()).isEqualTo(404);
        assertThat(status(customerA(), PROJECT_A1, UUID.randomUUID().toString()).status()).isEqualTo(404);
        assertThat(customerA().get("/api/projects/" + PROJECT_A1 + "/cameras/not-a-uuid/status").status()).isEqualTo(404);
    }

    @Test
    void anotherCustomerAndMismatchedProjectsGetTheSameNotFound() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp b = customerB();
        TestHttp.Res other = status(b, PROJECT_A1, r.cameraId());
        TestHttp.Res missing = status(b, PROJECT_A1, UUID.randomUUID().toString());
        assertThat(other.status()).isEqualTo(404);
        assertThat(other.code()).isEqualTo(missing.code());
        // a camera id that belongs to a different project of the same customer
        assertThat(status(customerA(), PROJECT_A2, r.cameraId()).status()).isEqualTo(404);
        // a customer's own project with another customer's camera id
        Rig bRig = liveRig(admin, PROJECT_B1, "Yard", "CAM 09", "10.8.0.12");
        assertThat(status(customerA(), PROJECT_A1, bRig.cameraId()).status()).isEqualTo(404);
        assertThat(status(b, PROJECT_B1, bRig.cameraId()).status()).isEqualTo(200);
        assertThat(status(http(), PROJECT_A1, r.cameraId()).status()).isEqualTo(401);
    }

    @Test
    void anAdminMayReadAnyProjectsCameraStatus() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(stateOf(admin, PROJECT_A1, r.cameraId())).isEqualTo("READY");
    }

    @Test
    void theHomeSummaryShowsTheRealStatusOfTheFirstEnabledCamera() {
        TestHttp admin = admin();
        TestHttp a = customerA();
        TestHttp.Res none = a.get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(none.at("data.cameraStatus")).isNull();
        assertThat(none.at("data.cameraCount")).isEqualTo(0);
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp.Res res = a.get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(res.at("data.cameraCount")).isEqualTo(1);
        assertThat(res.at("data.cameraStatus.state")).isEqualTo("READY");
        assertThat(res.at("data.cameraStatus.cameraId")).isEqualTo(r.cameraId());
        advance(Duration.ofSeconds(200));
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraStatus.state")).isEqualTo("OFFLINE");
    }
}
