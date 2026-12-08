package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Live access ends immediately when it should no longer exist, and a failed disconnect is retried. */
class StreamRevocationTest extends StreamIntegrationTestBase {

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    private record Live(Rig rig, String token, String path, String sessionId) {}

    /** A live camera with a granted session for customer A and a matching connection on the fake media server. */
    private Live watching(TestHttp admin, String name, String identifier, String ip, String mediaSessionId) {
        Rig r = liveRig(admin, PROJECT_A1, name, identifier, ip);
        TestHttp.Res g = grant(customerA(), PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).as(g.raw()).isEqualTo(201);
        String path = (String) g.at("data.path");
        MEDIA.addWebrtcSession(mediaSessionId, path);
        assertThat(webhook(read((String) g.at("data.token"), path)).status()).isEqualTo(200);
        return new Live(r, (String) g.at("data.token"), path, (String) g.at("data.sessionId"));
    }

    private Map<String, Object> sessionRow() {
        return jdbc.sql("select revoked_at is not null as revoked, ended_at is not null as ended from liveview.stream_sessions").query().singleRow();
    }

    private void assertCutOff(Live l) {
        assertThat(sessionRow()).containsEntry("revoked", true).containsEntry("ended", true);
        assertThat(webhook(read(l.token(), l.path())).status()).as("the token no longer works").isEqualTo(401);
        assertThat(MEDIA.webrtcSessionIds()).as("the connection was disconnected").isEmpty();
    }

    @Test
    void disablingACameraCutsOffViewersRemovesItsPathAndIsAudited() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        assertThat(MEDIA.hasPath(l.path())).isTrue();
        assertThat(admin.send("PATCH", "/api/admin/cameras/" + l.rig().cameraId() + "/status", Map.of("active", false), Map.of()).status()).isEqualTo(200);
        assertCutOff(l);
        assertThat(MEDIA.hasPath(l.path())).as("the path is removed from the media server").isFalse();
        String revoked = auditRows().stream().filter(a -> "STREAM_REVOKED".equals(a.get("action"))).map(a -> String.valueOf(a.get("details"))).findFirst().orElse("");
        assertThat(revoked).contains("CAMERA_DISABLED").doesNotContain(l.token());
    }

    @Test
    void movingACameraToAnotherProjectCutsOffTheOldViewers() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        assertThat(admin.put("/api/admin/cameras/" + l.rig().cameraId() + "/project", Map.of("projectId", PROJECT_B1)).status()).isEqualTo(200);
        assertCutOff(l);
    }

    @Test
    void revokingTheGatewayCutsOffEveryViewerOfItsCameras() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        assertThat(admin.post("/api/admin/camera-gateways/" + l.rig().gatewayId() + "/revoke", null).status()).isEqualTo(200);
        assertCutOff(l);
        assertThat(MEDIA.hasPath(l.path())).isFalse();
    }

    @Test
    void pointingACameraAtAnotherGatewayCutsOffViewersAndMovesItsPath() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        TestHttp.Res gw2 = admin.post("/api/admin/camera-sites/" + l.rig().siteId() + "/gateways", Map.of("name", "Spare", "tunnelIp", "10.8.0.77"));
        Map<String, Object> edit = new LinkedHashMap<>();
        edit.put("name", "Front");
        edit.put("identifier", "CAM 01");
        edit.put("siteId", l.rig().siteId());
        edit.put("gatewayId", gw2.at("data.id"));
        assertThat(admin.put("/api/admin/cameras/" + l.rig().cameraId(), edit).status()).isEqualTo(200);
        assertCutOff(l);
        assertThat(MEDIA.pathConfig(l.path())).containsEntry("source", "rtsp://10.8.0.77:8554/" + l.path());
    }

    @Test
    void deactivatingTheCustomerCutsOffTheirViewers() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        TestHttp.Res r = admin.send("PATCH", "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_A + "/status", Map.of("active", false), Map.of());
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertCutOff(l);
        assertThat(MEDIA.hasPath(l.path())).as("other customers' view of the camera is unaffected, the path stays").isTrue();
    }

    @Test
    void resettingTheCustomersPasswordCutsOffTheirViewers() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        assertThat(admin.post("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_A + "/reset-password", null).status()).isEqualTo(200);
        assertCutOff(l);
    }

    @Test
    void handingTheProjectToAnotherCustomerCutsOffTheOldOwnersViewers() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("customerId", FakeSupabaseAuth.CUSTOMER_B.toString());
        project.put("projectName", "A Residence (test)");
        project.put("projectLocation", "Tiruchirappalli (test)");
        TestHttp.Res r = admin.put("/api/admin/projects/" + PROJECT_A1, project);
        assertThat(r.status()).as(r.raw()).isEqualTo(200);
        assertCutOff(l);
    }

    @Test
    void anUnchangedProjectOwnerKeepsTheirViewers() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        Map<String, Object> project = new LinkedHashMap<>();
        project.put("customerId", FakeSupabaseAuth.CUSTOMER_A.toString());
        project.put("projectName", "A Residence (renamed)");
        project.put("projectLocation", "Tiruchirappalli (test)");
        // an update without hours resets them to 09:00-17:00 IST, which is closed after 17:00 IST: keep the open window this test set
        project.put("viewingStart", "06:00");
        project.put("viewingEnd", "18:00");
        project.put("timezone", middayZone().getId());
        assertThat(admin.put("/api/admin/projects/" + PROJECT_A1, project).status()).isEqualTo(200);
        assertThat(sessionRow()).containsEntry("revoked", false).containsEntry("ended", false);
        assertThat(webhook(read(l.token(), l.path())).status()).isEqualTo(200);
    }

    @Test
    void otherCamerasAndTheirViewersAreUntouched() {
        TestHttp admin = admin();
        Live one = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        Rig two = liveRig(admin, PROJECT_A1, "Back", "CAM 02", "10.8.0.12");
        TestHttp.Res g2 = grant(customerA(), PROJECT_A1, two.cameraId(), "SUB");
        MEDIA.addWebrtcSession("m2", (String) g2.at("data.path"));
        admin.send("PATCH", "/api/admin/cameras/" + one.rig().cameraId() + "/status", Map.of("active", false), Map.of());
        assertThat(MEDIA.webrtcSessionIds()).containsExactly("m2");
        assertThat(webhook(read((String) g2.at("data.token"), (String) g2.at("data.path"))).status()).isEqualTo(200);
        assertThat(countWhere("select count(*) from liveview.stream_sessions where revoked_at is null")).isEqualTo(1);
    }

    @Test
    void disablingACameraNobodyWatchesRecordsNoRevocation() {
        TestHttp admin = admin();
        Rig r = liveRig(admin, PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        admin.send("PATCH", "/api/admin/cameras/" + r.cameraId() + "/status", Map.of("active", false), Map.of());
        assertThat(auditActions()).doesNotContain("STREAM_REVOKED");
    }

    // ------------------------------------------------------------------ the media server is down

    @Test
    void theAdminActionStillSucceedsAndTheDisconnectIsRetriedByTheSweeper() {
        TestHttp admin = admin();
        Live l = watching(admin, "Front", "CAM 01", "10.8.0.11", "m1");
        MEDIA.setUnavailable(true);
        assertThat(admin.send("PATCH", "/api/admin/cameras/" + l.rig().cameraId() + "/status", Map.of("active", false), Map.of()).status())
                .as("an unreachable media server never blocks an admin change").isEqualTo(200);
        assertThat(sessionRow()).as("revoked at once in the database").containsEntry("revoked", true).containsEntry("ended", false);
        assertThat(webhook(read(l.token(), l.path())).status()).as("so the token is already refused").isEqualTo(401);
        assertThat(MEDIA.webrtcSessionIds()).as("but the connection could not be cut yet").containsExactly("m1");

        MEDIA.setUnavailable(false);
        sweeper.run();
        assertThat(MEDIA.webrtcSessionIds()).isEmpty();
        assertThat(sessionRow()).containsEntry("ended", true);
        sweeper.reconcile();
        assertThat(MEDIA.hasPath(l.path())).as("and the stale path is repaired").isFalse();
    }
}
