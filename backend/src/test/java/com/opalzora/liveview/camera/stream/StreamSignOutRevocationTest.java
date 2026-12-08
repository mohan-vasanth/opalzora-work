package com.opalzora.liveview.camera.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.StreamIntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Signing out or changing the password ends the user's live views, and old tokens cannot start new media access. */
class StreamSignOutRevocationTest extends StreamIntegrationTestBase {

    private static final String NEW_PASSWORD = "BrandNew-Home-2027";

    @BeforeEach
    void open() {
        openHours(PROJECT_A1);
    }

    private record Live(Rig rig, String token, String path, String sessionId) {}

    private Live watching(Rig r, TestHttp who, String mediaSessionId) {
        TestHttp.Res g = grant(who, PROJECT_A1, r.cameraId(), "SUB");
        assertThat(g.status()).as(g.raw()).isEqualTo(201);
        String path = (String) g.at("data.path");
        MEDIA.addWebrtcSession(mediaSessionId, path);
        assertThat(webhook(read((String) g.at("data.token"), path)).status()).isEqualTo(200);
        return new Live(r, (String) g.at("data.token"), path, (String) g.at("data.sessionId"));
    }

    private Map<String, Object> row(String sessionId) {
        return jdbc.sql("select revoked_at is not null as revoked, ended_at is not null as ended from liveview.stream_sessions where id = cast(:i as uuid)")
                .param("i", sessionId).query().singleRow();
    }

    private String revokedReasons() {
        return auditRows().stream().filter(a -> "STREAM_REVOKED".equals(a.get("action"))).map(a -> String.valueOf(a.get("details"))).reduce("", String::concat);
    }

    @Test
    void signingOutEndsTheUsersLiveViewsAndTheirTokensStopWorking() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        Live l = watching(r, a, "m1");

        assertThat(a.post("/api/auth/logout", null).status()).isEqualTo(200);

        assertThat(row(l.sessionId())).containsEntry("revoked", true).containsEntry("ended", true);
        assertThat(webhook(read(l.token(), l.path())).status()).as("the token no longer authorizes media access").isEqualTo(401);
        assertThat(MEDIA.webrtcSessionIds()).as("the connection was disconnected").isEmpty();
        assertThat(revokedReasons()).contains("LOGOUT").doesNotContain(l.token());
    }

    @Test
    void anOldTokenStaysDeadAfterSigningBackInButANewGrantWorks() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        Live old = watching(r, a, "m1");
        a.post("/api/auth/logout", null);

        TestHttp again = customerA();
        assertThat(webhook(read(old.token(), old.path())).status()).isEqualTo(401);
        Live fresh = watching(r, again, "m2");
        assertThat(webhook(read(fresh.token(), fresh.path())).status()).isEqualTo(200);
    }

    @Test
    void anotherUsersLiveViewIsNotAffectedByTheLogout() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Live customer = watching(r, customerA(), "m1");
        Live adminView = watching(r, admin(), "m2");
        TestHttp a = customerA();
        a.post("/api/auth/logout", null);
        assertThat(webhook(read(customer.token(), customer.path())).status()).isEqualTo(401);
        assertThat(webhook(read(adminView.token(), adminView.path())).status()).as("the admin's own view carries on").isEqualTo(200);
    }

    @Test
    void changingThePasswordEndsTheUsersLiveViewsAndTheirTokensStopWorking() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        Live l = watching(r, a, "m1");

        TestHttp.Res change = a.put("/api/auth/password", Map.of("currentPassword", PASSWORD, "newPassword", NEW_PASSWORD));
        assertThat(change.status()).as(change.raw()).isEqualTo(200);

        assertThat(row(l.sessionId())).containsEntry("revoked", true).containsEntry("ended", true);
        assertThat(webhook(read(l.token(), l.path())).status()).isEqualTo(401);
        assertThat(MEDIA.webrtcSessionIds()).isEmpty();
        assertThat(revokedReasons()).contains("PASSWORD_CHANGED");
        assertThat(a.get("/api/auth/me").status()).as("the password change itself keeps working: the new session is signed in").isEqualTo(200);
    }

    @Test
    void aFailedPasswordChangeDoesNotEndAnyLiveView() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        Live l = watching(r, a, "m1");
        assertThat(a.put("/api/auth/password", Map.of("currentPassword", "Wrong-Current-1", "newPassword", NEW_PASSWORD)).status()).isEqualTo(400);
        assertThat(webhook(read(l.token(), l.path())).status()).isEqualTo(200);
    }

    @Test
    void theUsersTokenCutOffAloneRefusesEverythingIssuedBeforeIt() throws InterruptedException {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        Live before = watching(r, customerA(), "m1");
        Thread.sleep(1100); // the cut-off is whole seconds, like the sign-in token times it is compared with
        // a cut-off with no revoke at all (as left by a password change whose revoke could not run)
        jdbc.sql("update liveview.profiles set tokens_valid_after = :t where id = cast(:u as uuid)")
                .param("t", OffsetDateTime.ofInstant(now().truncatedTo(java.time.temporal.ChronoUnit.SECONDS), ZoneOffset.UTC))
                .param("u", FakeSupabaseAuth.CUSTOMER_A.toString()).update();
        assertThat(row(before.sessionId())).containsEntry("revoked", false);
        assertThat(webhook(read(before.token(), before.path())).status()).as("issued before the cut-off").isEqualTo(401);

        Thread.sleep(1100); // a token issued within the cut-off's own second is refused too, so sign in a full second later
        Live after = watching(r, customerA(), "m2"); // signs in again, after the cut-off
        assertThat(webhook(read(after.token(), after.path())).status()).as("issued after the cut-off").isEqualTo(200);
        assertThat(webhook(read(before.token(), before.path())).status()).as("the old one stays refused").isEqualTo(401);
    }

    @Test
    void aSessionRevokedInTheDatabaseIsRefusedEvenWhenTheMediaServerCannotBeReached() {
        Rig r = liveRig(admin(), PROJECT_A1, "Front", "CAM 01", "10.8.0.11");
        TestHttp a = customerA();
        Live l = watching(r, a, "m1");
        MEDIA.setUnavailable(true);
        assertThat(a.post("/api/auth/logout", null).status()).as("signing out is not blocked by the media server").isEqualTo(200);
        assertThat(row(l.sessionId())).containsEntry("revoked", true).containsEntry("ended", false);
        assertThat(webhook(read(l.token(), l.path())).status()).as("the token is dead from the moment of the database change").isEqualTo(401);
        MEDIA.setUnavailable(false);
        sweeper.run();
        assertThat(MEDIA.webrtcSessionIds()).as("and the sweeper cuts the connection once the media server is back").isEmpty();
    }
}
