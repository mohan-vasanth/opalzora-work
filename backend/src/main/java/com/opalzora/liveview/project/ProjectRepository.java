package com.opalzora.liveview.project;

import com.opalzora.liveview.camera.StreamingProperties;
import com.opalzora.liveview.project.ProjectDtos.LatestInspection;
import com.opalzora.liveview.project.ProjectDtos.LatestPhotoDay;
import com.opalzora.liveview.project.ProjectDtos.LatestReport;
import com.opalzora.liveview.project.ProjectDtos.Project;
import com.opalzora.liveview.project.ProjectDtos.ProjectListItem;
import com.opalzora.liveview.project.ProjectDtos.Stage;
import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Read queries for projects. Every customer query filters by customer_id in SQL, so a customer can
 * never receive another customer's row even if a check elsewhere were missed.
 */
@Repository
public class ProjectRepository {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final String LIST_COLUMNS = "p.id, p.project_name, p.project_location, p.status::text as status, p.timezone";
    private static final String DETAIL = """
            select p.id, p.project_name, p.project_location, p.status::text as status, p.timezone,
                   c.full_name as customer_name, p.project_type, p.built_up_area_sqft, p.start_date,
                   p.expected_completion_date, p.progress_percentage, p.viewing_start_time, p.viewing_end_time
              from liveview.projects p
              join liveview.profiles c on c.id = p.customer_id
            """;

    private final JdbcClient jdbc;
    private final StreamingProperties streaming;

    public ProjectRepository(JdbcClient jdbc, StreamingProperties streaming) {
        this.jdbc = jdbc;
        this.streaming = streaming;
    }

    public List<ProjectListItem> listForCustomer(UUID customerId) {
        return jdbc.sql("select " + LIST_COLUMNS + " from liveview.projects p where p.customer_id = :cid order by p.created_at, p.project_name")
                .param("cid", customerId)
                .query(ProjectRepository::listItem)
                .list();
    }

    public List<ProjectListItem> listAll() {
        return jdbc.sql("select " + LIST_COLUMNS + " from liveview.projects p order by p.created_at, p.project_name")
                .query(ProjectRepository::listItem)
                .list();
    }

    public Optional<Project> findForCustomer(UUID projectId, UUID customerId) {
        return jdbc.sql(DETAIL + " where p.id = :pid and p.customer_id = :cid")
                .param("pid", projectId)
                .param("cid", customerId)
                .query(ProjectRepository::detail)
                .optional();
    }

    public Optional<Project> findAny(UUID projectId) {
        return jdbc.sql(DETAIL + " where p.id = :pid")
                .param("pid", projectId)
                .query(ProjectRepository::detail)
                .optional();
    }

    public List<Stage> stages(UUID projectId) {
        return jdbc.sql("""
                select id, name, position, status::text as status, started_on, completed_on
                  from liveview.project_stages where project_id = :pid order by position
                """)
                .param("pid", projectId)
                .query((rs, n) -> new Stage(
                        rs.getObject("id", UUID.class), rs.getString("name"), rs.getInt("position"), rs.getString("status"),
                        rs.getObject("started_on", LocalDate.class), rs.getObject("completed_on", LocalDate.class)))
                .list();
    }

    /**
     * Cameras a customer can see. Same rule as the camera list (CameraController): enabled by an admin AND live
     * streaming switched on. While streaming is off the count is 0, so Home never claims a camera that Live cannot show.
     */
    public int activeCameraCount(UUID projectId) {
        Integer n = jdbc.sql("select count(*)::int from liveview.cameras where project_id = :pid and is_active and :streaming")
                .param("pid", projectId).param("streaming", streaming.enabled()).query(Integer.class).single();
        return n == null ? 0 : n;
    }

    public Optional<LatestPhotoDay> latestPhotoDay(UUID projectId) {
        return jdbc.sql("""
                select photo_date, count(*)::int as n,
                       (array_agg(caption order by taken_at nulls last, created_at))[1] as first_caption
                  from liveview.project_photos where project_id = :pid
                 group by photo_date order by photo_date desc limit 1
                """)
                .param("pid", projectId)
                .query((rs, n) -> new LatestPhotoDay(rs.getObject("photo_date", LocalDate.class), rs.getInt("n"), rs.getString("first_caption")))
                .optional();
    }

    /** "Report No." is the report's position in the project's timeline (not stored). */
    public Optional<LatestReport> latestReport(UUID projectId) {
        return jdbc.sql("""
                select r.report_date, r.progress_percentage,
                       (select count(*)::int from liveview.daily_reports r2
                         where r2.project_id = r.project_id and r2.report_date <= r.report_date) as number
                  from liveview.daily_reports r where r.project_id = :pid
                 order by r.report_date desc limit 1
                """)
                .param("pid", projectId)
                .query((rs, n) -> new LatestReport(rs.getObject("report_date", LocalDate.class), rs.getInt("number"), rs.getInt("progress_percentage")))
                .optional();
    }

    public Optional<LatestInspection> latestInspection(UUID projectId) {
        return jdbc.sql("""
                select stage::text as stage, inspection_date from liveview.inspections
                 where project_id = :pid and status <> 'UPCOMING' and inspection_date is not null
                 order by inspection_date desc limit 1
                """)
                .param("pid", projectId)
                .query((rs, n) -> new LatestInspection(rs.getString("stage"), rs.getObject("inspection_date", LocalDate.class)))
                .optional();
    }

    private static ProjectListItem listItem(ResultSet rs, int row) throws SQLException {
        return new ProjectListItem(rs.getObject("id", UUID.class), rs.getString("project_name"), rs.getString("project_location"),
                rs.getString("status"), rs.getString("timezone"));
    }

    private static Project detail(ResultSet rs, int row) throws SQLException {
        String tz = rs.getString("timezone");
        Integer area = (Integer) rs.getObject("built_up_area_sqft");
        return new Project(
                rs.getObject("id", UUID.class),
                rs.getString("project_name"),
                rs.getString("project_location"),
                rs.getString("status"),
                tz,
                rs.getString("customer_name"),
                rs.getString("project_type"),
                area,
                rs.getObject("start_date", LocalDate.class),
                rs.getObject("expected_completion_date", LocalDate.class),
                rs.getInt("progress_percentage"),
                new ViewingHours(
                        rs.getObject("viewing_start_time", LocalTime.class).format(HHMM),
                        rs.getObject("viewing_end_time", LocalTime.class).format(HHMM),
                        tz));
    }
}
