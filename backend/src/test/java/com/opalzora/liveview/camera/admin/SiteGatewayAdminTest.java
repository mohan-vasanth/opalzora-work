package com.opalzora.liveview.camera.admin;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** CCTV Phase B: sites and gateways. */
class SiteGatewayAdminTest extends IntegrationTestBase {

    private static final String WG_KEY = "B".repeat(43) + "="; // 44 characters, the shape of a WireGuard public key

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private static Map<String, Object> siteBody(String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("connectionType", "BROADBAND");
        return m;
    }

    private static Map<String, Object> gatewayBody(String name, String ip) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("tunnelIp", ip);
        return m;
    }

    private String site(TestHttp a, String name) {
        TestHttp.Res r = a.post("/api/admin/camera-sites", siteBody(name));
        assertThat(r.status()).as(r.raw()).isEqualTo(201);
        return (String) r.at("data.id");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> rows(TestHttp.Res r) {
        return (List<Map<String, Object>>) r.at("data");
    }

    // ------------------------------------------------------------------ sites

    @Test
    void anAdminCanCreateViewEditAndListSites() {
        TestHttp admin = admin();
        Map<String, Object> body = siteBody("  Hyderabad Plot 12 ");
        body.put("location", "Gachibowli, Hyderabad");
        body.put("connectionType", "4G");
        TestHttp.Res created = admin.post("/api/admin/camera-sites", body);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.at("data.name")).isEqualTo("Hyderabad Plot 12");
        assertThat(created.at("data.connectionType")).isEqualTo("4G");
        assertThat(created.at("data.active")).isEqualTo(true);
        assertThat(created.at("data.gatewayCount")).isEqualTo(0);
        assertThat(created.at("data.cameraCount")).isEqualTo(0);
        String id = (String) created.at("data.id");

        body.put("name", "Hyderabad Plot 12A");
        body.put("connectionType", "5G");
        body.put("active", false);
        TestHttp.Res edited = admin.put("/api/admin/camera-sites/" + id, body);
        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.at("data.name")).isEqualTo("Hyderabad Plot 12A");
        assertThat(edited.at("data.connectionType")).isEqualTo("5G");
        assertThat(edited.at("data.active")).isEqualTo(false);
        assertThat(admin.get("/api/admin/camera-sites/" + id).at("data.location")).isEqualTo("Gachibowli, Hyderabad");
        assertThat(rows(admin.get("/api/admin/camera-sites"))).hasSize(1);
        assertThat(auditActions()).contains("SITE_CREATED", "SITE_UPDATED");
        assertThat(admin.get("/api/admin/camera-sites/" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(admin.get("/api/admin/camera-sites/not-a-uuid").status()).isEqualTo(404);
    }

    @Test
    void siteNamesAreUniqueIgnoringCaseAndInputIsValidated() {
        TestHttp admin = admin();
        String id = site(admin, "North Plant");
        TestHttp.Res dup = admin.post("/api/admin/camera-sites", siteBody("north PLANT"));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.at("error.fieldErrors.name")).isEqualTo("A site with this name already exists.");
        String other = site(admin, "South Plant");
        assertThat(admin.put("/api/admin/camera-sites/" + other, siteBody("NORTH plant")).status()).isEqualTo(409);
        assertThat(admin.put("/api/admin/camera-sites/" + id, siteBody("North Plant")).status()).as("keeping its own name is fine").isEqualTo(200);

        Map<String, Object> bad = siteBody(" ");
        bad.put("connectionType", "DIALUP");
        bad.put("location", "x".repeat(201));
        TestHttp.Res r = admin.post("/api/admin/camera-sites", bad);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.at("error.fieldErrors.name")).isEqualTo("Enter the site name.");
        assertThat(r.at("error.fieldErrors.connectionType")).isEqualTo("Choose BROADBAND, 4G, 5G or UNKNOWN.");
        assertThat(r.at("error.fieldErrors.location")).isEqualTo("Use at most 200 characters.");
        Map<String, Object> noType = new LinkedHashMap<>();
        noType.put("name", "Plant");
        assertThat(admin.post("/api/admin/camera-sites", noType).at("error.fieldErrors.connectionType")).isEqualTo("Choose the connection type.");
        assertThat(admin.post("/api/admin/camera-sites", siteBody("x".repeat(81))).status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ gateways

    @Test
    void anAdminCanRegisterEditAndListGatewaysOfASite() {
        TestHttp admin = admin();
        String siteA = site(admin, "Site A");
        String siteB = site(admin, "Site B");

        Map<String, Object> body = gatewayBody("  Mini PC 1 ", "10.8.0.11");
        body.put("wgPublicKey", WG_KEY);
        TestHttp.Res created = admin.post("/api/admin/camera-sites/" + siteA + "/gateways", body);
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.at("data.name")).isEqualTo("Mini PC 1");
        assertThat(created.at("data.siteId")).isEqualTo(siteA);
        assertThat(created.at("data.siteName")).isEqualTo("Site A");
        assertThat(created.at("data.tunnelIp")).isEqualTo("10.8.0.11");
        assertThat(created.at("data.status")).isEqualTo("PENDING");
        assertThat(created.at("data.wgPublicKey")).isEqualTo(WG_KEY);
        assertThat(created.at("data.lastSeenAt")).isNull();
        // no agent token or hash exists or is returned
        assertThat(created.raw()).doesNotContain("token").doesNotContain("Token");
        assertThat(jdbc.sql("select agent_token_hash is null from liveview.site_gateways").query(Boolean.class).single()).isTrue();
        String id = (String) created.at("data.id");

        admin.post("/api/admin/camera-sites/" + siteB + "/gateways", gatewayBody("Mini PC 2", "10.8.0.12"));
        assertThat(rows(admin.get("/api/admin/camera-gateways"))).hasSize(2);
        assertThat(rows(admin.get("/api/admin/camera-gateways?siteId=" + siteA))).extracting(m -> m.get("id")).containsExactly(id);
        assertThat(admin.get("/api/admin/camera-gateways?siteId=" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(admin.get("/api/admin/camera-sites/" + siteA).at("data.gatewayCount")).isEqualTo(1);

        TestHttp.Res edited = admin.put("/api/admin/camera-gateways/" + id, gatewayBody("Mini PC 1b", "10.8.0.21"));
        assertThat(edited.status()).isEqualTo(200);
        assertThat(edited.at("data.tunnelIp")).isEqualTo("10.8.0.21");
        assertThat(edited.at("data.wgPublicKey")).as("an edit without a key clears it").isNull();
        assertThat(edited.at("data.siteId")).isEqualTo(siteA);
        assertThat(auditActions()).contains("GATEWAY_REGISTERED", "GATEWAY_UPDATED");
        assertThat(admin.get("/api/admin/camera-gateways/" + id).status()).isEqualTo(200);
        assertThat(admin.get("/api/admin/camera-gateways/" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/camera-sites/" + UUID.randomUUID() + "/gateways", gatewayBody("X", "10.8.0.30")).status()).isEqualTo(404);
    }

    @Test
    void tunnelAddressesMustBePrivateIpv4AndUnique() {
        TestHttp admin = admin();
        String site = site(admin, "Site A");
        for (String ok : List.of("10.0.0.1", "172.16.5.4", "172.31.255.254", "192.168.1.1")) {
            assertThat(admin.post("/api/admin/camera-sites/" + site + "/gateways", gatewayBody("GW " + ok, ok)).status()).as(ok).isEqualTo(201);
        }
        for (String bad : List.of("8.8.8.8", "172.32.0.1", "192.169.0.1", "127.0.0.1", "169.254.1.1", "10.0.0.256", "10.0.0", "10.0.0.1/24",
                "10.00.0.1", "10.0.0.01", "::1", "fd00::1", "gateway.local", "10.0.0.1 ", "1e1.0.0.1")) {
            // "10.0.0.1 " is trimmed to an address that is already taken, so it fails for that reason
            TestHttp.Res r = admin.post("/api/admin/camera-sites/" + site + "/gateways", gatewayBody("Bad", bad));
            assertThat(r.status()).as("'" + bad + "'").isEqualTo(400);
            assertThat(r.at("error.fieldErrors.tunnelIp")).as(bad).isNotNull();
        }
        TestHttp.Res dup = admin.post("/api/admin/camera-sites/" + site + "/gateways", gatewayBody("Another", "10.0.0.1"));
        assertThat(dup.at("error.fieldErrors.tunnelIp")).isEqualTo("Another gateway already uses this tunnel address.");
        // addresses are unique across sites too
        String other = site(admin, "Site B");
        assertThat(admin.post("/api/admin/camera-sites/" + other + "/gateways", gatewayBody("Elsewhere", "10.0.0.1")).status()).isEqualTo(400);
        assertThat(jdbc.sql("select count(*) from liveview.site_gateways").query(Long.class).single()).isEqualTo(4L);
    }

    @Test
    void gatewayNamesAndKeysAreChecked() {
        TestHttp admin = admin();
        String siteA = site(admin, "Site A");
        String siteB = site(admin, "Site B");
        Map<String, Object> first = gatewayBody("Mini PC", "10.8.0.11");
        first.put("wgPublicKey", WG_KEY);
        assertThat(admin.post("/api/admin/camera-sites/" + siteA + "/gateways", first).status()).isEqualTo(201);

        assertThat(admin.post("/api/admin/camera-sites/" + siteA + "/gateways", gatewayBody("mini pc", "10.8.0.12")).at("error.fieldErrors.name"))
                .isEqualTo("This site already has a gateway with this name.");
        assertThat(admin.post("/api/admin/camera-sites/" + siteB + "/gateways", gatewayBody("Mini PC", "10.8.0.13")).status())
                .as("the same name at another site is fine").isEqualTo(201);

        Map<String, Object> sameKey = gatewayBody("Other", "10.8.0.14");
        sameKey.put("wgPublicKey", WG_KEY);
        assertThat(admin.post("/api/admin/camera-sites/" + siteB + "/gateways", sameKey).at("error.fieldErrors.wgPublicKey"))
                .isEqualTo("Another gateway already uses this key.");
        Map<String, Object> badKey = gatewayBody("Other", "10.8.0.15");
        badKey.put("wgPublicKey", "not-a-key");
        assertThat(admin.post("/api/admin/camera-sites/" + siteB + "/gateways", badKey).at("error.fieldErrors.wgPublicKey"))
                .isEqualTo("A WireGuard public key is 44 characters of base64 ending with =.");
        Map<String, Object> longKey = gatewayBody("Other", "10.8.0.15");
        longKey.put("wgPublicKey", "A".repeat(60));
        assertThat(admin.post("/api/admin/camera-sites/" + siteB + "/gateways", longKey).status()).isEqualTo(400);
        assertThat(admin.post("/api/admin/camera-sites/" + siteB + "/gateways", gatewayBody(" ", "10.8.0.16")).at("error.fieldErrors.name"))
                .isEqualTo("Enter the gateway name.");
        assertThat(admin.post("/api/admin/camera-sites/" + siteB + "/gateways", gatewayBody("Other", " ")).at("error.fieldErrors.tunnelIp"))
                .isEqualTo("Enter the tunnel address.");
    }

    @Test
    void aGatewayCannotBeAddedToAnInactiveSite() {
        TestHttp admin = admin();
        String site = site(admin, "Site A");
        Map<String, Object> off = siteBody("Site A");
        off.put("active", false);
        admin.put("/api/admin/camera-sites/" + site, off);
        TestHttp.Res r = admin.post("/api/admin/camera-sites/" + site + "/gateways", gatewayBody("GW", "10.8.0.11"));
        assertThat(r.status()).isEqualTo(409);
        assertThat(r.at("error.fieldErrors.siteId")).asString().contains("inactive");
    }

    // ------------------------------------------------------------------ revoking

    @Test
    void revokingAGatewayDisablesItsCamerasAndFreezesIt() {
        TestHttp admin = admin();
        String site = site(admin, "Site A");
        String gw = (String) admin.post("/api/admin/camera-sites/" + site + "/gateways", gatewayBody("GW", "10.8.0.11")).at("data.id");
        // two cameras use the gateway: one enabled (set up directly, as Phase B's UI would), one disabled
        for (String[] c : new String[][] {{"CAM 01", "true", "gp01abcdefghijklmnopqrstuvwxyz01"}, {"CAM 02", "false", "gp02abcdefghijklmnopqrstuvwxyz02"}}) {
            jdbc.sql("""
                    insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, is_active, site_id, gateway_id)
                    values (cast(:p as uuid), :n, :i, :pos, :path, :act, cast(:s as uuid), cast(:g as uuid))
                    """).param("p", PROJECT_A1).param("n", c[0]).param("i", c[0]).param("pos", c[0].endsWith("1") ? 1 : 2)
                    .param("path", c[2]).param("act", Boolean.parseBoolean(c[1])).param("s", site).param("g", gw).update();
        }
        assertThat(admin.get("/api/admin/camera-gateways/" + gw).at("data.cameraCount")).isEqualTo(2);

        TestHttp.Res r = admin.post("/api/admin/camera-gateways/" + gw + "/revoke", null);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.status")).isEqualTo("REVOKED");
        assertThat(jdbc.sql("select count(*) from liveview.cameras where is_active").query(Long.class).single()).isZero();
        assertThat(rows(signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/cameras"))).isEmpty();
        assertThat(auditActions()).contains("GATEWAY_REVOKED", "CAMERA_DISABLED");
        // revoking again changes nothing; a revoked gateway cannot be edited
        long events = auditActions().stream().filter("GATEWAY_REVOKED"::equals).count();
        assertThat(admin.post("/api/admin/camera-gateways/" + gw + "/revoke", null).status()).isEqualTo(200);
        assertThat(auditActions().stream().filter("GATEWAY_REVOKED"::equals).count()).isEqualTo(events);
        TestHttp.Res edit = admin.put("/api/admin/camera-gateways/" + gw, gatewayBody("GW2", "10.8.0.99"));
        assertThat(edit.status()).isEqualTo(409);
        assertThat(edit.at("error.message")).isEqualTo("A revoked gateway cannot be changed.");
        assertThat(admin.post("/api/admin/camera-gateways/" + UUID.randomUUID() + "/revoke", null).status()).isEqualTo(404);
    }

}
