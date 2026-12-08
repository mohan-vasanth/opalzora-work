package com.opalzora.liveview.camera.media;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** The central media server's paths follow the cameras, and never carry a camera credential. */
class PathSyncTest extends StreamIntegrationTestBase {

    @Autowired
    MediaMtxClient client;

    @Autowired
    PathSyncService paths;

    private static Map<String, Object> conf(String source) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("source", source);
        c.put("sourceOnDemand", true);
        return c;
    }

    private void toggle(TestHttp admin, String cameraId, boolean active) {
        assertThat(admin.send("PATCH", "/api/admin/cameras/" + cameraId + "/status", Map.of("active", active), Map.of()).status()).isEqualTo(200);
    }

    @Test
    void enablingACameraCreatesAnOnDemandPathThatPointsAtTheGatewayRelayWithoutCredentials() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).as("a disabled camera has no path").isFalse();
        toggle(admin, r.cameraId(), true);
        String path = r.slug() + "-sub";
        assertThat(MEDIA.hasPath(path)).isTrue();
        Map<String, Object> c = MEDIA.pathConfig(path);
        assertThat(c).containsEntry("source", "rtsp://10.8.0.11:8554/" + path).containsEntry("sourceOnDemand", true)
                .containsEntry("sourceOnDemandStartTimeout", "15s").containsEntry("sourceOnDemandCloseAfter", "20s").containsEntry("rtspTransport", "tcp");
        assertThat(c.toString()).doesNotContain(CAMERA_PASSWORD).doesNotContain("viewer").doesNotContain("192.168.1.64").doesNotContain("@");
    }

    @Test
    void theMainPathExistsOnlyWhenTheMainStreamIsOnAndStored() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("name", "Front");
        edit.put("identifier", "CAM 01");
        edit.put("siteId", r.siteId());
        edit.put("gatewayId", r.gatewayId());
        edit.put("mainEnabled", true);
        admin.put("/api/admin/cameras/" + r.cameraId(), edit);
        toggle(admin, r.cameraId(), false); // no-op, still disabled
        admin.put("/api/admin/cameras/" + r.cameraId() + "/credentials/MAIN", Map.of("rtspUrl", RTSP_MAIN));
        toggle(admin, r.cameraId(), true);
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isTrue();
        assertThat(MEDIA.hasPath(r.slug() + "-main")).isTrue();
        assertThat(MEDIA.pathConfig(r.slug() + "-main")).containsEntry("source", "rtsp://10.8.0.11:8554/" + r.slug() + "-main");
        // turning the main stream off removes its path again, even though its address is still stored
        toggle(admin, r.cameraId(), false);
        edit.put("mainEnabled", false);
        assertThat(admin.put("/api/admin/cameras/" + r.cameraId(), edit).status()).isEqualTo(200);
        toggle(admin, r.cameraId(), true);
        assertThat(MEDIA.hasPath(r.slug() + "-main")).isFalse();
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isTrue();
    }

    @Test
    void disablingRemovesThePathsAndEnablingAgainAddsThem() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        toggle(admin, r.cameraId(), true);
        toggle(admin, r.cameraId(), false);
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isFalse();
        toggle(admin, r.cameraId(), true);
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isTrue();
    }

    @Test
    void changingTheGatewayAddressUpdatesTheSourceOfItsCameras() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        toggle(admin, r.cameraId(), true);
        assertThat(admin.put("/api/admin/camera-gateways/" + r.gatewayId(), Map.of("name", "Gateway Front", "tunnelIp", "10.8.0.55")).status()).isEqualTo(200);
        assertThat(MEDIA.pathConfig(r.slug() + "-sub")).containsEntry("source", "rtsp://10.8.0.55:8554/" + r.slug() + "-sub");
    }

    @Test
    void anUnreachableMediaServerNeverBlocksAnAdminChangeAndTheNextReconcileRepairsIt() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        MEDIA.setUnavailable(true);
        toggle(admin, r.cameraId(), true);
        MEDIA.setUnavailable(false);
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isFalse();
        assertThat(paths.reconcile()).isEqualTo(1);
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isTrue();
        assertThat(paths.reconcile()).as("nothing left to repair").isZero();
    }

    @Test
    void reconcileRemovesOurStalePathsFixesChangedSourcesAndNeverTouchesForeignPaths() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        toggle(admin, r.cameraId(), true);
        String stale = "z".repeat(32) + "-sub"; // our naming, but no such camera
        client.upsertPath(stale, conf("rtsp://10.9.9.9:8554/x"));
        client.upsertPath("someone-elses-path", conf("rtsp://10.7.7.7:8554/y")); // not ours: must survive
        client.upsertPath(r.slug() + "-sub", conf("rtsp://6.6.6.6:8554/wrong"));
        assertThat(paths.reconcile()).isEqualTo(2);
        assertThat(MEDIA.hasPath(stale)).isFalse();
        assertThat(MEDIA.hasPath("someone-elses-path")).isTrue();
        assertThat(MEDIA.pathConfig(r.slug() + "-sub")).containsEntry("source", "rtsp://10.8.0.11:8554/" + r.slug() + "-sub");
    }

    @Test
    void reconcileNeverCreatesPathsForDisabledOrUnconfiguredCameras() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11"); // disabled
        admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", Map.of("name", "Demo", "identifier", "TEST 1", "testSource", true));
        assertThat(paths.reconcile()).isZero();
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isFalse();
        assertThat(client.listPaths()).isEmpty();
    }

    @Test
    void aRevokedGatewayLosesItsPaths() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        toggle(admin, r.cameraId(), true);
        admin.post("/api/admin/camera-gateways/" + r.gatewayId() + "/revoke", null);
        assertThat(MEDIA.hasPath(r.slug() + "-sub")).isFalse();
        assertThat(paths.reconcile()).isZero();
    }

    @Test
    void theDesiredPathsOfACameraDependOnlyOnItsStoredFacts() {
        TestHttp admin = admin();
        Rig r = rig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        toggle(admin, r.cameraId(), true);
        var facts = new com.opalzora.liveview.camera.stream.CameraStreamRepository(jdbc).findById(java.util.UUID.fromString(r.cameraId())).orElseThrow();
        assertThat(paths.desiredPaths(facts)).containsExactly(Map.entry(r.slug() + "-sub", "rtsp://10.8.0.11:8554/" + r.slug() + "-sub"));
    }
}
