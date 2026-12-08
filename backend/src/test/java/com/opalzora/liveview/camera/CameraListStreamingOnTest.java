package com.opalzora.liveview.camera;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The customer camera list with live streaming switched ON ({@code liveview.streaming.enabled=true}; the application
 * only starts like this with a camera encryption key and the media-server settings, which the streaming test base
 * configures). Behaviour is the original one: enabled cameras are listed, disabled ones are not, the Home count
 * matches, and access rules are unchanged.
 */
class CameraListStreamingOnTest extends StreamIntegrationTestBase {

    private static final String PATH_1 = "abcdefghijklmnopqrstuvwxyz012345";

    private void insertCameras() {
        jdbc.sql("""
                insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, is_test_source, is_active)
                values (cast(:p as uuid), 'Front view', 'CAM 01', 1, '%s', true, true),
                       (cast(:p as uuid), 'Hidden', 'CAM 02', 2, 'zyxwvutsrqponmlkjihgfedcba543210', false, false)
                """.formatted(PATH_1)).param("p", PROJECT_A1).update();
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(TestHttp.Res r) {
        return (List<Map<String, Object>>) r.at("data");
    }

    @Test
    void listsOnlyEnabledCamerasWithoutAnyStreamAddressOrKey() {
        insertCameras();
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras");
        List<Map<String, Object>> cams = rows(r);
        assertThat(cams).hasSize(1);
        assertThat(cams.get(0)).containsOnlyKeys("id", "cameraIdentifier", "cameraName", "position", "isTestSource")
                .containsEntry("cameraIdentifier", "CAM 01").containsEntry("isTestSource", true);
        assertThat(r.raw()).doesNotContain(PATH_1, "gateway", "rtsp");
    }

    @Test
    void theHomeCameraCountMatchesTheList() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(0);
        insertCameras();
        assertThat(rows(a.get("/api/projects/" + PROJECT_A1 + "/cameras"))).hasSize(1);
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(1);
        // disabling the camera removes it from both
        jdbc.sql("update liveview.cameras set is_active = false").update();
        assertThat(rows(a.get("/api/projects/" + PROJECT_A1 + "/cameras"))).isEmpty();
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(0);
    }

    @Test
    void aCameraEnabledThroughTheAdminApiAppearsAndDisabledOnesDisappear() {
        TestHttp admin = signedIn("admin@opalzora.test");
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res created = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", Map.of("name", "Test pattern", "identifier", "TEST 1", "testSource", true));
        assertThat(created.status()).isEqualTo(201);
        String id = (String) created.at("data.id");
        assertThat(rows(a.get("/api/projects/" + PROJECT_A1 + "/cameras"))).as("created disabled").isEmpty();

        assertThat(admin.send("PATCH", "/api/admin/cameras/" + id + "/status", Map.of("active", true), Map.of()).status()).isEqualTo(200);
        assertThat(rows(a.get("/api/projects/" + PROJECT_A1 + "/cameras"))).extracting(m -> m.get("cameraName")).containsExactly("Test pattern");
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(1);

        assertThat(admin.send("PATCH", "/api/admin/cameras/" + id + "/status", Map.of("active", false), Map.of()).status()).isEqualTo(200);
        assertThat(rows(a.get("/api/projects/" + PROJECT_A1 + "/cameras"))).isEmpty();
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(0);
    }

    @Test
    void accessRulesAndCrossCustomerIsolationAreUnchanged() {
        insertCameras();
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp b = signedIn("customer.b@opalzora.test");
        assertThat(rows(a.get("/api/projects/" + PROJECT_A1 + "/cameras"))).hasSize(1);
        assertThat(b.get("/api/projects/" + PROJECT_A1 + "/cameras").status()).as("customer B cannot see customer A's project").isEqualTo(404);
        assertThat(b.get("/api/projects/" + PROJECT_A1 + "/summary").status()).isEqualTo(404);
        assertThat(rows(b.get("/api/projects/" + PROJECT_B1 + "/cameras"))).as("B's own project has none").isEmpty();
        assertThat(a.get("/api/projects/" + PROJECT_B1 + "/cameras").status()).isEqualTo(404);
        assertThat(http().get("/api/projects/" + PROJECT_A1 + "/cameras").status()).isEqualTo(401);
        assertThat(a.get("/api/admin/cameras").status()).isEqualTo(403);
    }

    @Test
    void aStatusRequestForAnUnknownCameraIsNotFoundAndThereIsNoPlainStreamEndpoint() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        String cam = "00000000-0000-4000-8000-0000000000aa";
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras/" + cam + "/stream").status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras/" + cam + "/status").status()).isEqualTo(404);
    }
}
