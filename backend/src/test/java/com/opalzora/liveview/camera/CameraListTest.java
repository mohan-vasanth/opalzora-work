package com.opalzora.liveview.camera;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * The customer camera list with live streaming OFF (the default). Enabled cameras stay hidden from customers while
 * streaming is off; the streaming-ON behaviour is in {@link CameraListStreamingOnTest}. The camera status and stream
 * endpoints (CCTV integration) must not exist yet.
 */
class CameraListTest extends IntegrationTestBase {

    private void insertCameras() {
        jdbc.sql("""
                insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, is_test_source, is_active)
                values (cast(:p as uuid), 'Front view', 'CAM 01', 1, 'abcdefghijklmnopqrstuvwxyz012345', true, true),
                       (cast(:p as uuid), 'Hidden', 'CAM 02', 2, 'zyxwvutsrqponmlkjihgfedcba543210', false, false)
                """).param("p", PROJECT_A1).update();
    }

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
    void enabledCamerasAreHiddenFromCustomersWhileStreamingIsOff() {
        insertCameras();
        assertThat(jdbc.sql("select count(*) from liveview.cameras where is_active").query(Long.class).single()).as("one camera is enabled").isEqualTo(1L);

        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res list = a.get("/api/projects/" + PROJECT_A1 + "/cameras");
        assertThat(list.status()).isEqualTo(200);
        assertThat(list.at("data")).isEqualTo(List.of());
        // Home must agree with the list: no camera is claimed that Live cannot show
        TestHttp.Res summary = a.get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(summary.status()).isEqualTo(200);
        assertThat(summary.at("data.cameraCount")).isEqualTo(0);
        assertThat(summary.at("data.cameraStatus")).isNull();
        assertThat(list.raw()).doesNotContain("abcdefghijklmnopqrstuvwxyz012345", "gateway", "rtsp");
    }

    @Test
    void theSameAccessRulesStillApplyWhileTheListIsEmpty() {
        insertCameras();
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp b = signedIn("customer.b@opalzora.test");
        assertThat(b.get("/api/projects/" + PROJECT_A1 + "/cameras").status()).as("another customer's project is still 404").isEqualTo(404);
        assertThat(b.get("/api/projects/" + PROJECT_A1 + "/summary").status()).isEqualTo(404);
        assertThat(http().get("/api/projects/" + PROJECT_A1 + "/cameras").status()).isEqualTo(401);
        assertThat(http().get("/api/projects/" + PROJECT_A1 + "/summary").status()).isEqualTo(401);
        assertThat(a.get("/api/projects/" + PROJECT_B1 + "/cameras").status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + PROJECT_B1 + "/summary").status()).isEqualTo(404);
    }

    @Test
    @SuppressWarnings("unchecked")
    void anAdminReadingACustomerProjectSeesTheSameHiddenListThroughTheCustomerEndpoint() {
        insertCameras();
        // the admin's own management API still sees the camera; only the customer-facing list is gated
        TestHttp admin = signedIn("admin@opalzora.test");
        TestHttp.Res managed = admin.get("/api/admin/cameras?projectId=" + PROJECT_A1);
        assertThat(((List<Map<String, Object>>) managed.at("data.items"))).hasSize(2);
        assertThat(admin.get("/api/projects/" + PROJECT_A1 + "/cameras").at("data")).isEqualTo(List.of());
    }

    @Test
    void streamAndStatusAreNotImplementedYet() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        String cam = "00000000-0000-4000-8000-0000000000aa";
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras/" + cam + "/stream").status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/cameras/" + cam + "/status").status()).isEqualTo(404);
    }
}
