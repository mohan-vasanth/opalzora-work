package com.opalzora.liveview.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/** Phase 4D — daily reports. */
class ReportTest extends IntegrationTestBase {

    @MockitoSpyBean
    ReportRepository repository;

    private TestHttp admin() {
        return signedIn("admin@opalzora.test");
    }

    private static Map<String, Object> report(String date, int progress) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("reportDate", date);
        m.put("workCompleted", List.of("PCC 1:4:8 laid in living area", "Earth filling consolidated"));
        m.put("manpower", List.of(Map.of("role", "Masons", "headcount", 3), Map.of("role", "Helpers", "headcount", 6)));
        m.put("materials", List.of(Map.of("material", "UltraTech cement", "quantity", 30, "unit", "bags"),
                Map.of("material", "TMT steel", "quantity", 0.4, "unit", "MT")));
        m.put("siteProgressSummary", "PCC about 60% complete.");
        m.put("progressPercentage", progress);
        m.put("nextDayPlan", List.of("Complete PCC in remaining rooms", "Curing"));
        m.put("remarks", "Weather clear.");
        return m;
    }

    private long reportCount(String projectId) {
        return jdbc.sql("select count(*) from liveview.daily_reports where project_id = cast(:p as uuid)").param("p", projectId).query(Long.class).single();
    }

    private int projectProgress(String projectId) {
        return jdbc.sql("select progress_percentage from liveview.projects where id = cast(:p as uuid)").param("p", projectId).query(Integer.class).single();
    }

    // ------------------------------------------------------------------ create and read

    @Test
    @SuppressWarnings("unchecked")
    void adminCreatesAReportAndTheCustomerReadsItInTheShapeTheFrontendExpects() {
        TestHttp.Res created = admin().post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27));
        assertThat(created.status()).isEqualTo(201);
        assertThat(created.at("data.number")).isEqualTo(3); // third report in project A's timeline

        TestHttp a = signedIn("customer.a@opalzora.test");
        TestHttp.Res list = a.get("/api/projects/" + PROJECT_A1 + "/reports");
        assertThat(list.status()).isEqualTo(200);
        List<Map<String, Object>> items = (List<Map<String, Object>>) list.at("data");
        assertThat(items).extracting(m -> m.get("reportDate")).containsExactly("2026-12-02", "2026-12-01", "2026-11-30");
        assertThat(items).extracting(m -> m.get("number")).containsExactly(3, 2, 1);
        assertThat(items.get(0)).containsOnlyKeys("id", "reportDate", "number");

        TestHttp.Res one = a.get("/api/projects/" + PROJECT_A1 + "/reports/2026-12-02");
        assertThat(one.status()).isEqualTo(200);
        Map<String, Object> data = (Map<String, Object>) one.at("data");
        assertThat(data).containsOnlyKeys("id", "reportDate", "number", "workCompleted", "manpower", "materials", "siteProgressSummary",
                "progressPercentage", "nextDayPlan", "remarks", "attachments"); // exactly the frontend's Report shape
        assertThat(data.get("workCompleted")).isEqualTo(List.of("PCC 1:4:8 laid in living area", "Earth filling consolidated"));
        assertThat(data.get("nextDayPlan")).isEqualTo(List.of("Complete PCC in remaining rooms", "Curing"));
        assertThat((List<Map<String, Object>>) data.get("manpower")).extracting(m -> m.get("role"), m -> m.get("headcount"))
                .containsExactly(org.assertj.core.groups.Tuple.tuple("Masons", 3), org.assertj.core.groups.Tuple.tuple("Helpers", 6));
        List<Map<String, Object>> materials = (List<Map<String, Object>>) data.get("materials");
        assertThat(materials).extracting(m -> m.get("material")).containsExactly("UltraTech cement", "TMT steel");
        assertThat(((Number) materials.get(1).get("quantity")).doubleValue()).isEqualTo(0.4);
        assertThat(data.get("progressPercentage")).isEqualTo(27);
        assertThat(data.get("attachments")).isEqualTo(List.of());
        assertThat(auditActions()).contains("REPORT_CREATED");
    }

    @Test
    void savingTheLatestReportUpdatesTheProjectsOverallProgressButABackdatedOneDoesNot() {
        TestHttp admin = admin();
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(24);
        admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 31));
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(31);                       // latest report drives progress
        admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-11-20", 5));
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(31);                       // an older report does not

        TestHttp.Res summary = signedIn("customer.a@opalzora.test").get("/api/projects/" + PROJECT_A1 + "/summary");
        assertThat(summary.at("data.project.progressPercentage")).isEqualTo(31);
        assertThat(summary.at("data.latestReport.progressPercentage")).isEqualTo(31);
    }

    @Test
    void oneReportPerProjectPerDate() {
        TestHttp admin = admin();
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27)).status()).isEqualTo(201);
        TestHttp.Res dup = admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 28));
        assertThat(dup.status()).isEqualTo(409);
        assertThat(dup.at("error.fieldErrors.reportDate")).isEqualTo("A report for this date already exists. Edit it instead.");
        assertThat(reportCount(PROJECT_A1)).isEqualTo(3L);
        // the same date in another project is fine
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A2 + "/reports", report("2026-12-02", 1)).status()).isEqualTo(201);
    }

    // ------------------------------------------------------------------ update

    @Test
    void adminCanEditAReportButNotItsDate() {
        TestHttp admin = admin();
        String id = (String) admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27)).at("data.id");

        Map<String, Object> edit = report("2026-12-02", 29);
        edit.put("workCompleted", List.of("Edited item"));
        edit.put("manpower", List.of(Map.of("role", "Masons", "headcount", 9)));
        edit.put("materials", List.of());
        edit.put("remarks", " ");
        TestHttp.Res r = admin.put("/api/admin/reports/" + id, edit);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.workCompleted")).isEqualTo(List.of("Edited item"));
        assertThat(r.at("data.materials")).isEqualTo(List.of());
        assertThat(r.at("data.remarks")).isNull();
        assertThat(r.at("data.progressPercentage")).isEqualTo(29);
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(29);
        assertThat(jdbc.sql("select count(*) from liveview.daily_report_manpower where report_id = cast(:i as uuid)").param("i", id).query(Long.class).single()).isEqualTo(1L);

        Map<String, Object> moved = report("2026-12-05", 29);
        TestHttp.Res changeDate = admin.put("/api/admin/reports/" + id, moved);
        assertThat(changeDate.status()).isEqualTo(400);
        assertThat(changeDate.at("error.fieldErrors.reportDate")).isEqualTo("The report date cannot be changed.");
        assertThat(admin.put("/api/admin/reports/" + UUID.randomUUID(), edit).status()).isEqualTo(404);
        assertThat(auditActions()).contains("REPORT_UPDATED");
    }

    @Test
    void editingAnOlderReportDoesNotMoveTheProjectsProgress() {
        TestHttp admin = admin();
        String oldId = jdbc.sql("select id::text from liveview.daily_reports where project_id = cast(:p as uuid) and report_date = '2026-11-30'").param("p", PROJECT_A1).query(String.class).single();
        Map<String, Object> edit = report("2026-11-30", 3);
        assertThat(admin.put("/api/admin/reports/" + oldId, edit).status()).isEqualTo(200);
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(24);
    }

    // ------------------------------------------------------------------ validation

    @Test
    void invalidReportsAreRejectedWithFieldErrors() {
        TestHttp admin = admin();
        Map<String, Object> bad = report("2026-12-02", 101);
        bad.put("workCompleted", List.of());
        bad.put("manpower", List.of(Map.of("role", "Masons", "headcount", -1)));
        bad.put("materials", List.of(Map.of("material", "Cement", "quantity", -5, "unit", "bags")));
        TestHttp.Res r = admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", bad);
        assertThat(r.status()).isEqualTo(400);
        assertThat(r.code()).isEqualTo("VALIDATION_FAILED");
        assertThat(r.at("error.fieldErrors.workCompleted")).isEqualTo("Add at least one item of work completed.");
        assertThat(r.at("error.fieldErrors.progressPercentage")).isEqualTo("Use 0 to 100.");
        assertThat(r.raw()).contains("headcount").contains("quantity");
        assertThat(reportCount(PROJECT_A1)).isEqualTo(2L);

        Map<String, Object> dupRoles = report("2026-12-02", 10);
        dupRoles.put("manpower", List.of(Map.of("role", "Masons", "headcount", 1), Map.of("role", "masons", "headcount", 2)));
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", dupRoles).at("error.fieldErrors.manpower")).isEqualTo("Each role can appear only once.");

        Map<String, Object> noDate = report("2026-12-02", 10);
        noDate.remove("reportDate");
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", noDate).at("error.fieldErrors.reportDate")).isEqualTo("Choose a valid report date.");

        Map<String, Object> blankItem = report("2026-12-02", 10);
        blankItem.put("workCompleted", List.of("ok", " "));
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", blankItem).status()).isEqualTo(400);

        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 31; i++) tooMany.add("item " + i);
        Map<String, Object> many = report("2026-12-02", 10);
        many.put("workCompleted", tooMany);
        assertThat(admin.post("/api/admin/projects/" + PROJECT_A1 + "/reports", many).status()).isEqualTo(400);
        assertThat(reportCount(PROJECT_A1)).isEqualTo(2L);
    }

    @Test
    void textIsCleanedAndOrderIsPreserved() {
        Map<String, Object> m = report("2026-12-02", 10);
        m.put("workCompleted", List.of("  third\u0007 item ", "first", "second"));
        m.put("remarks", "Line one\nLine two\u0000");
        TestHttp.Res r = admin().post("/api/admin/projects/" + PROJECT_A1 + "/reports", m);
        assertThat(r.at("data.workCompleted")).isEqualTo(List.of("third item", "first", "second"));
        assertThat(r.at("data.remarks")).isEqualTo("Line one\nLine two");
    }

    @Test
    void aFailureWhileSavingTheDetailsLeavesNoPartialReport() {
        doThrow(new DataAccessResourceFailureException("simulated failure (test)")).when(repository).replaceChildren(any(), any(), any());
        TestHttp.Res r = admin().post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27));
        assertThat(r.status()).isEqualTo(500);
        assertThat(r.raw()).doesNotContain("simulated failure");
        assertThat(reportCount(PROJECT_A1)).isEqualTo(2L);
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(24);
    }

    // ------------------------------------------------------------------ authorization

    @Test
    void onlyAdminsMayWriteReports() {
        String reportId = jdbc.sql("select id::text from liveview.daily_reports limit 1").query(String.class).single();
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27)).status()).isEqualTo(403);
        assertThat(a.put("/api/admin/reports/" + reportId, report("2026-12-01", 27)).status()).isEqualTo(403);
        assertThat(http().post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27)).status()).isEqualTo(401);
        assertThat(admin().withoutAutoCsrf().post("/api/admin/projects/" + PROJECT_A1 + "/reports", report("2026-12-02", 27)).code()).isEqualTo("CSRF_INVALID");
        assertThat(reportCount(PROJECT_A1)).isEqualTo(2L);
        assertThat(projectProgress(PROJECT_A1)).isEqualTo(24);
    }

    @Test
    void aCustomerCanNeverReadAnotherCustomersReports() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        for (String path : List.of("/reports", "/reports/2026-12-01")) {
            TestHttp.Res r = a.get("/api/projects/" + PROJECT_B1 + path);
            assertThat(r.status()).as(path).isEqualTo(404);
            assertThat(r.raw()).doesNotContain("Ground floor walls");
        }
        assertThat(http().get("/api/projects/" + PROJECT_A1 + "/reports").status()).isEqualTo(401);
        // B's own data is reachable by B
        TestHttp b = signedIn("customer.b@opalzora.test");
        assertThat(b.get("/api/projects/" + PROJECT_B1 + "/reports/2026-12-01").at("data.workCompleted")).isEqualTo(List.of("Ground floor walls"));
    }

    @Test
    void missingOrMalformedDatesAreNotFound() {
        TestHttp a = signedIn("customer.a@opalzora.test");
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/reports/2026-01-01").status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + PROJECT_A1 + "/reports/not-a-date").status()).isEqualTo(404);
        assertThat(a.get("/api/projects/" + PROJECT_A2 + "/reports").at("data")).isEqualTo(List.of()); // an empty project is an empty list, not an error
    }

    @Test
    void anAdminCanReadAnyProjectsReports() {
        assertThat(admin().get("/api/projects/" + PROJECT_B1 + "/reports/2026-12-01").status()).isEqualTo(200);
    }
}
