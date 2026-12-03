package com.opalzora.liveview.dashboard;

import static org.assertj.core.api.Assertions.assertThat;

import com.opalzora.liveview.support.IntegrationTestBase;
import com.opalzora.liveview.support.TestHttp;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Dashboard totals: admin-only, read-only, and equal to what is actually in the tables. */
class DashboardSummaryTest extends IntegrationTestBase {

    private static final String URL = "/api/admin/dashboard/summary";
    private static final String ALL_ROWS = """
            select (select count(*) from liveview.project_photos) + (select count(*) from liveview.daily_reports)
                   + (select count(*) from liveview.inspections)
            """;

    private long count(String sql) {
        return jdbc.sql(sql).query(Long.class).single();
    }

    // ------------------------------------------------------------------ who may call

    @Test
    void onlyAnAdminMayReadTheSummary() {
        assertThat(http().get(URL).status()).isEqualTo(401);
        for (String customer : List.of("customer.a@opalzora.test", "customer.b@opalzora.test")) {
            TestHttp.Res r = signedIn(customer).get(URL);
            assertThat(r.status()).as(customer).isEqualTo(403);
            assertThat(r.raw()).as("a refused call must not carry any number").doesNotContain("totalPhotos", "totalReports");
        }
        assertThat(signedIn("admin@opalzora.test").get(URL).status()).isEqualTo(200);
    }

    @Test
    void aDeactivatedAccountCannotReadIt() {
        assertThat(http().login("inactive@opalzora.test", PASSWORD).status()).isEqualTo(401);
        assertThat(http().get(URL).status()).isEqualTo(401);
    }

    // ------------------------------------------------------------------ contract

    @Test
    void returnsTheSeededTotalsInTheStandardEnvelope() {
        TestHttp.Res r = signedIn("admin@opalzora.test").get(URL);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("success")).isEqualTo(true);
        assertThat(r.at("error")).isNull();
        assertThat(r.at("timestamp")).isNotNull();
        assertThat(r.headers().firstValue("Cache-Control")).contains("no-store");

        // seed-test.sql: 2 gallery photos, 3 daily reports, 2 inspections (1 completed, 1 upcoming)
        assertThat(r.at("data.totalPhotos")).isEqualTo(2);
        assertThat(r.at("data.totalReports")).isEqualTo(3);
        assertThat(r.at("data.pendingInspections")).isEqualTo(1);
        assertThat(r.at("data.completedInspections")).isEqualTo(1);
    }

    @Test
    void exposesCountsOnlyAndNothingAboutCustomersOrProjects() {
        @SuppressWarnings("unchecked")
        Map<String, Object> data = (Map<String, Object>) signedIn("admin@opalzora.test").get(URL).at("data");
        assertThat(data.keySet()).containsExactlyInAnyOrder("totalPhotos", "totalReports", "pendingInspections", "completedInspections");
        assertThat(data.values()).allMatch(v -> v instanceof Number);
    }

    // ------------------------------------------------------------------ accuracy

    @Test
    void theNumbersEqualADirectCountOfTheTables() {
        TestHttp.Res r = signedIn("admin@opalzora.test").get(URL);
        assertThat(((Number) r.at("data.totalPhotos")).longValue()).isEqualTo(count("select count(*) from liveview.project_photos"));
        assertThat(((Number) r.at("data.totalReports")).longValue()).isEqualTo(count("select count(*) from liveview.daily_reports"));
        assertThat(((Number) r.at("data.pendingInspections")).longValue())
                .isEqualTo(count("select count(*) from liveview.inspections where status in ('UPCOMING','IN_PROGRESS')"));
        assertThat(((Number) r.at("data.completedInspections")).longValue())
                .isEqualTo(count("select count(*) from liveview.inspections where status = 'COMPLETED'"));
    }

    @Test
    void pendingMeansUpcomingPlusInProgressAndEveryCustomersProjectsAreCounted() {
        // Project B1 (another customer) gets one in-progress and two completed inspections plus a photo; the totals must include them.
        jdbc.sql("""
                insert into liveview.inspections (project_id, stage, status, inspection_date) values
                  (cast(:p as uuid), 'FOUNDATION',    'IN_PROGRESS', null),
                  (cast(:p as uuid), 'REINFORCEMENT', 'COMPLETED',   date '2026-12-02'),
                  (cast(:p as uuid), 'MASONRY',       'COMPLETED',   date '2026-12-03')
                """).param("p", PROJECT_B1).update();
        jdbc.sql("""
                insert into liveview.project_photos (project_id, storage_path, caption, photo_date, content_type, size_bytes)
                values (cast(:p as uuid), 'projects/b/photos/2026-12-02/1.jpg', 'B photo (test)', date '2026-12-02', 'image/jpeg', 1000)
                """).param("p", PROJECT_B1).update();

        TestHttp.Res r = signedIn("admin@opalzora.test").get(URL);
        assertThat(r.at("data.pendingInspections")).isEqualTo(2);    // A plumbing (upcoming) + B foundation (in progress)
        assertThat(r.at("data.completedInspections")).isEqualTo(3);  // A foundation + B reinforcement + B masonry
        assertThat(r.at("data.totalPhotos")).isEqualTo(3);
    }

    @Test
    void deletingRowsLowersTheTotalsBecauseNothingIsSoftDeleted() {
        jdbc.sql("delete from liveview.project_photos where caption like 'Bricks%'").update();
        jdbc.sql("delete from liveview.daily_reports where report_date = date '2026-11-30'").update();
        TestHttp.Res r = signedIn("admin@opalzora.test").get(URL);
        assertThat(r.at("data.totalPhotos")).isEqualTo(1);
        assertThat(r.at("data.totalReports")).isEqualTo(2);
    }

    @Test
    void anEmptySystemReturnsZerosNotNulls() {
        jdbc.sql("delete from liveview.project_photos").update();
        jdbc.sql("delete from liveview.daily_reports").update();
        jdbc.sql("delete from liveview.inspections").update();
        TestHttp.Res r = signedIn("admin@opalzora.test").get(URL);
        assertThat(r.status()).isEqualTo(200);
        assertThat(r.at("data.totalPhotos")).isEqualTo(0);
        assertThat(r.at("data.totalReports")).isEqualTo(0);
        assertThat(r.at("data.pendingInspections")).isEqualTo(0);
        assertThat(r.at("data.completedInspections")).isEqualTo(0);
    }

    // ------------------------------------------------------------------ read-only

    @Test
    void readingTheSummaryChangesNothing() {
        TestHttp admin = signedIn("admin@opalzora.test");
        int auditBefore = auditRows().size();
        long rowsBefore = count(ALL_ROWS);
        for (int i = 0; i < 3; i++) assertThat(admin.get(URL).status()).isEqualTo(200);
        assertThat(auditRows()).as("a dashboard refresh must not flood the audit log").hasSize(auditBefore);
        assertThat(count(ALL_ROWS)).isEqualTo(rowsBefore);
    }

    @Test
    void theEndpointAcceptsNoWrites() {
        TestHttp admin = signedIn("admin@opalzora.test");
        for (String method : List.of("POST", "PUT", "PATCH", "DELETE")) {
            int status = admin.send(method, URL, Map.of(), Map.of()).status();
            assertThat(status).as(method).isGreaterThanOrEqualTo(400).isLessThan(500);
        }
        assertThat(count("select count(*) from liveview.project_photos")).isEqualTo(2);
    }
}
