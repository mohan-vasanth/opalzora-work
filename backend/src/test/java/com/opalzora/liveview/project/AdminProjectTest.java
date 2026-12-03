package com.opalzora.liveview.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.opalzora.liveview.support.FakeSupabaseAuth;
import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Phase 4B — admin project management. */
class AdminProjectTest extends IntegrationTestBase {

    private static final String CUSTOMER_B = FakeSupabaseAuth.CUSTOMER_B.toString();

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private static Map<String, Object> project(String customerId, String name) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("customerId", customerId);
        m.put("projectName", name);
        m.put("projectLocation", "Tiruchirappalli (test)");
        m.put("projectType", "Residential · G+1");
        m.put("builtUpAreaSqft", 1850);
        m.put("startDate", "2026-12-01");
        m.put("expectedCompletionDate", "2027-09-30");
        return m;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> list(TestHttp.Res r, String path) {
        return (List<Map<String, Object>>) r.at(path);
    }

    // ------------------------------------------------------------------ who may call

    @Test
    void onlyAdminsMayManageProjects() {
        assertThat(http().get("/api/admin/projects").status()).isEqualTo(401);
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/admin/projects").status()).isEqualTo(403);
        assertThat(a.post("/api/admin/projects", project(FakeSupabaseAuth.CUSTOMER_A.toString(), "Mine")).status()).isEqualTo(403);
        assertThat(a.put("/api/admin/projects/" + PROJECT_B1, project(FakeSupabaseAuth.CUSTOMER_A.toString(), "Stolen")).status()).isEqualTo(403);
        assertThat(a.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/status", Map.of("status", "COMPLETED"), Map.of()).status()).isEqualTo(403);
        assertThat(jdbc.sql("select count(*) from liveview.projects").query(Long.class).single()).isEqualTo(3L);
    }

    @Test
    void writesNeedCsrf() {
        TestHttp.Res r = admin().withoutAutoCsrf().post("/api/admin/projects", project(CUSTOMER_B, "No CSRF"));
        assertThat(r.status()).isEqualTo(403);
        assertThat(r.code()).isEqualTo("CSRF_INVALID");
    }

    // ------------------------------------------------------------------ create

    @Test
    void creatingAProjectAlsoCreatesTheFiveDefaultStagesAndSixInspections() {
        TestHttp admin = admin();
        TestHttp.Res r = admin.post("/api/admin/projects", project(CUSTOMER_B, "New House (test)"));
        assertThat(r.status()).isEqualTo(201);
        assertThat(r.at("data.projectName")).isEqualTo("New House (test)");
        assertThat(r.at("data.customerId")).isEqualTo(CUSTOMER_B);
        assertThat(r.at("data.customerName")).isEqualTo("Customer B (test)");
        assertThat(r.at("data.status")).isEqualTo("ACTIVE");
        assertThat(r.at("data.progressPercentage")).isEqualTo(0);
        assertThat(r.at("data.viewingHours.start")).isEqualTo("09:00");
        assertThat(r.at("data.viewingHours.end")).isEqualTo("17:00");
        assertThat(r.at("data.viewingHours.timezone")).isEqualTo("Asia/Kolkata");
        String id = (String) r.at("data.id");

        List<Map<String, Object>> stages = list(admin.get("/api/admin/projects/" + id + "/stages"), "data");
        assertThat(stages).extracting(m -> m.get("name"))
                .containsExactly("Foundation", "Plinth & floor base", "Super structure", "RCC frame", "Plastering");
        assertThat(stages).extracting(m -> m.get("position")).containsExactly(1, 2, 3, 4, 5);
        assertThat(stages).extracting(m -> m.get("status")).containsOnly("UPCOMING");

        List<Map<String, Object>> inspections = jdbc.sql("select stage::text as stage, status::text as status from liveview.inspections where project_id = cast(:p as uuid) order by stage")
                .param("p", id).query().listOfRows();
        assertThat(inspections).hasSize(6);
        assertThat(inspections).extracting(m -> m.get("stage")).containsExactlyInAnyOrder(
                "FOUNDATION", "REINFORCEMENT", "CONCRETE_WORK", "MASONRY", "PLUMBING", "ELECTRICAL");
        assertThat(inspections).extracting(m -> m.get("status")).containsOnly("UPCOMING");
        assertThat(auditActions()).contains("PROJECT_CREATED");
    }

    @Test
    void theCustomerSeesTheNewProjectImmediatelyAndOnlyTheirOwn() {
        String id = (String) admin().post("/api/admin/projects", project(CUSTOMER_B, "B's second house (test)")).at("data.id");
        TestHttp b = signedIn("customer.b@opalzora.test");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> bProjects = (List<Map<String, Object>>) b.get("/api/projects").at("data");
        assertThat(bProjects).extracting(m -> m.get("id")).contains(id, PROJECT_B1);
        assertThat(b.get("/api/projects/" + id + "/summary").status()).isEqualTo(200);

        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/projects/" + id).status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + id + "/stages").status()).isEqualTo(404);
    }

    @Test
    void invalidProjectInputIsRejected() {
        TestHttp admin = admin();
        Map<String, Object> bad = project(CUSTOMER_B, " ");
        bad.put("builtUpAreaSqft", -5);
        bad.put("progressPercentage", 150);
        bad.put("status", "DELETED");
        bad.put("viewingStart", "9am");
        TestHttp.Res r = admin.post("/api/admin/projects", bad);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.at("error.fieldErrors.projectName")).isEqualTo("Enter the project name.");
        assertThat(r.at("error.fieldErrors.builtUpAreaSqft")).isEqualTo("Enter a positive area.");
        assertThat(r.at("error.fieldErrors.progressPercentage")).isEqualTo("Use 0 to 100.");
        assertThat(r.at("error.fieldErrors.status")).isEqualTo("Choose PLANNED, ACTIVE, ON_HOLD or COMPLETED.");
        assertThat(r.at("error.fieldErrors.viewingStart")).isEqualTo("Use HH:mm, for example 09:00.");

        Map<String, Object> dates = project(CUSTOMER_B, "Dates");
        dates.put("expectedCompletionDate", "2026-01-01");
        dates.put("viewingStart", "17:00");
        dates.put("viewingEnd", "09:00");
        dates.put("timezone", "Mars/Olympus");
        TestHttp.Res r2 = admin.post("/api/admin/projects", dates);
        assertThat(r2.status()).isEqualTo(400);
        assertThat(r2.at("error.fieldErrors.expectedCompletionDate")).isEqualTo("The expected completion cannot be before the start date.");
        assertThat(r2.at("error.fieldErrors.viewingEnd")).isEqualTo("The viewing end must be after the start.");
        assertThat(r2.at("error.fieldErrors.timezone")).isEqualTo("Use a time zone such as Asia/Kolkata.");
        assertThat(jdbc.sql("select count(*) from liveview.projects").query(Long.class).single()).isEqualTo(3L);
    }

    @Test
    void aProjectCanOnlyBeAssignedToAnActiveCustomer() {
        TestHttp admin = admin();
        for (String bad : List.of(FakeSupabaseAuth.INACTIVE.toString(), FakeSupabaseAuth.ADMIN.toString(), UUID.randomUUID().toString())) {
            TestHttp.Res r = admin.post("/api/admin/projects", project(bad, "Wrong owner"));
            assertThat(r.status()).as(bad).isEqualTo(400);
            assertThat(r.at("error.fieldErrors.customerId")).isEqualTo("Choose an active customer.");
        }
        assertThat(jdbc.sql("select count(*) from liveview.projects").query(Long.class).single()).isEqualTo(3L);
    }

    @MockitoSpyBean
    AdminProjectRepository repository;

    @Test
    void aFailureWhileCreatingLeavesNoPartialProject() {
        long projectsBefore = jdbc.sql("select count(*) from liveview.projects").query(Long.class).single();
        long stagesBefore = jdbc.sql("select count(*) from liveview.project_stages").query(Long.class).single();
        long inspectionsBefore = jdbc.sql("select count(*) from liveview.inspections").query(Long.class).single();
        // the project and its 5 stages are inserted first; make the last step (the 6 inspections) fail
        doThrow(new DataAccessResourceFailureException("simulated failure (test)")).when(repository).insertDefaultInspections(any(), any());

        TestHttp.Res r = admin().post("/api/admin/projects", project(CUSTOMER_B, "Half-made (test)"));

        assertThat(r.status()).isEqualTo(500);
        assertThat(r.raw()).doesNotContain("simulated failure");
        assertThat(jdbc.sql("select count(*) from liveview.projects").query(Long.class).single()).isEqualTo(projectsBefore);
        assertThat(jdbc.sql("select count(*) from liveview.project_stages").query(Long.class).single()).isEqualTo(stagesBefore);
        assertThat(jdbc.sql("select count(*) from liveview.inspections").query(Long.class).single()).isEqualTo(inspectionsBefore);
    }

    // ------------------------------------------------------------------ read / update / assign / status

    @Test
    void adminListsFiltersAndReadsProjects() {
        TestHttp admin = admin();
        TestHttp.Res all = admin.get("/api/admin/projects");
        assertThat(all.at("data.total")).isEqualTo(3);
        assertThat(list(all, "data.items")).extracting(m -> m.get("customerName")).contains("Customer A (test)", "Customer B (test)");

        assertThat(list(admin.get("/api/admin/projects?customerId=" + CUSTOMER_B), "data.items")).hasSize(1);
        assertThat(list(admin.get("/api/admin/projects?status=PLANNED"), "data.items")).extracting(m -> m.get("projectName")).containsExactly("A Villa (test)");
        assertThat(list(admin.get("/api/admin/projects?q=residence"), "data.items")).hasSize(1);
        assertThat(admin.get("/api/admin/projects?status=BOGUS").status()).isEqualTo(400);
        assertThat(admin.get("/api/admin/projects/" + PROJECT_A1).at("data.projectName")).isEqualTo("A Residence (test)");
        assertThat(admin.get("/api/admin/projects/" + UUID.randomUUID()).status()).isEqualTo(404);
    }

    @Test
    void updatingAProjectChangesItAndTheCustomerSeesIt() {
        TestHttp admin = admin();
        Map<String, Object> body = project(FakeSupabaseAuth.CUSTOMER_A.toString(), "A Residence Renamed (test)");
        body.put("progressPercentage", 31);
        body.put("viewingStart", "08:30");
        body.put("viewingEnd", "18:00");
        TestHttp.Res r = admin.put("/api/admin/projects/" + PROJECT_A1, body);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.projectName")).isEqualTo("A Residence Renamed (test)");
        assertThat(r.at("data.progressPercentage")).isEqualTo(31);

        TestHttp.Res summary = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(summary.at("data.project.projectName")).isEqualTo("A Residence Renamed (test)");
        assertThat(summary.at("data.project.progressPercentage")).isEqualTo(31);
        assertThat(summary.at("data.project.viewingHours.start")).isEqualTo("08:30");
        assertThat(summary.at("data.stages")).isNotNull(); // existing stages untouched by an update
        assertThat(list(summary, "data.stages")).hasSize(5);
        assertThat(auditActions()).contains("PROJECT_UPDATED");
    }

    @Test
    void reassigningAProjectMovesAccessAtOnceAndNeedsAnActiveNewOwner() {
        TestHttp admin = admin();
        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp b = signedIn("customer.b@opalzora.test");
        assertThat(a.get("/api/projects/" + PROJECT_A1).status()).isEqualTo(200);

        assertThat(admin.put("/api/admin/projects/" + PROJECT_A1, project(FakeSupabaseAuth.INACTIVE.toString(), "X")).status()).isEqualTo(400);
        TestHttp.Res moved = admin.put("/api/admin/projects/" + PROJECT_A1, project(CUSTOMER_B, "A Residence (test)"));
        assertThat(moved.status()).isEqualTo(200);
        assertThat(moved.at("data.customerId")).isEqualTo(CUSTOMER_B);

        assertThat(a.get("/api/projects/" + PROJECT_A1).status()).isEqualTo(404);
        assertThat(b.get("/api/projects/" + PROJECT_A1).status()).isEqualTo(200);
        assertThat(auditRows()).extracting(row -> String.valueOf(row.get("details"))).anyMatch(d -> d.contains("reassignedTo"));
    }

    @Test
    void statusChangesAreValidatedAndAudited() {
        TestHttp admin = admin();
        TestHttp.Res r = admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/status", Map.of("status", "ON_HOLD"), Map.of());
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.status")).isEqualTo("ON_HOLD");
        assertThat(signedIn("customer.a@opalzora.test").get("/api/projects").status()).isEqualTo(200);
        assertThat(admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/status", Map.of("status", "DELETED"), Map.of()).status()).isEqualTo(400);
        assertThat(admin.send("PATCH", "/api/admin/projects/" + UUID.randomUUID() + "/status", Map.of("status", "ACTIVE"), Map.of()).status()).isEqualTo(404);
        assertThat(auditActions()).contains("PROJECT_STATUS_CHANGED");
    }

    // ------------------------------------------------------------------ stages

    @Test
    @SuppressWarnings("unchecked")
    void stagesMoveForwardWithOneInProgressAtATime() {
        TestHttp admin = admin();
        List<Map<String, Object>> stages = list(admin.get("/api/admin/projects/" + PROJECT_A1 + "/stages"), "data");
        String foundation = (String) stages.get(0).get("id");
        String plinth = (String) stages.get(1).get("id");
        String superStructure = (String) stages.get(2).get("id");
        assertThat(stages.get(1).get("status")).isEqualTo("IN_PROGRESS");

        TestHttp.Res conflict = admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/stages/" + superStructure, Map.of("status", "IN_PROGRESS"), Map.of());
        assertThat(conflict.status()).isEqualTo(409);

        assertThat(admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/stages/" + plinth, Map.of("status", "COMPLETED"), Map.of()).status()).isEqualTo(200);
        TestHttp.Res ok = admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/stages/" + superStructure, Map.of("status", "IN_PROGRESS"), Map.of());
        assertThat(ok.status()).isEqualTo(200);
        List<Map<String, Object>> after = (List<Map<String, Object>>) ok.at("data");
        assertThat(after.get(1).get("status")).isEqualTo("COMPLETED");
        assertThat(after.get(1).get("completedOn")).isNotNull();
        assertThat(after.get(2).get("status")).isEqualTo("IN_PROGRESS");
        assertThat(after.get(2).get("startedOn")).isNotNull();
        assertThat(foundation).isNotBlank();

        // the customer's Home tracker reflects it
        List<Map<String, Object>> custStages = (List<Map<String, Object>>) signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/stages").at("data");
        assertThat(custStages.get(2).get("status")).isEqualTo("IN_PROGRESS");
        assertThat(auditActions()).contains("STAGE_UPDATED");
    }

    @Test
    void aStageOfAnotherProjectCannotBeChangedThroughThisProjectsUrl() {
        TestHttp admin = admin();
        String bStage = jdbc.sql("select id::text from liveview.project_stages where project_id = cast(:p as uuid) and position = 3")
                .param("p", PROJECT_B1).query(String.class).single();
        TestHttp.Res r = admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/stages/" + bStage, Map.of("name", "Hijacked"), Map.of());
        assertThat(r.status()).isEqualTo(404);
        assertThat(jdbc.sql("select name from liveview.project_stages where id = cast(:s as uuid)").param("s", bStage).query(String.class).single())
                .isEqualTo("Super structure");
        assertThat(admin.send("PATCH", "/api/admin/projects/" + PROJECT_A1 + "/stages/" + bStage, Map.of(), Map.of()).status()).isEqualTo(400);
    }
}
