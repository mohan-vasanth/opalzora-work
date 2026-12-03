package com.opalzora.liveview.project;

import com.opalzora.liveview.project.AdminProjectDtos.AdminProject;
import com.opalzora.liveview.project.AdminProjectDtos.ProjectRequest;
import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Admin-side writes and reads for projects, stages and the default inspection records. */
@Repository
public class AdminProjectRepository {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final String SELECT = """
            select p.id, p.customer_id, c.full_name as customer_name, p.project_name, p.project_location, p.project_type,
                   p.built_up_area_sqft, p.start_date, p.expected_completion_date, p.status::text as status,
                   p.progress_percentage, p.viewing_start_time, p.viewing_end_time, p.timezone, p.created_at
              from liveview.projects p join liveview.profiles c on c.id = p.customer_id
            """;

    /** Default construction stages created with every project (editable afterwards). */
    static final List<String> DEFAULT_STAGES = List.of("Foundation", "Plinth & floor base", "Super structure", "RCC frame", "Plastering");
    /** One inspection per stage (decision D5), created UPCOMING with every project. */
    static final List<String> INSPECTION_STAGES = List.of("FOUNDATION", "REINFORCEMENT", "CONCRETE_WORK", "MASONRY", "PLUMBING", "ELECTRICAL");

    private final JdbcClient jdbc;

    public AdminProjectRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(ProjectRequest r, ProjectDefaults d, UUID createdBy) {
        return jdbc.sql("""
                insert into liveview.projects (customer_id, project_name, project_location, project_type, built_up_area_sqft,
                       start_date, expected_completion_date, progress_percentage, status, viewing_start_time, viewing_end_time,
                       timezone, created_by)
                values (:cid, :name, :loc, :type, :area, :start, :end, :progress, cast(:status as liveview.project_status),
                        cast(:vs as time), cast(:ve as time), :tz, :by)
                returning id
                """)
                .param("cid", r.customerId()).param("name", r.projectName()).param("loc", r.projectLocation())
                .param("type", r.projectType()).param("area", r.builtUpAreaSqft())
                .param("start", r.startDate()).param("end", r.expectedCompletionDate())
                .param("progress", d.progress()).param("status", d.status()).param("vs", d.viewingStart()).param("ve", d.viewingEnd())
                .param("tz", d.timezone()).param("by", createdBy)
                .query(UUID.class).single();
    }

    public void insertDefaultStages(UUID projectId) {
        for (int i = 0; i < DEFAULT_STAGES.size(); i++) {
            jdbc.sql("insert into liveview.project_stages (project_id, name, position, status) values (:p, :n, :pos, 'UPCOMING')")
                    .param("p", projectId).param("n", DEFAULT_STAGES.get(i)).param("pos", i + 1).update();
        }
    }

    public void insertDefaultInspections(UUID projectId, UUID createdBy) {
        for (String stage : INSPECTION_STAGES) {
            jdbc.sql("""
                    insert into liveview.inspections (project_id, stage, status, created_by)
                    values (:p, cast(:s as liveview.inspection_stage), 'UPCOMING', :by)
                    """)
                    .param("p", projectId).param("s", stage).param("by", createdBy).update();
        }
    }

    public boolean update(UUID id, ProjectRequest r, ProjectDefaults d) {
        return jdbc.sql("""
                update liveview.projects
                   set customer_id = :cid, project_name = :name, project_location = :loc, project_type = :type,
                       built_up_area_sqft = :area, start_date = :start, expected_completion_date = :end,
                       progress_percentage = :progress, status = cast(:status as liveview.project_status),
                       viewing_start_time = cast(:vs as time), viewing_end_time = cast(:ve as time), timezone = :tz
                 where id = :id
                """)
                .param("cid", r.customerId()).param("name", r.projectName()).param("loc", r.projectLocation())
                .param("type", r.projectType()).param("area", r.builtUpAreaSqft())
                .param("start", r.startDate()).param("end", r.expectedCompletionDate())
                .param("progress", d.progress()).param("status", d.status()).param("vs", d.viewingStart()).param("ve", d.viewingEnd())
                .param("tz", d.timezone()).param("id", id)
                .update() == 1;
    }

    public boolean setStatus(UUID id, String status) {
        return jdbc.sql("update liveview.projects set status = cast(:s as liveview.project_status) where id = :id")
                .param("s", status).param("id", id).update() == 1;
    }

    public Optional<AdminProject> find(UUID id) {
        return jdbc.sql(SELECT + " where p.id = :id").param("id", id).query(AdminProjectRepository::map).optional();
    }

    public List<AdminProject> list(String q, UUID customerId, String status, int limit, int offset) {
        return jdbc.sql(SELECT + FILTER + " order by p.created_at desc, p.project_name limit :limit offset :offset")
                .param("q", q).param("like", q == null ? null : "%" + escapeLike(q) + "%").param("cid", customerId).param("status", status)
                .param("limit", limit).param("offset", offset)
                .query(AdminProjectRepository::map).list();
    }

    public long count(String q, UUID customerId, String status) {
        Long n = jdbc.sql("select count(*) from liveview.projects p join liveview.profiles c on c.id = p.customer_id" + FILTER)
                .param("q", q).param("like", q == null ? null : "%" + escapeLike(q) + "%").param("cid", customerId).param("status", status)
                .query(Long.class).single();
        return n == null ? 0 : n;
    }

    private static final String FILTER = """
             where (cast(:q as text) is null or p.project_name ilike cast(:like as text) or p.project_location ilike cast(:like as text))
               and (cast(:cid as uuid) is null or p.customer_id = cast(:cid as uuid))
               and (cast(:status as text) is null or p.status::text = cast(:status as text))
            """;

    // ------------------------------------------------------------------ customer and stage lookups

    /** True only for an existing, active account whose role is CUSTOMER. */
    public boolean isActiveCustomer(UUID customerId) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.profiles where id = :id and role = 'CUSTOMER' and is_active)")
                .param("id", customerId).query(Boolean.class).single());
    }

    public Optional<UUID> customerOf(UUID projectId) {
        return jdbc.sql("select customer_id from liveview.projects where id = :id").param("id", projectId).query(UUID.class).optional();
    }

    public record StageRow(UUID id, String name, String status) {}

    public Optional<StageRow> findStage(UUID projectId, UUID stageId) {
        return jdbc.sql("select id, name, status::text as status from liveview.project_stages where id = :s and project_id = :p")
                .param("s", stageId).param("p", projectId)
                .query((rs, n) -> new StageRow(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("status"))).optional();
    }

    public boolean otherStageInProgress(UUID projectId, UUID exceptStageId) {
        return Boolean.TRUE.equals(jdbc.sql("""
                select exists (select 1 from liveview.project_stages
                                where project_id = :p and status = 'IN_PROGRESS' and id <> :s)
                """).param("p", projectId).param("s", exceptStageId).query(Boolean.class).single());
    }

    public void updateStage(UUID stageId, String name, String status, LocalDate today) {
        jdbc.sql("""
                update liveview.project_stages
                   set name = coalesce(cast(:name as text), name),
                       status = coalesce(cast(:status as liveview.progress_status), status),
                       started_on = case when cast(:status as text) in ('IN_PROGRESS', 'COMPLETED') then coalesce(started_on, cast(:today as date)) else started_on end,
                       completed_on = case when cast(:status as text) = 'COMPLETED' then cast(:today as date)
                                           when cast(:status as text) in ('UPCOMING', 'IN_PROGRESS') then null else completed_on end
                 where id = :id
                """)
                .param("name", name).param("status", status).param("today", today).param("id", stageId).update();
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static AdminProject map(ResultSet rs, int row) throws SQLException {
        String tz = rs.getString("timezone");
        return new AdminProject(
                rs.getObject("id", UUID.class), rs.getObject("customer_id", UUID.class), rs.getString("customer_name"),
                rs.getString("project_name"), rs.getString("project_location"), rs.getString("project_type"),
                (Integer) rs.getObject("built_up_area_sqft"), rs.getObject("start_date", LocalDate.class),
                rs.getObject("expected_completion_date", LocalDate.class), rs.getString("status"), rs.getInt("progress_percentage"),
                new ViewingHours(rs.getObject("viewing_start_time", LocalTime.class).format(HHMM),
                        rs.getObject("viewing_end_time", LocalTime.class).format(HHMM), tz),
                rs.getObject("created_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toString());
    }

    /** Request values with defaults applied. */
    public record ProjectDefaults(String status, int progress, String viewingStart, String viewingEnd, String timezone) {}
}
