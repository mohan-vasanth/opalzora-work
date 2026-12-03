package com.opalzora.liveview.camera;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Phase 4F — the camera list only. Status and stream (CCTV) are Phase 6 and must not exist yet. */
class CameraListTest extends IntegrationTestBase {

    @Test
    void emptyUntilCamerasExistAndFollowsTheSameAccessRules() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res r = a.get("/api/projects/" + PROJECT_A1 + "/cameras");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data")).isEqualTo(List.of());
        assertThat(a.get("/api/projects/" + PROJECT_B1 + "/cameras").status()).isEqualTo(404);
        assertThat(http().get("/api/projects/" + PROJECT_A1 + "/cameras").status()).isEqualTo(401);
    }

    @Test
    @SuppressWarnings("unchecked")
    void listsActiveCamerasWithoutAnyStreamAddressOrKey() {
        jdbc.sql("""
                insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, is_test_source, is_active)
                values (cast(:p as uuid), 'Front view', 'CAM 01', 1, 'abcdefghijklmnopqrstuvwxyz012345', true, true),
                       (cast(:p as uuid), 'Hidden', 'CAM 02', 2, 'zyxwvutsrqponmlkjihgfedcba543210', false, false)
                """).param("p", PROJECT_A1).update();
        TestHttp.Res r = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras");
        List<Map<String, Object>> cams = (List<Map<String, Object>>) r.at("data");
        assertThat(cams).hasSize(1);
        assertThat(cams.get(0)).containsOnlyKeys("id", "cameraIdentifier", "cameraName", "position", "isTestSource")
                .containsEntry("cameraIdentifier", "CAM 01").containsEntry("isTestSource", true);
        assertThat(r.raw()).doesNotContain("abcdefghijklmnopqrstuvwxyz012345", "gateway", "rtsp");
    }

    @Test
    void streamAndStatusAreNotImplementedYet() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        String cam = "00000000-0000-4000-8000-0000000000aa";
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras/" + cam + "/stream").status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras/" + cam + "/status").status()).isEqualTo(404);
    }
}
