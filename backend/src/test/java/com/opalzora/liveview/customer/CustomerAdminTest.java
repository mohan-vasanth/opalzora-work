package com.opalzora.liveview.customer;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Phase 4A — admin customer management. */
class CustomerAdminTest extends IntegrationTestBase {

    private static final String ADMIN_SET_PASSWORD = "Admin-Set-Pw-2026";

    private static Map<String, String> newCustomer(String email) {
        return newCustomer(email, ADMIN_SET_PASSWORD);
    }

    private static Map<String, String> newCustomer(String email, String password) {
        return Map.of("fullName", "Priya Raman (test)", "email", email, "phone", "98765 43210",
                "temporaryPassword", password);
    }

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private static void pauseOneSecond() {
        try {
            Thread.sleep(1100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ who may call

    @Test
    void onlyAdminsMayManageCustomers() {
        assertThat(http().get("/api/admin/customers").status()).isEqualTo(401);
        TestHttp customer = signedIn("customer.a@opalzora.test");
        assertThat(customer.get("/api/admin/customers").status()).isEqualTo(403);
        assertThat(customer.post("/api/admin/customers", newCustomer("x@opalzora.test")).status()).isEqualTo(403);
        assertThat(customer.get("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B).status()).isEqualTo(403);
        assertThat(customer.send("PATCH", "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/status", Map.of("active", false), Map.of()).status())
                .isEqualTo(403);
        assertThat(customer.post("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/reset-password", null).status()).isEqualTo(403);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.CUSTOMER_B)).isEqualTo(PASSWORD);
        assertThat(AUTH.userExists("x@opalzora.test")).isFalse();
    }

    @Test
    void writesNeedCsrf() {
        TestHttp h = admin().withoutAutoCsrf();
        TestHttp.Res r = h.post("/api/admin/customers", newCustomer("csrf@opalzora.test"));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("CSRF_INVALID");
        assertThat(AUTH.userExists("csrf@opalzora.test")).isFalse();
    }

    // ------------------------------------------------------------------ create

    @Test
    void adminCreatesACustomerWithAManuallyEnteredTemporaryPasswordWhoMustCompleteAccountSetup() {
        TestHttp.Res r = admin().post("/api/admin/customers", newCustomer("Priya.Raman@Opalzora.test"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.at("data.email")).isEqualTo("priya.raman@opalzora.test");
        assertThat(r.at("data.active")).isEqualTo(true);
        assertThat(r.at("data.mustChangePassword")).isEqualTo(true);
        assertThat(r.at("data.projectCount")).isEqualTo(0);
        assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-store");

        assertThat(r.raw()).doesNotContain("temporaryPassword", ADMIN_SET_PASSWORD);
        assertThat(AUTH.passwordOf(UUID.fromString((String) r.at("data.id")))).isNotBlank().isNotEqualTo(ADMIN_SET_PASSWORD);

        TestHttp customer = http();
        TestHttp.Res login = customer.login("priya.raman@opalzora.test", ADMIN_SET_PASSWORD);
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.at("data.role")).isEqualTo("CUSTOMER");
        assertThat(login.at("data.mustChangePassword")).isEqualTo(true);
        assertThat(login.at("data.mustCompleteAccountSetup")).isEqualTo(true);
        assertThat(login.at("data.username")).isNull();
        assertThat(customer.get("/api/projects").status()).isEqualTo(403);
        assertThat(customer.put("/api/auth/password", Map.of("currentPassword", ADMIN_SET_PASSWORD,
                "newPassword", "Brand-New-Passw0rd")).status()).isEqualTo(403);
        assertThat(customer.post("/api/auth/refresh", null).status()).isEqualTo(401);
    }

    @Test
    void aMissingTemporaryPasswordIsRejectedAndCreatesNothing() {
        TestHttp.Res r = admin().post("/api/admin/customers", Map.of("fullName", "Missing Password", "email", "missing@opalzora.test"));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.at("error.fieldErrors.temporaryPassword")).isEqualTo("Enter a temporary password.");
        assertThat(AUTH.userExists("missing@opalzora.test")).isFalse();
    }

    @Test
    void aWeakTemporaryPasswordIsRejectedByTheSamePolicyAsASelfServiceChange() {
        TestHttp.Res r = admin().post("/api/admin/customers", newCustomer("weak@opalzora.test", "short1"));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.at("error.fieldErrors.temporaryPassword")).isEqualTo("Use at least 10 characters.");
        assertThat(AUTH.userExists("weak@opalzora.test")).isFalse();
    }

    @Test
    void firstTimeAccountSetupEnablesUsernameLoginAndInvalidatesTheTemporaryPassword() {
        assertThat(admin().post("/api/admin/customers", newCustomer("firstlogin@opalzora.test")).status()).isEqualTo(201);
        TestHttp customer = http();
        assertThat(customer.login("firstlogin@opalzora.test", ADMIN_SET_PASSWORD).status()).isEqualTo(200);
        TestHttp.Res changed = customer.put("/api/auth/account-setup", Map.of("username", "First.Customer",
                "newPassword", "Brand-New-Passw0rd", "confirmNewPassword", "Brand-New-Passw0rd"));
        assertThat(changed.status()).isEqualTo(200);
        assertThat(changed.at("data.username")).isEqualTo("first.customer");
        assertThat(changed.at("data.mustCompleteAccountSetup")).isEqualTo(false);
        assertThat(changed.at("data.mustChangePassword")).isEqualTo(false);
        assertThat(changed.raw()).doesNotContain("Brand-New-Passw0rd", ADMIN_SET_PASSWORD);
        assertThat(customer.get("/api/projects").status()).isEqualTo(200);
        assertThat(customer.get("/api/projects/" + PROJECT_B1).status()).isEqualTo(404);

        assertThat(http().login("first.customer", ADMIN_SET_PASSWORD).status()).isEqualTo(401);
        assertThat(http().login("firstlogin@opalzora.test", ADMIN_SET_PASSWORD).status()).isEqualTo(401);
        assertThat(http().login("firstlogin@opalzora.test", "Brand-New-Passw0rd").status()).isEqualTo(401);
        TestHttp fresh = http();
        TestHttp.Res freshLogin = fresh.login("first.customer", "Brand-New-Passw0rd");
        assertThat(freshLogin.status()).isEqualTo(200);
        assertThat(freshLogin.at("data.mustChangePassword")).isEqualTo(false);
        assertThat(freshLogin.at("data.email")).isEqualTo("firstlogin@opalzora.test");
        assertThat(fresh.get("/api/projects").status()).isEqualTo(200);
        assertThat(jdbc.sql("""
                select temporary_password_verifier is null and setup_password_verifier is null and setup_session_hash is null
                from liveview.profiles where email = 'firstlogin@opalzora.test'
                """).query(Boolean.class).single()).isTrue();
        assertThat(http().login("customer.a@opalzora.test", PASSWORD).status()).isEqualTo(200);
        assertThat(http().login("admin@opalzora.test", PASSWORD).status()).isEqualTo(200);
    }

    @Test
    void creationAndProfileResponsesAndAuditDoNotContainTheTemporaryPassword() {
        TestHttp.Res created = admin().post("/api/admin/customers", newCustomer("nolog@opalzora.test"));
        String id = (String) created.at("data.id");
        TestHttp.Res again = admin().get("/api/admin/customers/" + id);
        assertThat(created.raw()).doesNotContain("temporaryPassword", ADMIN_SET_PASSWORD);
        assertThat(again.raw()).doesNotContain("temporaryPassword", ADMIN_SET_PASSWORD);

        String verifier = jdbc.sql("select temporary_password_verifier from liveview.profiles where id = :id")
                .param("id", UUID.fromString(id)).query(String.class).single();
        assertThat(verifier).isNotBlank().isNotEqualTo(ADMIN_SET_PASSWORD);
        assertThat(new BCryptPasswordEncoder().matches(ADMIN_SET_PASSWORD, verifier)).isTrue();
        assertThat(auditRows()).extracting(row -> String.valueOf(row.get("details")) + row.get("entity_id"))
                .noneMatch(s -> s.contains(ADMIN_SET_PASSWORD) || s.contains(verifier));
        assertThat(auditActions()).contains("CUSTOMER_CREATED");
    }

    @Test
    void duplicateEmailsAreRefusedEvenWithDifferentCase() {
        TestHttp admin = admin();
        assertThat(admin.post("/api/admin/customers", newCustomer("dup@opalzora.test")).status()).isEqualTo(201);
        TestHttp.Res dup = admin.post("/api/admin/customers", newCustomer("DUP@opalzora.test"));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.code()).isEqualTo("CONFLICT");
        assertThat(dup.at("error.fieldErrors.email")).isEqualTo("A customer with this email already exists.");
        // an existing admin's email cannot be reused either
        assertThat(admin.post("/api/admin/customers", newCustomer("admin@opalzora.test")).status()).isEqualTo(409);
    }

    @Test
    void invalidInputIsRejectedWithFieldErrors() {
        TestHttp.Res r = admin().post("/api/admin/customers", Map.of("fullName", " ", "email", "not-an-email", "phone", "abc"));
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.at("error.fieldErrors.fullName")).isEqualTo("Enter the customer's name.");
        assertThat(r.at("error.fieldErrors.email")).isEqualTo("Enter a valid email address.");
        assertThat(r.at("error.fieldErrors.phone")).isEqualTo("Use 6 to 20 digits, spaces or +.");
    }

    @Test
    void aFailedProfileInsertLeavesNoOrphanSignInAccount() {
        // a name longer than the column allows passes request validation limits only if the DB rejects it:
        // simulate by pre-inserting a profile with the same email in a different case-insensitive form is already
        // covered; here break the insert by removing the auth.users row the profile references (listener off).
        AUTH.onUserCreated(null);
        try {
            TestHttp.Res r = admin().post("/api/admin/customers", newCustomer("orphan@opalzora.test"));
            assertThat(r.status()).isEqualTo(500);
            assertThat(AUTH.userExists("orphan@opalzora.test")).as("identity user removed again").isFalse();
            assertThat(AUTH.calls()).anyMatch(c -> c.startsWith("admin:delete_user:"));
        } finally {
            AUTH.onUserCreated((id, email) -> DB.exec("insert into auth.users (id, email) values ('" + id + "', '" + email + "')"));
        }
    }

    @Test
    void identityProviderOutageGives503AndCreatesNothing() {
        TestHttp admin = admin();
        AUTH.setUnavailable(true);
        TestHttp.Res r = admin.post("/api/admin/customers", newCustomer("outage@opalzora.test"));
        AUTH.setUnavailable(false);
        assertThat(r.status()).isEqualTo(503);
        assertThat(jdbc.sql("select count(*) from liveview.profiles where email = 'outage@opalzora.test'").query(Long.class).single()).isZero();
    }

    // ------------------------------------------------------------------ read / update

    @Test
    @SuppressWarnings("unchecked")
    void listsAndSearchesCustomersOnly() {
        TestHttp admin = admin();
        TestHttp.Res all = admin.get("/api/admin/customers?size=50");
        assertThat(all.status()).isEqualTo(200);
        List<Map<String, Object>> items = (List<Map<String, Object>>) all.at("data.items");
        assertThat(items).extracting(m -> m.get("email")).contains("customer.a@opalzora.test", "customer.b@opalzora.test")
                .doesNotContain("admin@opalzora.test"); // admins are not customers
        assertThat(items).filteredOn(m -> "customer.a@opalzora.test".equals(m.get("email"))).first()
                .satisfies(m -> assertThat(m.get("projectCount")).isEqualTo(2));

        TestHttp.Res found = admin.get("/api/admin/customers?q=customer%20b");
        assertThat((List<?>) found.at("data.items")).hasSize(1);
        assertThat(admin.get("/api/admin/customers?q=%25").at("data.total")).isEqualTo(0); // % is a literal, not a wildcard
        assertThat(admin.get("/api/admin/customers?size=500").status()).isEqualTo(400);
    }

    @Test
    void getAndUpdateOnlyReachCustomerAccounts() {
        TestHttp admin = admin();
        assertThat(admin.get("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B).at("data.fullName")).isEqualTo("Customer B (test)");
        assertThat(admin.get("/api/admin/customers/" + FakeSupabaseAuth.ADMIN).status()).isEqualTo(404);
        assertThat(admin.get("/api/admin/customers/" + UUID.randomUUID()).status()).isEqualTo(404);
        assertThat(admin.get("/api/admin/customers/not-a-uuid").status()).isEqualTo(404);

        TestHttp.Res upd = admin.put("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B, Map.of("fullName", "Customer B Renamed (test)", "phone", "99999 88888"));
        assertThat(upd.status()).isEqualTo(200);
        assertThat(upd.at("data.fullName")).isEqualTo("Customer B Renamed (test)");
        assertThat(upd.at("data.email")).isEqualTo("customer.b@opalzora.test"); // the sign-in email cannot be changed here
        assertThat(admin.put("/api/admin/customers/" + FakeSupabaseAuth.ADMIN, Map.of("fullName", "Hacked")).status()).isEqualTo(404);
        assertThat(jdbc.sql("select full_name from liveview.profiles where id = :id").param("id", FakeSupabaseAuth.ADMIN).query(String.class).single())
                .isEqualTo("Opalzora Admin (test)");
    }

    // ------------------------------------------------------------------ deactivate / reactivate

    @Test
    void deactivatingACustomerEndsEverySessionAndBlocksNewOnes() {
        TestHttp customer = signedIn("customer.b@opalzora.test");
        TestHttp otherDevice = signedIn("customer.b@opalzora.test");
        String capturedRefresh = customer.cookie("lv_rt");
        assertThat(customer.get("/api/projects").status()).isEqualTo(200);

        TestHttp.Res r = admin().send("PATCH", "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/status", Map.of("active", false), Map.of());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.customer.active")).isEqualTo(false);
        assertThat(r.at("data.providerSynced")).isEqualTo(true);

        assertThat(customer.get("/api/projects").status()).isEqualTo(401);
        assertThat(otherDevice.get("/api/projects").status()).isEqualTo(401);
        assertThat(customer.post("/api/auth/refresh", null).status()).isEqualTo(401);
        TestHttp replay = http();
        replay.setCookie("lv_rt", capturedRefresh, "/api/auth");
        assertThat(replay.post("/api/auth/refresh", null).status()).isEqualTo(401);
        assertThat(http().login("customer.b@opalzora.test", PASSWORD).status()).isEqualTo(401);
        assertThat(AUTH.isBanned(FakeSupabaseAuth.CUSTOMER_B)).isTrue();
        assertThat(auditActions()).contains("CUSTOMER_DEACTIVATED");
    }

    @Test
    void reactivationRestoresSignInButNeverBringsOldSessionsBack() {
        TestHttp oldSession = signedIn("customer.b@opalzora.test");
        TestHttp admin = admin();
        String path = "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/status";
        admin.send("PATCH", path, Map.of("active", false), Map.of());
        TestHttp.Res back = admin.send("PATCH", path, Map.of("active", true), Map.of());
        assertThat(back.status()).isEqualTo(200);
        assertThat(back.at("data.customer.active")).isEqualTo(true);
        assertThat(AUTH.isBanned(FakeSupabaseAuth.CUSTOMER_B)).isFalse();

        assertThat(oldSession.get("/api/projects").status()).isEqualTo(401); // the session from before stays dead
        pauseOneSecond();
        TestHttp fresh = http();
        assertThat(fresh.login("customer.b@opalzora.test", PASSWORD).status()).isEqualTo(200);
        assertThat(fresh.get("/api/projects").status()).isEqualTo(200);      // a new session works
        assertThat(auditActions()).contains("CUSTOMER_REACTIVATED");
    }

    @Test
    void deactivationStillWorksHereWhenTheIdentityProviderIsDown() {
        TestHttp customer = signedIn("customer.b@opalzora.test");
        TestHttp admin = admin();
        AUTH.setUnavailable(true);
        TestHttp.Res r = admin.send("PATCH", "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/status", Map.of("active", false), Map.of());
        AUTH.setUnavailable(false);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.providerSynced")).isEqualTo(false); // the admin is told
        assertThat(customer.get("/api/projects").status()).isEqualTo(401);
        assertThat(AUTH.isBanned(FakeSupabaseAuth.CUSTOMER_B)).isFalse();
    }

    @Test
    void reactivationChangesNothingWhenTheIdentityProviderCannotBeReached() {
        TestHttp admin = admin();
        String path = "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/status";
        admin.send("PATCH", path, Map.of("active", false), Map.of());
        AUTH.setUnavailable(true);
        TestHttp.Res r = admin.send("PATCH", path, Map.of("active", true), Map.of());
        AUTH.setUnavailable(false);
        assertThat(r.status()).isEqualTo(503);
        assertThat(jdbc.sql("select is_active from liveview.profiles where id = :id").param("id", FakeSupabaseAuth.CUSTOMER_B).query(Boolean.class).single()).isFalse();
    }

    @Test
    void invalidStatusBodyIsRejected() {
        TestHttp.Res r = admin().send("PATCH", "/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/status", Map.of(), Map.of());
        assertThat(r.status()).isEqualTo(400);
    }

    // ------------------------------------------------------------------ reset password

    @Test
    void resetPasswordIssuesANewTemporaryPasswordEndsSessionsAndForcesAChange() {
        TestHttp session = signedIn("customer.b@opalzora.test");
        TestHttp.Res r = admin().post("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B + "/reset-password", null);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.headers().firstValue("Cache-Control")).hasValue("no-store");
        String temporary = (String) r.at("data.temporaryPassword");
        assertThat(temporary).hasSize(16);
        assertThat(r.at("data.customer.mustChangePassword")).isEqualTo(true);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.CUSTOMER_B)).isEqualTo(temporary);

        assertThat(session.get("/api/projects").status()).isEqualTo(401);       // the old session ended
        assertThat(http().login("customer.b@opalzora.test", PASSWORD).status()).isEqualTo(401); // the old password no longer works
        pauseOneSecond(); // token times have 1 s precision; a session from the same second as the cut-off is refused
        TestHttp fresh = http();
        assertThat(fresh.login("customer.b@opalzora.test", temporary).at("data.mustChangePassword")).isEqualTo(true);
        assertThat(fresh.get("/api/projects").code()).isEqualTo("PASSWORD_CHANGE_REQUIRED");
        assertThat(auditActions()).contains("CUSTOMER_PASSWORD_RESET");
        assertThat(auditRows()).extracting(row -> String.valueOf(row.get("details"))).noneMatch(s -> s.contains(temporary));
    }

    @Test
    void adminCanResetBeforeSetupBeginsAndTheCustomerStillMustChooseAUsername() {
        TestHttp admin = admin();
        String email = "reset-before-setup@opalzora.test";
        TestHttp.Res created = admin.post("/api/admin/customers", Map.of("fullName", "Customer Without Phone",
                "email", email, "temporaryPassword", ADMIN_SET_PASSWORD));
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.at("data.phone")).isNull();

        TestHttp oldSession = http();
        assertThat(oldSession.login(email, ADMIN_SET_PASSWORD).status()).isEqualTo(200);
        TestHttp.Res reset = admin.post("/api/admin/customers/" + created.at("data.id") + "/reset-password", null);
        assertThat(reset.status()).isEqualTo(200);
        assertThat(http().login(email, ADMIN_SET_PASSWORD).status()).isEqualTo(401);
        assertThat(oldSession.get("/api/auth/me").status()).isEqualTo(401);
        TestHttp.Res login = http().login(email, (String) reset.at("data.temporaryPassword"));
        assertThat(login.status()).isEqualTo(200);
        assertThat(login.at("data.mustCompleteAccountSetup")).isEqualTo(true);
    }

    @Test
    void resetPasswordCannotTargetAnAdminOrAnUnknownAccount() {
        TestHttp admin = admin();
        assertThat(admin.post("/api/admin/customers/" + FakeSupabaseAuth.ADMIN + "/reset-password", null).status()).isEqualTo(404);
        assertThat(admin.post("/api/admin/customers/" + UUID.randomUUID() + "/reset-password", null).status()).isEqualTo(404);
        assertThat(AUTH.passwordOf(FakeSupabaseAuth.ADMIN)).isEqualTo(PASSWORD);
    }

    @Test
    void deactivatedCustomerCannotBeUsedToReachOthersEither() {
        // a customer keeps no access to another customer's record after any of the above
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/admin/customers/" + FakeSupabaseAuth.CUSTOMER_B).status()).isEqualTo(403);
        assertThat(a.get("/api/projects/" + PROJECT_B1).status()).isEqualTo(404);
    }
}
