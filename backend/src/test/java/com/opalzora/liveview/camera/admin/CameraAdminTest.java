package com.opalzora.liveview.camera.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;

import com.opalzora.liveview.camera.StreamKind;
import com.opalzora.liveview.camera.crypto.CameraCredentialCipher;
import com.opalzora.liveview.camera.crypto.CameraKeyring;
import com.opalzora.liveview.camera.crypto.CredentialCryptoException;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** CCTV Phase B: admin camera management. Real application, real PostgreSQL, real encryption; no camera or media server involved. */
@ExtendWith(OutputCaptureExtension.class)
class CameraAdminTest extends IntegrationTestBase {

    private static final String PW = "Zq7-Distinct-Passw0rd";
    private static final String RTSP = "rtsp://viewer:" + PW + "@192.168.1.64:554/Streaming/Channels/102";
    private static final String RTSP_MAIN = "rtsp://viewer:" + PW + "@192.168.1.64:554/Streaming/Channels/101";

    @MockitoSpyBean
    CameraKeyring keyring;

    @Autowired
    CameraCredentialCipher cipher;

    // ------------------------------------------------------------------ helpers

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private static Map<String, Object> cam(String name, String identifier) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("identifier", identifier);
        return m;
    }

    private String site(TestHttp a, String name) {
        TestHttp.Res r = a.post("/api/admin/camera-sites", Map.of("name", name, "connectionType", "BROADBAND"));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return (String) r.at("data.id");
    }

    private String gateway(TestHttp a, String siteId, String name, String ip) {
        TestHttp.Res r = a.post("/api/admin/camera-sites/" + siteId + "/gateways", Map.of("name", name, "tunnelIp", ip));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return (String) r.at("data.id");
    }

    private String camera(TestHttp a, String projectId, Map<String, Object> body) {
        TestHttp.Res r = a.post("/api/admin/projects/" + projectId + "/cameras", body);
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return (String) r.at("data.id");
    }

    private TestHttp.Res setSource(TestHttp a, String cameraId, String kind, String url) {
        return a.put("/api/admin/cameras/" + cameraId + "/credentials/" + kind, Map.of("rtspUrl", url));
    }

    private TestHttp.Res status(TestHttp a, String cameraId, boolean active) {
        return a.send("PATCH", "/api/admin/cameras/" + cameraId + "/status", Map.of("active", active), Map.of());
    }

    /** A camera that is fully set up (site, gateway, sub stream) but still disabled. */
    private String readyCamera(TestHttp a, String projectId, String identifier) {
        String site = site(a, "Site " + identifier);
        String gw = gateway(a, site, "Gateway " + identifier, "10.8.0." + (10 + Math.abs(identifier.hashCode() % 200)));
        Map<String, Object> body = cam("Camera " + identifier, identifier);
        body.put("siteId", site);
        body.put("gatewayId", gw);
        String id = camera(a, projectId, body);
        assertThat(setSource(a, id, "SUB", RTSP).status()).isEqualTo(200);
        return id;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(TestHttp.Res r, String path) {
        return (List<Map<String, Object>>) r.at(path);
    }

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    // ------------------------------------------------------------------ who may call

    @Test
    void everyAdminEndpointRejectsAnonymousAndCustomerCallersAndChangesNothing() {
        TestHttp admin = admin();
        String cam = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        String site = site(admin, "Plant 1");
        String gw = gateway(admin, site, "GW", "10.8.0.5");

        record Call(String method, String path, Object body) {}
        List<Call> calls = List.of(
                new Call("GET", "/api/admin/camera-settings", null),
                new Call("GET", "/api/admin/cameras", null),
                new Call("GET", "/api/admin/cameras/" + cam, null),
                new Call("POST", "/api/admin/projects/" + PROJECT_A1 + "/cameras", cam("X", "X1")),
                new Call("PUT", "/api/admin/cameras/" + cam, cam("Renamed", "CAM 01")),
                new Call("PATCH", "/api/admin/cameras/" + cam + "/status", Map.of("active", true)),
                new Call("PUT", "/api/admin/cameras/" + cam + "/project", Map.of("projectId", PROJECT_B1)),
                new Call("PUT", "/api/admin/cameras/" + cam + "/credentials/SUB", Map.of("rtspUrl", RTSP)),
                new Call("DELETE", "/api/admin/cameras/" + cam + "/credentials/SUB", null),
                new Call("POST", "/api/admin/cameras/" + cam + "/test", null),
                new Call("GET", "/api/admin/camera-sites", null),
                new Call("GET", "/api/admin/camera-sites/" + site, null),
                new Call("POST", "/api/admin/camera-sites", Map.of("name", "Hack", "connectionType", "5G")),
                new Call("PUT", "/api/admin/camera-sites/" + site, Map.of("name", "Hacked", "connectionType", "5G")),
                new Call("POST", "/api/admin/camera-sites/" + site + "/gateways", Map.of("name", "G2", "tunnelIp", "10.8.0.6")),
                new Call("GET", "/api/admin/camera-gateways", null),
                new Call("GET", "/api/admin/camera-gateways/" + gw, null),
                new Call("PUT", "/api/admin/camera-gateways/" + gw, Map.of("name", "Hacked", "tunnelIp", "10.8.0.9")),
                new Call("POST", "/api/admin/camera-gateways/" + gw + "/revoke", null));

        TestHttp anonymous = http();
        TestHttp customer = signedIn("customer.a@opalzora.test");
        for (Call c : calls) {
            assertThat(anonymous.send(c.method(), c.path(), c.body(), Map.of()).status()).as("anonymous " + c).isEqualTo(401);
            assertThat(customer.send(c.method(), c.path(), c.body(), Map.of()).status()).as("customer " + c).isEqualTo(403);
        }
        // nothing changed
        assertThat(count("select count(*) from liveview.cameras")).isEqualTo(1);
        assertThat(count("select count(*) from liveview.camera_sites")).isEqualTo(1);
        assertThat(count("select count(*) from liveview.camera_sources")).isZero();
        assertThat(count("select count(*) from liveview.cameras where is_active")).isZero();
        assertThat(jdbc.sql("select camera_name from liveview.cameras").query(String.class).single()).isEqualTo("Front");
        assertThat(jdbc.sql("select status::text from liveview.site_gateways").query(String.class).single()).isEqualTo("PENDING");
        // the admin can still use all of it
        assertThat(admin.get("/api/admin/cameras/" + cam).status()).isEqualTo(200);
    }

    @Test
    void writesNeedTheCsrfToken() {
        TestHttp admin = admin();
        String cam = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        TestHttp noCsrf = admin.withoutAutoCsrf();
        TestHttp.Res r = noCsrf.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", cam("Second", "CAM 02"));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("CSRF_INVALID");
        assertThat(noCsrf.put("/api/admin/cameras/" + cam + "/credentials/SUB", Map.of("rtspUrl", RTSP)).code()).isEqualTo("CSRF_INVALID");
        assertThat(count("select count(*) from liveview.cameras")).isEqualTo(1);
        assertThat(count("select count(*) from liveview.camera_sources")).isZero();
    }

    @Test
    void settingsReportOnlyBooleans() {
        TestHttp.Res r = admin().get("/api/admin/camera-settings");
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data")).isEqualTo(Map.of("streamingEnabled", false, "credentialStorageConfigured", true));
        assertThat(r.raw()).doesNotContain(TEST_CAMERA_KEY);
    }

    // ------------------------------------------------------------------ create and validation

    @Test
    void newCamerasStartDisabledWithAServerGeneratedPathThatIsNeverReturned() {
        TestHttp admin = admin();
        TestHttp.Res r = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", cam("  Front <view>  ", "CAM 01"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.at("data.name")).isEqualTo("Front <view>");
        assertThat(r.at("data.active")).isEqualTo(false);
        assertThat(r.at("data.position")).isEqualTo(1);
        assertThat(r.at("data.projectName")).isNotNull();
        assertThat(r.at("data.customerName")).isEqualTo("Customer A (test)");
        assertThat(r.at("data.setup.complete")).isEqualTo(false);
        assertThat(r.at("data.setup.missing")).isEqualTo(List.of("GATEWAY", "SUB_SOURCE"));
        assertThat(r.at("data.subSource.configured")).isEqualTo(false);

        String path = jdbc.sql("select gateway_path from liveview.cameras").query(String.class).single();
        assertThat(path).matches("^[a-z0-9]{32}$");
        assertThat(r.raw()).doesNotContain(path).doesNotContain("gatewayPath").doesNotContain("gateway_path").doesNotContain("rtsp");
        // a second camera takes the next position and gets its own path
        TestHttp.Res second = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", cam("Back", "CAM 02"));
        assertThat(second.at("data.position")).isEqualTo(2);
        assertThat(count("select count(distinct gateway_path) from liveview.cameras")).isEqualTo(2);
        assertThat(auditActions()).contains("CAMERA_CREATED");
    }

    @Test
    void invalidCameraInputIsRejectedWithFieldMessages() {
        Map<String, Object> bad = cam(" ", "bad/id");
        bad.put("codec", "VHS");
        bad.put("position", 0);
        bad.put("brand", "x".repeat(61));
        bad.put("model", "y".repeat(81));
        TestHttp.Res r = admin().post("/api/admin/projects/" + PROJECT_A1 + "/cameras", bad);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.at("error.fieldErrors.name")).isEqualTo("Enter the camera name.");
        assertThat((String) r.at("error.fieldErrors.identifier")).startsWith("Use 1 to 20");
        assertThat(r.at("error.fieldErrors.codec")).isEqualTo("Choose H264, H265 or UNKNOWN.");
        assertThat(r.at("error.fieldErrors.position")).isEqualTo("Use 1 to 99.");
        assertThat(r.at("error.fieldErrors.brand")).isEqualTo("Use at most 60 characters.");
        assertThat(r.at("error.fieldErrors.model")).isEqualTo("Use at most 80 characters.");
        assertThat(count("select count(*) from liveview.cameras")).isZero();
        assertThat(admin().post("/api/admin/projects/" + PROJECT_A1 + "/cameras", cam("x".repeat(61), "C1")).at("error.fieldErrors.name"))
                .isEqualTo("Use at most 60 characters.");
    }

    @Test
    void identifierAndPositionAreUniquePerProject() {
        TestHttp admin = admin();
        camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        TestHttp.Res sameIdentifier = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", cam("Other", "cam 01"));
        assertThat(sameIdentifier.status()).isEqualTo(400);
        assertThat(sameIdentifier.at("error.fieldErrors.identifier")).isEqualTo("This project already has a camera with this identifier.");
        Map<String, Object> samePosition = cam("Other", "CAM 02");
        samePosition.put("position", 1);
        TestHttp.Res r = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", samePosition);
        assertThat(r.at("error.fieldErrors.position")).isEqualTo("Another camera in this project already uses this position.");
        // the same identifier is fine in a different project
        assertThat(admin.post("/api/admin/projects/" + PROJECT_B1 + "/cameras", cam("Front", "CAM 01")).status()).isEqualTo(201);
        // an unknown project is "not found"
        assertThat(admin.post("/api/admin/projects/" + UUID.randomUUID() + "/cameras", cam("X", "X1")).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/projects/not-a-uuid/cameras", cam("X", "X1")).status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ site, gateway, camera relationships

    @Test
    void aCameraCanOnlyUseAnActiveSiteAndAnUnrevokedGatewayOfThatSite() {
        TestHttp admin = admin();
        String siteA = site(admin, "Site A");
        String siteB = site(admin, "Site B");
        String gwA = gateway(admin, siteA, "GW A", "10.8.0.10");
        String gwB = gateway(admin, siteB, "GW B", "10.8.0.11");

        Map<String, Object> noSite = cam("C", "C1");
        noSite.put("gatewayId", gwA);
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", noSite).at("error.fieldErrors.gatewayId"))
                .isEqualTo("Choose a site before choosing a gateway.");

        Map<String, Object> wrongSite = cam("C", "C1");
        wrongSite.put("siteId", siteA);
        wrongSite.put("gatewayId", gwB);
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", wrongSite).at("error.fieldErrors.gatewayId"))
                .isEqualTo("This gateway belongs to a different site.");

        Map<String, Object> unknownSite = cam("C", "C1");
        unknownSite.put("siteId", UUID.randomUUID().toString());
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", unknownSite).at("error.fieldErrors.siteId"))
                .isEqualTo("Choose an existing site.");

        Map<String, Object> unknownGateway = cam("C", "C1");
        unknownGateway.put("siteId", siteA);
        unknownGateway.put("gatewayId", UUID.randomUUID().toString());
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", unknownGateway).at("error.fieldErrors.gatewayId"))
                .isEqualTo("Choose an existing gateway.");

        // revoked gateway
        assertThat(admin.post("/api/admin/camera-gateways/" + gwA + "/revoke", null).status()).isEqualTo(200);
        Map<String, Object> revoked = cam("C", "C1");
        revoked.put("siteId", siteA);
        revoked.put("gatewayId", gwA);
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", revoked).at("error.fieldErrors.gatewayId"))
                .isEqualTo("This gateway has been revoked. Choose another.");

        // inactive site
        assertThat(admin.put("/api/admin/camera-sites/" + siteB, Map.of("name", "Site B", "connectionType", "BROADBAND", "active", false)).status()).isEqualTo(200);
        Map<String, Object> inactive = cam("C", "C1");
        inactive.put("siteId", siteB);
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", inactive).at("error.fieldErrors.siteId"))
                .isEqualTo("This site is inactive. Choose an active site.");

        assertThat(count("select count(*) from liveview.cameras")).isZero();
        // a valid combination works and is shown with names
        Map<String, Object> ok = cam("C", "C1");
        ok.put("siteId", siteA);
        TestHttp.Res created = admin.post("/api/admin/projects/" + PROJECT_A1 + "/cameras", ok);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.at("data.site.name")).isEqualTo("Site A");
    }

    @Test
    void theDatabaseItselfRefusesAGatewayFromAnotherSite() {
        TestHttp admin = admin();
        String siteA = site(admin, "Site A");
        String siteB = site(admin, "Site B");
        String gwB = gateway(admin, siteB, "GW B", "10.8.0.11");
        String cam = camera(admin, PROJECT_A1, cam("C", "C1"));
        assertThatThrownBy(() -> jdbc.sql("update liveview.cameras set site_id = cast(:s as uuid), gateway_id = cast(:g as uuid) where id = cast(:c as uuid)")
                .param("s", siteA).param("g", gwB).param("c", cam).update()).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
    }

    // ------------------------------------------------------------------ enable and disable

    @Test
    void enablingNeedsACompleteSetupAndWhileStreamingIsOffTheCustomerNeverSeesTheCamera() {
        TestHttp admin = admin();
        TestHttp customer = signedIn("customer.a@opalzora.test");
        String site = site(admin, "Site A");
        String gw = gateway(admin, site, "GW", "10.8.0.10");
        Map<String, Object> body = cam("Front", "CAM 01");
        body.put("siteId", site);
        String cam = camera(admin, PROJECT_A1, body);

        TestHttp.Res refused = status(admin, cam, true);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.at("error.fieldErrors.setup")).asString().contains("usable gateway").contains("sub stream address");
        assertThat(rows(customer.get("/api/projects/" + PROJECT_A1 + "/cameras"), "data")).isEmpty();

        assertThat(admin.put("/api/admin/cameras/" + cam, withLinks(cam("Front", "CAM 01"), site, gw)).status()).isEqualTo(200);
        assertThat(status(admin, cam, true).status()).as("still needs the sub stream").isEqualTo(409);
        assertThat(setSource(admin, cam, "SUB", RTSP).status()).isEqualTo(200);

        TestHttp.Res on = status(admin, cam, true);
        assertThat(on.status()).isEqualTo(200);
        assertThat(on.at("data.active")).isEqualTo(true);
        assertThat(on.at("data.setup.complete")).isEqualTo(true);
        // streaming is off in this test context, so an enabled camera is still hidden from the customer
        // (the visible-when-streaming-is-on behaviour is covered by CameraListStreamingOnTest)
        assertThat(rows(customer.get("/api/projects/" + PROJECT_A1 + "/cameras"), "data")).isEmpty();
        assertThat(customer.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(0);

        TestHttp.Res off = status(admin, cam, false);
        assertThat(off.at("data.active")).isEqualTo(false);
        assertThat(rows(customer.get("/api/projects/" + PROJECT_A1 + "/cameras"), "data")).isEmpty();
        assertThat(auditActions()).contains("CAMERA_ENABLED", "CAMERA_DISABLED");
        // enabling twice is not an error and not a second audit event
        status(admin, cam, true);
        long before = auditActions().stream().filter("CAMERA_ENABLED"::equals).count();
        status(admin, cam, true);
        assertThat(auditActions().stream().filter("CAMERA_ENABLED"::equals).count()).isEqualTo(before);
    }

    private static Map<String, Object> withLinks(Map<String, Object> body, String siteId, String gatewayId) {
        body.put("siteId", siteId);
        if (gatewayId != null) body.put("gatewayId", gatewayId);
        return body;
    }

    @Test
    void aMainStreamIsRequiredOnlyWhenTheMainStreamIsTurnedOn() {
        TestHttp admin = admin();
        String cam = readyCamera(admin, PROJECT_A1, "CAM 01");
        Map<String, Object> main = cam("Camera CAM 01", "CAM 01");
        TestHttp.Res current = admin.get("/api/admin/cameras/" + cam);
        main.put("siteId", ((Map<?, ?>) current.at("data.site")).get("id"));
        main.put("gatewayId", ((Map<?, ?>) current.at("data.gateway")).get("id"));
        main.put("mainEnabled", true);

        // storing a main address before the main stream is on is refused
        assertThat(setSource(admin, cam, "MAIN", RTSP_MAIN).status()).isEqualTo(409);
        assertThat(status(admin, cam, true).status()).isEqualTo(200);
        // an enabled camera cannot be switched to "needs main" without the address
        TestHttp.Res refused = admin.put("/api/admin/cameras/" + cam, main);
        assertThat(refused.status()).isEqualTo(409);
        assertThat(refused.at("error.fieldErrors.setup")).asString().contains("main stream address");
        status(admin, cam, false);
        assertThat(admin.put("/api/admin/cameras/" + cam, main).at("data.setup.missing")).isEqualTo(List.of("MAIN_SOURCE"));
        assertThat(status(admin, cam, true).status()).isEqualTo(409);
        assertThat(setSource(admin, cam, "MAIN", RTSP_MAIN).status()).isEqualTo(200);
        assertThat(status(admin, cam, true).status()).isEqualTo(200);
    }

    @Test
    void aTestSourceCameraNeedsNoGatewayOrAddress() {
        TestHttp admin = admin();
        Map<String, Object> body = cam("Demo", "TEST 1");
        body.put("testSource", true);
        String cam = camera(admin, PROJECT_A1, body);
        assertThat(admin.get("/api/admin/cameras/" + cam).at("data.setup.complete")).isEqualTo(true);
        assertThat(status(admin, cam, true).status()).isEqualTo(200);
        assertThat(admin.get("/api/admin/cameras/" + cam).at("data.active")).isEqualTo(true);
        // hidden from the customer while streaming is off (visible once it is on: see CameraListStreamingOnTest)
        assertThat(rows(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras"), "data")).isEmpty();
    }

    // ------------------------------------------------------------------ edit

    @Test
    void editingChangesTheFieldsAndRecordsOnlyFieldNames() {
        TestHttp admin = admin();
        String cam = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        Map<String, Object> edit = cam("Front gate", "CAM 01");
        edit.put("brand", "Hikvision");
        edit.put("model", "DS-2CD2143");
        edit.put("codec", "H265");
        TestHttp.Res r = admin.put("/api/admin/cameras/" + cam, edit);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.name")).isEqualTo("Front gate");
        assertThat(r.at("data.brand")).isEqualTo("Hikvision");
        assertThat(r.at("data.codec")).isEqualTo("H265");
        assertThat(r.at("data.position")).isEqualTo(1);
        String details = auditRows().stream().filter(a -> "CAMERA_UPDATED".equals(a.get("action"))).map(a -> (String) a.get("details")).findFirst().orElseThrow();
        assertThat(details).contains("name", "brand", "model", "codec").doesNotContain("Hikvision").doesNotContain("Front gate");
        // moving it onto another camera's identifier or position is refused
        String other = camera(admin, PROJECT_A1, cam("Back", "CAM 02"));
        assertThat(admin.put("/api/admin/cameras/" + other, cam("Back", "CAM 01")).at("error.fieldErrors.identifier")).isNotNull();
        Map<String, Object> pos = cam("Back", "CAM 02");
        pos.put("position", 1);
        assertThat(admin.put("/api/admin/cameras/" + other, pos).at("error.fieldErrors.position")).isNotNull();
        // an unknown or malformed id is "not found"
        assertThat(admin.put("/api/admin/cameras/" + UUID.randomUUID(), cam("X", "X1")).status()).isEqualTo(404);
        assertThat(admin.get("/api/admin/cameras/not-a-uuid").status()).isEqualTo(404);
    }

    @Test
    void anEnabledCameraCannotLoseItsGatewayOrBecomeALiveCameraWithoutOne() {
        TestHttp admin = admin();
        String cam = readyCamera(admin, PROJECT_A1, "CAM 01");
        assertThat(status(admin, cam, true).status()).isEqualTo(200);
        TestHttp.Res current = admin.get("/api/admin/cameras/" + cam);
        Map<String, Object> noGateway = cam("Camera CAM 01", "CAM 01");
        noGateway.put("siteId", ((Map<?, ?>) current.at("data.site")).get("id"));
        TestHttp.Res r = admin.put("/api/admin/cameras/" + cam, noGateway);
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.at("error.fieldErrors.setup")).asString().contains("Disable it");
        assertThat(admin.get("/api/admin/cameras/" + cam).at("data.gateway")).isNotNull();
    }

    // ------------------------------------------------------------------ move to another project

    @Test
    void movingACameraDisablesItAndPutsItLastInTheNewProject() {
        TestHttp admin = admin();
        String cam = readyCamera(admin, PROJECT_A1, "CAM 01");
        status(admin, cam, true);
        camera(admin, PROJECT_B1, cam("Existing", "B-1"));

        TestHttp.Res r = admin.put("/api/admin/cameras/" + cam + "/project", Map.of("projectId", PROJECT_B1));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.projectId")).isEqualTo(PROJECT_B1);
        assertThat(r.at("data.position")).isEqualTo(2);
        assertThat(r.at("data.active")).isEqualTo(false);
        assertThat(rows(signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_B1 + "/cameras"), "data")).isEmpty();
        assertThat(rows(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras"), "data")).isEmpty();
        assertThat(auditActions()).contains("CAMERA_ASSIGNED");
        // a no-op move changes nothing and is not audited again
        long assigned = auditActions().stream().filter("CAMERA_ASSIGNED"::equals).count();
        assertThat(admin.put("/api/admin/cameras/" + cam + "/project", Map.of("projectId", PROJECT_B1)).status()).isEqualTo(200);
        assertThat(auditActions().stream().filter("CAMERA_ASSIGNED"::equals).count()).isEqualTo(assigned);
    }

    @Test
    void movingIsRefusedForAnIdentifierClashOrAnUnknownProject() {
        TestHttp admin = admin();
        String cam = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        camera(admin, PROJECT_B1, cam("Clash", "cam 01"));
        TestHttp.Res clash = admin.put("/api/admin/cameras/" + cam + "/project", Map.of("projectId", PROJECT_B1));
        assertThat(clash.status()).isEqualTo(400);
        assertThat(clash.at("error.fieldErrors.projectId")).asString().contains("already has a camera");
        assertThat(admin.put("/api/admin/cameras/" + cam + "/project", Map.of("projectId", UUID.randomUUID().toString())).at("error.fieldErrors.projectId"))
                .isEqualTo("Choose an existing project.");
        assertThat(admin.put("/api/admin/cameras/" + cam + "/project", Map.of()).status()).isEqualTo(400);
        assertThat(admin.get("/api/admin/cameras/" + cam).at("data.projectId")).isEqualTo(PROJECT_A1);
    }

    // ------------------------------------------------------------------ credentials: write-only and encrypted

    @Test
    void aStoredAddressIsEncryptedBoundToItsCameraAndStreamAndNeverReturned() {
        TestHttp admin = admin();
        String id = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        TestHttp.Res r = setSource(admin, id, "SUB", RTSP);
        assertThat(r.status()).isEqualTo(200);
        assertThat(new java.util.ArrayList<Object>(((Map<?, ?>) r.at("data")).keySet())).containsExactlyInAnyOrder("kind", "configured", "keyVersion", "updatedAt");
        assertThat(r.at("data.kind")).isEqualTo("SUB");
        assertThat(r.at("data.configured")).isEqualTo(true);
        assertThat(r.at("data.keyVersion")).isEqualTo(1);
        assertThat(r.raw()).doesNotContain(PW).doesNotContain("rtsp").doesNotContain("192.168.1.64");

        Map<String, Object> row = jdbc.sql("select rtsp_ciphertext, rtsp_nonce, key_version from liveview.camera_sources where camera_id = cast(:c as uuid) and stream_kind = 'SUB'")
                .param("c", id).query().singleRow();
        byte[] ciphertext = (byte[]) row.get("rtsp_ciphertext");
        byte[] nonce = (byte[]) row.get("rtsp_nonce");
        assertThat(nonce).hasSize(12);
        assertThat(ciphertext.length).isEqualTo(RTSP.getBytes(StandardCharsets.UTF_8).length + 16);
        assertThat(new String(ciphertext, StandardCharsets.ISO_8859_1)).doesNotContain(PW).doesNotContain("rtsp");
        assertThat(((Number) row.get("key_version")).intValue()).isEqualTo(1);

        // it opens only for the right camera and the right stream, and gives back exactly what was typed
        UUID cameraId = UUID.fromString(id);
        assertThat(cipher.open(cameraId, StreamKind.SUB, ciphertext, nonce, 1)).isEqualTo(RTSP);
        assertThatThrownBy(() -> cipher.open(cameraId, StreamKind.MAIN, ciphertext, nonce, 1)).isInstanceOf(CredentialCryptoException.class);
        assertThatThrownBy(() -> cipher.open(UUID.randomUUID(), StreamKind.SUB, ciphertext, nonce, 1)).isInstanceOf(CredentialCryptoException.class);

        // what the admin can read afterwards: only that a stream is stored
        TestHttp.Res view = admin.get("/api/admin/cameras/" + id);
        assertThat(view.at("data.subSource.configured")).isEqualTo(true);
        assertThat(view.at("data.subSource.keyVersion")).isEqualTo(1);
        assertThat(view.at("data.mainSource.configured")).isEqualTo(false);
        assertThat(view.raw()).doesNotContain(PW).doesNotContain("rtsp").doesNotContain("192.168.1.64");
        assertThat(auditActions()).contains("CAMERA_CREDENTIALS_SET");
    }

    @Test
    void replacingGivesFreshEncryptionAndRemovingDeletesIt() {
        TestHttp admin = admin();
        String id = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        setSource(admin, id, "SUB", RTSP);
        Map<String, Object> first = jdbc.sql("select rtsp_ciphertext, rtsp_nonce from liveview.camera_sources where camera_id = cast(:c as uuid)").param("c", id).query().singleRow();
        // the same address again still produces a different nonce and ciphertext
        setSource(admin, id, "SUB", RTSP);
        Map<String, Object> second = jdbc.sql("select rtsp_ciphertext, rtsp_nonce from liveview.camera_sources where camera_id = cast(:c as uuid)").param("c", id).query().singleRow();
        assertThat((byte[]) second.get("rtsp_nonce")).isNotEqualTo((byte[]) first.get("rtsp_nonce"));
        assertThat((byte[]) second.get("rtsp_ciphertext")).isNotEqualTo((byte[]) first.get("rtsp_ciphertext"));
        assertThat(count("select count(*) from liveview.camera_sources")).isEqualTo(1);

        TestHttp.Res removed = admin.send("DELETE", "/api/admin/cameras/" + id + "/credentials/SUB", null, Map.of());
        assertThat(removed.status()).isEqualTo(200);
        assertThat(removed.at("data.configured")).isEqualTo(false);
        assertThat(count("select count(*) from liveview.camera_sources")).isZero();
        // removing what is not there is harmless
        assertThat(admin.send("DELETE", "/api/admin/cameras/" + id + "/credentials/MAIN", null, Map.of()).at("data.configured")).isEqualTo(false);
        List<String> details = auditRows().stream().filter(a -> "CAMERA_CREDENTIALS_SET".equals(a.get("action"))).map(a -> (String) a.get("details")).toList();
        assertThat(details).anyMatch(d -> d.contains("removed")).anyMatch(d -> d.contains("\"set\""));
    }

    @Test
    void anEnabledCameraCannotLoseARequiredStream() {
        TestHttp admin = admin();
        String id = readyCamera(admin, PROJECT_A1, "CAM 01");
        status(admin, id, true);
        TestHttp.Res r = admin.send("DELETE", "/api/admin/cameras/" + id + "/credentials/SUB", null, Map.of());
        assertThat(r.status()).isEqualTo(409);
        assertThat(count("select count(*) from liveview.camera_sources")).isEqualTo(1);
        status(admin, id, false);
        assertThat(admin.send("DELETE", "/api/admin/cameras/" + id + "/credentials/SUB", null, Map.of()).status()).isEqualTo(200);
    }

    @Test
    void invalidAddressesAreRejectedWithoutEchoingThem() {
        TestHttp admin = admin();
        String id = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        for (String bad : List.of("http://viewer:" + PW + "@192.168.1.64/x", "rtsp://viewer:" + PW + "@127.0.0.1/x",
                "rtsp://viewer:" + PW + "@169.254.169.254/x", "rtsp://viewer:" + PW + " @192.168.1.64/x", "rtsp://viewer:" + PW + "@192.168.1.64:99999/x")) {
            TestHttp.Res r = setSource(admin, id, "SUB", bad);
            assertThat(r.status()).as(bad).isEqualTo(400);
            assertThat(r.at("error.fieldErrors.rtspUrl")).isNotNull();
            assertThat(r.raw()).doesNotContain(PW).doesNotContain("viewer");
        }
        TestHttp.Res tooLong = setSource(admin, id, "SUB", "rtsp://192.168.1.64/" + "a".repeat(2100));
        assertThat(tooLong.status()).isEqualTo(400);
        assertThat(admin.put("/api/admin/cameras/" + id + "/credentials/SUB", Map.of()).status()).isEqualTo(400);
        assertThat(count("select count(*) from liveview.camera_sources")).isZero();
        // an unknown stream kind or camera is "not found"
        assertThat(setSource(admin, id, "MIDDLE", RTSP).status()).isEqualTo(404);
        assertThat(setSource(admin, UUID.randomUUID().toString(), "SUB", RTSP).status()).isEqualTo(404);
    }

    @Test
    void withoutAnEncryptionKeyNothingIsStoredAndTheMessageIsGeneric() {
        TestHttp admin = admin();
        String id = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        doReturn(false).when(keyring).hasActiveKey();
        try {
            TestHttp.Res r = setSource(admin, id, "SUB", RTSP);
            assertThat(r.status()).isEqualTo(503);
            assertThat(r.at("error.message")).isEqualTo("Camera credential storage is not configured on the server.");
            assertThat(r.raw()).doesNotContain(PW).doesNotContain(TEST_CAMERA_KEY);
            assertThat(count("select count(*) from liveview.camera_sources")).isZero();
            assertThat(admin.get("/api/admin/camera-settings").at("data.credentialStorageConfigured")).isEqualTo(false);
        } finally {
            org.mockito.Mockito.reset(keyring);
        }
    }

    @Test
    void credentialChangesAreRateLimitedPerAdmin() {
        TestHttp admin = admin();
        String id = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        int status = 0;
        for (int i = 0; i < 31; i++) status = admin.put("/api/admin/cameras/" + id + "/credentials/SUB", Map.of("rtspUrl", "http://x")).status();
        assertThat(status).isEqualTo(429);
    }

    // ------------------------------------------------------------------ configuration check

    @Test
    void theTestOnlyChecksTheStoredConfiguration() {
        TestHttp admin = admin();
        String bare = camera(admin, PROJECT_A1, cam("Front", "CAM 01"));
        TestHttp.Res r = admin.post("/api/admin/cameras/" + bare + "/test", null);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.mode")).isEqualTo("CONFIGURATION_ONLY");
        assertThat(r.at("data.ready")).isEqualTo(false);
        assertThat(r.at("data.liveTest")).isEqualTo("NOT_AVAILABLE_YET");
        assertThat(rows(r, "data.checks")).extracting(m -> m.get("name")).containsExactly("CREDENTIAL_STORAGE", "GATEWAY", "SUB_SOURCE");

        String ready = readyCamera(admin, PROJECT_A1, "CAM 02");
        TestHttp.Res ok = admin.post("/api/admin/cameras/" + ready + "/test", null);
        assertThat(ok.at("data.ready")).isEqualTo(true);
        assertThat(ok.raw()).doesNotContain(PW).doesNotContain("rtsp");
        assertThat(auditActions()).contains("CAMERA_TESTED");
        assertThat(admin.post("/api/admin/cameras/" + UUID.randomUUID() + "/test", null).status()).isEqualTo(404);
    }

    // ------------------------------------------------------------------ list, filters

    @Test
    void theListFiltersByProjectSiteStatusAndText() {
        TestHttp admin = admin();
        String a = readyCamera(admin, PROJECT_A1, "ALPHA");
        String b = camera(admin, PROJECT_B1, cam("Bravo yard", "BRAVO"));
        status(admin, a, true);

        assertThat(rows(admin.get("/api/admin/cameras"), "data.items")).hasSize(2);
        assertThat(admin.get("/api/admin/cameras").at("data.total")).isEqualTo(2);
        assertThat(rows(admin.get("/api/admin/cameras?projectId=" + PROJECT_B1), "data.items")).extracting(m -> m.get("id")).containsExactly(b);
        assertThat(rows(admin.get("/api/admin/cameras?active=true"), "data.items")).extracting(m -> m.get("id")).containsExactly(a);
        assertThat(rows(admin.get("/api/admin/cameras?active=false"), "data.items")).extracting(m -> m.get("id")).containsExactly(b);
        assertThat(rows(admin.get("/api/admin/cameras?q=bravo"), "data.items")).extracting(m -> m.get("id")).containsExactly(b);
        assertThat(rows(admin.get("/api/admin/cameras?q=100%25"), "data.items")).isEmpty();
        String siteId = (String) ((Map<?, ?>) admin.get("/api/admin/cameras/" + a).at("data.site")).get("id");
        assertThat(rows(admin.get("/api/admin/cameras?siteId=" + siteId), "data.items")).extracting(m -> m.get("id")).containsExactly(a);
        TestHttp.Res paged = admin.get("/api/admin/cameras?size=1&page=1");
        assertThat(rows(paged, "data.items")).hasSize(1);
        assertThat(paged.at("data.total")).isEqualTo(2);
        assertThat(admin.get("/api/admin/cameras?size=0").status()).isEqualTo(400);
        assertThat(admin.get("/api/admin/cameras?size=500").status()).isEqualTo(400);
        assertThat(admin.get("/api/admin/cameras?projectId=nope").status()).isEqualTo(400);
        assertThat(admin.get("/api/admin/cameras?active=maybe").status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ the customer's own list is unchanged

    @Test
    void theCustomerCameraListStaysEmptyAndIsolatedWhileStreamingIsOff() {
        TestHttp admin = admin();
        String enabled = readyCamera(admin, PROJECT_A1, "CAM 01");
        status(admin, enabled, true);
        readyCamera(admin, PROJECT_A1, "CAM 02"); // stays disabled
        String path = jdbc.sql("select gateway_path from liveview.cameras where id = cast(:c as uuid)").param("c", enabled).query(String.class).single();

        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res r = a.get("/api/projects/" + PROJECT_A1 + "/cameras");
        assertThat(r.status()).isEqualTo(200);
        assertThat(rows(r, "data")).as("streaming is off in this context").isEmpty();
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/summary").at("data.cameraCount")).isEqualTo(0);
        assertThat(r.raw()).doesNotContain(path).doesNotContain("gateway", "rtsp", PW);
        // customer B cannot see project A's cameras, and the admin screens stay closed to customers
        assertThat(signedIn("customer.b@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras").status()).isEqualTo(404);
        assertThat(a.get("/api/admin/cameras").status()).isEqualTo(403);
    }

    // ------------------------------------------------------------------ no secret anywhere

    @Test
    void noSecretAppearsInAnyResponseAuditRowOrLogLine(CapturedOutput output) {
        TestHttp admin = admin();
        String id = readyCamera(admin, PROJECT_A1, "CAM 01");
        Map<String, Object> mainOn = cam("Camera CAM 01", "CAM 01");
        TestHttp.Res current = admin.get("/api/admin/cameras/" + id);
        mainOn.put("siteId", ((Map<?, ?>) current.at("data.site")).get("id"));
        mainOn.put("gatewayId", ((Map<?, ?>) current.at("data.gateway")).get("id"));
        mainOn.put("mainEnabled", true);

        List<String> seen = new ArrayList<>();
        seen.add(current.raw());
        seen.add(admin.put("/api/admin/cameras/" + id, mainOn).raw());
        seen.add(setSource(admin, id, "MAIN", RTSP_MAIN).raw());
        seen.add(setSource(admin, id, "SUB", "http://viewer:" + PW + "@10.0.0.1/x").raw()); // rejected
        seen.add(setSource(admin, id, "SUB", "rtsp://viewer:" + PW + "@localhost/x").raw()); // rejected
        seen.add(admin.raw("PUT", "/api/admin/cameras/" + id + "/credentials/SUB", "{\"rtspUrl\": \"rtsp://viewer:" + PW + "@10.0.0.1/x",
                csrfHeaders(admin)).raw()); // broken JSON
        seen.add(admin.raw("PUT", "/api/admin/cameras/" + id + "/credentials/SUB", "{\"rtspUrl\": 12345, \"note\": \"" + PW + "\"}",
                csrfHeaders(admin)).raw());
        seen.add(status(admin, id, true).raw());
        seen.add(admin.post("/api/admin/cameras/" + id + "/test", null).raw());
        seen.add(admin.get("/api/admin/cameras").raw());
        seen.add(admin.get("/api/admin/cameras/" + id).raw());
        seen.add(admin.get("/api/admin/camera-sites").raw());
        seen.add(admin.get("/api/admin/camera-gateways").raw());
        seen.add(admin.get("/api/admin/camera-settings").raw());
        seen.add(admin.send("DELETE", "/api/admin/cameras/" + id + "/credentials/MAIN", null, Map.of()).raw());
        seen.add(admin.put("/api/admin/cameras/" + id + "/project", Map.of("projectId", PROJECT_B1)).raw());
        seen.add(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras").raw());

        List<Map<String, Object>> stored = jdbc.sql("select camera_id::text as c, rtsp_ciphertext, rtsp_nonce from liveview.camera_sources").query().listOfRows();
        assertThat(stored).isNotEmpty();
        List<String> forbidden = new ArrayList<>(List.of(PW, "viewer:", "192.168.1.64", TEST_CAMERA_KEY, "Channels/10"));
        forbidden.add(jdbc.sql("select gateway_path from liveview.cameras").query(String.class).list().get(0));
        for (Map<String, Object> s : stored) {
            byte[] ct = (byte[]) s.get("rtsp_ciphertext");
            forbidden.add(Base64.getEncoder().encodeToString(ct));
            forbidden.add(HexFormat.of().formatHex(ct));
        }

        List<String> haystacks = new ArrayList<>(seen);
        auditRows().forEach(a -> haystacks.add(String.valueOf(a.get("details")) + a.get("action") + a.get("entity_id")));
        haystacks.add(output.getAll());
        for (String h : haystacks) {
            for (String secret : forbidden) assertThat(h).as("a secret leaked: " + secret.substring(0, Math.min(6, secret.length())) + "...").doesNotContain(secret);
        }
    }

    private static Map<String, String> csrfHeaders(TestHttp admin) {
        if (admin.cookie("XSRF-TOKEN") == null) admin.get("/api/auth/csrf");
        return Map.of("X-XSRF-TOKEN", admin.cookie("XSRF-TOKEN"), "Content-Type", "application/json");
    }
}
