package com.opalzora.liveview.report;

import com.opalzora.liveview.report.ReportDtos.Manpower;
import com.opalzora.liveview.report.ReportDtos.Material;
import com.opalzora.liveview.report.ReportDtos.Report;
import com.opalzora.liveview.report.ReportDtos.ReportListItem;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

@Repository
public class ReportRepository {

    /** "Report No." is the report's position in the project's timeline (not stored). */
    private static final String NUMBER = """
            (select count(*)::int from liveview.daily_reports r2 where r2.project_id = r.project_id and r2.report_date <= r.report_date)
            """;

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public ReportRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    public record Row(UUID id, UUID projectId, LocalDate reportDate) {}

    public List<ReportListItem> list(UUID projectId) {
        return jdbc.sql("select r.id, r.report_date, " + NUMBER + " as number from liveview.daily_reports r where r.project_id = :p order by r.report_date desc")
                .param("p", projectId)
                .query((rs, n) -> new ReportListItem(rs.getObject("id", UUID.class), rs.getObject("report_date", LocalDate.class), rs.getInt("number")))
                .list();
    }

    public Optional<Report> findByDate(UUID projectId, LocalDate date) {
        return findOne("where r.project_id = :p and r.report_date = :d", projectId, date, null);
    }

    public Optional<Report> findById(UUID id) {
        return findOne("where r.id = :id", null, null, id);
    }

    public Optional<Row> row(UUID id) {
        return jdbc.sql("select id, project_id, report_date from liveview.daily_reports where id = :id").param("id", id)
                .query((rs, n) -> new Row(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("report_date", LocalDate.class)))
                .optional();
    }

    private Optional<Report> findOne(String where, UUID projectId, LocalDate date, UUID id) {
        JdbcClient.StatementSpec spec = jdbc.sql("""
                select r.id, r.report_date, %s as number, r.work_completed, r.site_progress_summary, r.progress_percentage,
                       r.next_day_plan, r.remarks
                  from liveview.daily_reports r %s
                """.formatted(NUMBER, where));
        if (projectId != null) spec = spec.param("p", projectId).param("d", date);
        if (id != null) spec = spec.param("id", id);
        Optional<Head> head = spec.query(ReportRepository::mapHead).optional();
        return head.map(h -> new Report(h.id(), h.reportDate(), h.number(), h.workCompleted(), manpower(h.id()), materials(h.id()),
                h.siteProgressSummary(), h.progressPercentage(), h.nextDayPlan(), h.remarks(), List.of()));
    }

    private List<Manpower> manpower(UUID reportId) {
        return jdbc.sql("select role, headcount from liveview.daily_report_manpower where report_id = :r order by position, role")
                .param("r", reportId).query((rs, n) -> new Manpower(rs.getString("role"), (int) rs.getShort("headcount"))).list();
    }

    private List<Material> materials(UUID reportId) {
        return jdbc.sql("select material, quantity, unit from liveview.daily_report_materials where report_id = :r order by position, material")
                .param("r", reportId).query((rs, n) -> new Material(rs.getString("material"), rs.getBigDecimal("quantity"), rs.getString("unit"))).list();
    }

    // ------------------------------------------------------------------ writes

    public boolean existsOnDate(UUID projectId, LocalDate date) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.daily_reports where project_id = :p and report_date = :d)")
                .param("p", projectId).param("d", date).query(Boolean.class).single());
    }

    public UUID insert(UUID projectId, LocalDate date, ReportDtos.ReportRequest r, List<String> work, List<String> plan, UUID by) {
        return jdbc.sql("""
                insert into liveview.daily_reports (project_id, report_date, work_completed, site_progress_summary, progress_percentage,
                                                    next_day_plan, remarks, created_by, updated_by)
                values (:p, :d, %s, :summary, :progress, %s, :remarks, :by, :by)
                returning id
                """.formatted(textArray(":work"), textArray(":plan")))
                .param("p", projectId).param("d", date).param("work", jsonArray(work)).param("summary", r.siteProgressSummary())
                .param("progress", r.progressPercentage()).param("plan", jsonArray(plan)).param("remarks", r.remarks()).param("by", by)
                .query(UUID.class).single();
    }

    public void update(UUID id, ReportDtos.ReportRequest r, List<String> work, List<String> plan, UUID by) {
        jdbc.sql("""
                update liveview.daily_reports
                   set work_completed = %s, site_progress_summary = :summary, progress_percentage = :progress,
                       next_day_plan = %s, remarks = :remarks, updated_by = :by
                 where id = :id
                """.formatted(textArray(":work"), textArray(":plan")))
                .param("work", jsonArray(work)).param("summary", r.siteProgressSummary()).param("progress", r.progressPercentage())
                .param("plan", jsonArray(plan)).param("remarks", r.remarks()).param("by", by).param("id", id).update();
    }

    public void replaceChildren(UUID reportId, List<Manpower> manpower, List<Material> materials) {
        jdbc.sql("delete from liveview.daily_report_manpower where report_id = :r").param("r", reportId).update();
        jdbc.sql("delete from liveview.daily_report_materials where report_id = :r").param("r", reportId).update();
        for (int i = 0; i < manpower.size(); i++) {
            jdbc.sql("insert into liveview.daily_report_manpower (report_id, role, headcount, position) values (:r, :role, :n, :pos)")
                    .param("r", reportId).param("role", manpower.get(i).role()).param("n", manpower.get(i).headcount()).param("pos", i + 1).update();
        }
        for (int i = 0; i < materials.size(); i++) {
            Material m = materials.get(i);
            jdbc.sql("insert into liveview.daily_report_materials (report_id, material, quantity, unit, position) values (:r, :m, :q, :u, :pos)")
                    .param("r", reportId).param("m", m.material()).param("q", m.quantity()).param("u", m.unit()).param("pos", i + 1).update();
        }
    }

    public Optional<LocalDate> latestDate(UUID projectId) {
        return jdbc.sql("select max(report_date) from liveview.daily_reports where project_id = :p").param("p", projectId)
                .query(LocalDate.class).optional();
    }

    public void setProjectProgress(UUID projectId, int progress) {
        jdbc.sql("update liveview.projects set progress_percentage = :p where id = :id").param("p", progress).param("id", projectId).update();
    }

    // ------------------------------------------------------------------ helpers

    /** text[] built from a JSON array parameter, keeping order (avoids driver-specific array binding). */
    private static String textArray(String param) {
        return "array(select v from jsonb_array_elements_text(cast(" + param + " as jsonb)) with ordinality t(v, i) order by i)";
    }

    private String jsonArray(List<String> items) {
        return json.writeValueAsString(items);
    }

    private record Head(UUID id, LocalDate reportDate, int number, List<String> workCompleted, String siteProgressSummary,
                        int progressPercentage, List<String> nextDayPlan, String remarks) {}

    private static Head mapHead(ResultSet rs, int row) throws SQLException {
        return new Head(rs.getObject("id", UUID.class), rs.getObject("report_date", LocalDate.class), rs.getInt("number"),
                strings(rs, "work_completed"), rs.getString("site_progress_summary"), rs.getInt("progress_percentage"),
                strings(rs, "next_day_plan"), rs.getString("remarks"));
    }

    private static List<String> strings(ResultSet rs, String column) throws SQLException {
        java.sql.Array a = rs.getArray(column);
        return a == null ? List.of() : Arrays.asList((String[]) a.getArray());
    }
}
