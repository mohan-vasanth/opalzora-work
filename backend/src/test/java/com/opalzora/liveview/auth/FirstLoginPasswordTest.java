package com.opalzora.liveview.auth;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.Map;
import org.junit.jupiter.api.Test;

class FirstLoginPasswordTest extends IntegrationTestBase {

    private static final String TEMP = FakeSupabaseAuth.TEMP_PASSWORD;
    private static final String NEW_PASSWORD = "BrandNew-Home-2027";

    private static Map<String, String> change(String current, String next) {
        return Map.of("currentPassword", current, "newPassword", next);
    }

    @Test
    void temporaryPasswordOnlyAllowsIdentityPasswordChangeAndSignOut() {
        TestHttp h = signedIn("new.customer@opalzora.test");

        TestHttp.Res me = h.get("/api/auth/me");
        assertThat(me.status()).isEqualTo(200);
        assertThat(me.at("data.mustChangePassword")).isEqualTo(true);

        for (String path : new String[] {"/api/projects", "/api/projects/" + PROJECT_A1, "/api/admin/audit-logs"}) {
            TestHttp.Res r = h.get(path);
            if (path.startsWith("/api/admin")) {
                assertThat(r.status()).isEqualTo(403); // role check happens first
            } else {
                assertThat(r.status()).isEqualTo(403);
                assertThat(r.code()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
            }
        }
    }

    @Test
    void wrongCurrentPasswordIsRejectedWithAFieldError() {
        TestHttp h = signedIn("new.customer@opalzora.test");
        TestHttp.Res r = h.put("/api/auth/password", change("Not-The-Temp-1", NEW_PASSWORD));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.at("error.fieldErrors.currentPassword")).isEqualTo("Current password is incorrect.");
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.NEW_CUSTOMER)).isEqualTo(TEMP);
        assertThat(auditActions()).contains("PASSWORD_CHANGE_FAILED");
    }

    @Test
    void weakOrUnchangedPasswordsAreRejectedByTheServer() {
        TestHttp h = signedIn("new.customer@opalzora.test");
        assertThat(h.put("/api/auth/password", change(TEMP, "short1")).at("error.fieldErrors.newPassword"))
                .isEqualTo("Use at least 10 characters.");
        assertThat(h.put("/api/auth/password", change(TEMP, "onlyletterspassword")).at("error.fieldErrors.newPassword"))
                .isEqualTo("Use both letters and numbers.");
        assertThat(h.put("/api/auth/password", change(TEMP, TEMP)).at("error.fieldErrors.newPassword"))
                .isEqualTo("Choose a password different from the current one.");
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.NEW_CUSTOMER)).isEqualTo(TEMP);
    }

    @Test
    void successfulChangeClearsTheFlagRotatesTheSessionAndEndsOtherSessions() {
        TestHttp otherDevice = signedIn("new.customer@opalzora.test");
        TestHttp h = signedIn("new.customer@opalzora.test");
        String oldAccess = h.cookie("lv_at");

        TestHttp.Res r = h.put("/api/auth/password", change(TEMP, NEW_PASSWORD));
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.mustChangePassword")).isEqualTo(false);
        assertThat(r.setCookie("lv_at")).contains("HttpOnly", "Secure", "SameSite=Strict");
        assertThat(h.cookie("lv_at")).isNotEqualTo(oldAccess);

        // new session works and the portal is unlocked
        assertThat(h.get("/api/projects").status()).isEqualTo(200);
        // the old token from this browser no longer works
        TestHttp replay = http();
        replay.setCookie("lv_at", oldAccess, "/api");
        assertThat(replay.get("/api/auth/me").status()).isEqualTo(401);
        // the other device is signed out: its token and its refresh token are both rejected
        assertThat(otherDevice.get("/api/auth/me").status()).isEqualTo(401);
        assertThat(otherDevice.post("/api/auth/refresh", null).status()).isEqualTo(401);

        // identity provider has the new password; temporary one no longer signs in
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.NEW_CUSTOMER)).isEqualTo(NEW_PASSWORD);
        assertThat(http().login("new.customer@opalzora.test", TEMP).status()).isEqualTo(401);
        assertThat(http().login("new.customer@opalzora.test", NEW_PASSWORD).at("data.mustChangePassword")).isEqualTo(false);
        assertThat(auditActions()).contains("PASSWORD_CHANGED");
        assertThat(auditRows()).extracting(row -> (String) row.get("details")).noneMatch(d -> d.contains(NEW_PASSWORD) || d.contains(TEMP));
    }

    @Test
    void passwordChangeRequiresCsrfAndSignIn() {
        TestHttp h = signedIn("new.customer@opalzora.test").withoutAutoCsrf();
        TestHttp.Res noCsrf = h.put("/api/auth/password", change(TEMP, NEW_PASSWORD));
        assertThat(noCsrf.status()).isEqualTo(403);
        assertThat(noCsrf.code()).isEqualTo("CSRF_INVALID");

        TestHttp.Res anonymous = http().put("/api/auth/password", change(TEMP, NEW_PASSWORD));
        assertThat(anonymous.status()).isEqualTo(401);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.NEW_CUSTOMER)).isEqualTo(TEMP);
    }

    /** R4 / F-07 — the provider accepts the new password but the follow-up sign-in fails. */
    @Test
    void passwordChangeStaysSafeWhenTheNewSignInFails() {
        TestHttp h = signedIn("new.customer@opalzora.test");
        String oldAccess = h.cookie("lv_at");
        AUTH.failNextPasswordGrantWith(NEW_PASSWORD);

        TestHttp.Res r = h.put("/api/auth/password", change(TEMP, NEW_PASSWORD));
        assertThat(r.status()).isEqualTo(503);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.NEW_CUSTOMER)).isEqualTo(NEW_PASSWORD); // already changed at the provider

        // Old sessions must not survive the change just because the last step failed.
        TestHttp replay = http();
        replay.setCookie("lv_at", oldAccess, "/api");
        assertThat(replay.get("/api/auth/me").status()).isEqualTo(401);

        // The user signs in with the new password and is not asked to change it again.
        TestHttp.Res login = http().login("new.customer@opalzora.test", NEW_PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.at("data.mustChangePassword")).isEqualTo(false);
    }

    /** R4 / F-07 — never change a password unless the re-authentication proved it is the signed-in user. */
    @Test
    void passwordIsNotChangedWhenReauthenticationReturnsADifferentAccount() {
        TestHttp h = signedIn("customer.a@opalzora.test");
        AUTH.issueNextPasswordGrantFor(FakeSupabaseAuth.CUSTOMER_B);

        TestHttp.Res r = h.put("/api/auth/password", change(PASSWORD, NEW_PASSWORD));
        assertThat(r.status()).isEqualTo(503);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.CUSTOMER_A)).isEqualTo(PASSWORD);
        assertThat(h.get("/api/auth/me").status()).isEqualTo(200);
        assertThat(auditRows()).extracting(row -> (String) row.get("details")).anyMatch(d -> d.contains("identity_mismatch"));
    }

    @Test
    void regularCustomerCanAlsoChangePassword() {
        TestHttp h = signedIn("customer.b@opalzora.test");
        assertThat(h.put("/api/auth/password", change(PASSWORD, NEW_PASSWORD)).status()).isEqualTo(200);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.CUSTOMER_B)).isEqualTo(NEW_PASSWORD);
    }
}
