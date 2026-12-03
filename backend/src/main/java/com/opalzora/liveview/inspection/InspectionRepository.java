package com.opalzora.liveview.inspection;

import com.opalzora.liveview.inspection.InspectionDtos.ChecklistItem;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class InspectionRepository {

    /** One inspection row (without children). */
    public record Row(UUID id, UUID projectId, String stage, String status, LocalDate inspectionDate, String inspectedBy, String remarks) {}

    /** An inspection photo with its private storage path (never sent to the browser). */
    public record PhotoRow(UUID id, UUID inspectionId, String storagePath, String caption) {}

    private static final String SELECT = "select id, project_id, stage::text as stage, status::text as status, inspection_date, inspected_by, remarks from liveview.inspections";

    private final JdbcClient jdbc;

    public InspectionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Row> listForProject(UUID projectId) {
        return jdbc.sql(SELECT + " where project_id = :p order by array_position(enum_range(null::liveview.inspection_stage), stage)")
                .param("p", projectId).query(InspectionRepository::map).list();
    }

    public Optional<Row> find(UUID id) {
        return jdbc.sql(SELECT + " where id = :id").param("id", id).query(InspectionRepository::map).optional();
    }

    public boolean exists(UUID projectId, String stage) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.inspections where project_id = :p and stage = cast(:s as liveview.inspection_stage))")
                .param("p", projectId).param("s", stage).query(Boolean.class).single());
    }

    public UUID insert(UUID projectId, String stage, UUID by) {
        return jdbc.sql("""
                insert into liveview.inspections (project_id, stage, status, created_by, updated_by)
                values (:p, cast(:s as liveview.inspection_stage), 'UPCOMING', :by, :by) returning id
                """).param("p", projectId).param("s", stage).param("by", by).query(UUID.class).single();
    }

    public void update(UUID id, String status, LocalDate date, String inspectedBy, String remarks, UUID by) {
        jdbc.sql("""
                update liveview.inspections
                   set status = cast(:status as liveview.progress_status), inspection_date = :date, inspected_by = :who,
                       remarks = :remarks, updated_by = :by
                 where id = :id
                """)
                .param("status", status).param("date", date).param("who", inspectedBy).param("remarks", remarks).param("by", by).param("id", id).update();
    }

    // ------------------------------------------------------------------ checklist

    /** Checklist items for several inspections, in the admin's order. */
    public List<ChecklistRow> checklistRows(List<UUID> inspectionIds) {
        if (inspectionIds.isEmpty()) return List.of();
        return jdbc.sql("select id, inspection_id, item, is_completed, remarks from liveview.inspection_checklist where inspection_id in (:ids) order by inspection_id, position, item")
                .param("ids", inspectionIds)
                .query((rs, n) -> new ChecklistRow(rs.getObject("inspection_id", UUID.class),
                        new ChecklistItem(rs.getObject("id", UUID.class), rs.getString("item"), rs.getBoolean("is_completed"), rs.getString("remarks"))))
                .list();
    }

    public record ChecklistRow(UUID inspectionId, ChecklistItem item) {}

    public int checklistCount(UUID inspectionId) {
        Integer n = jdbc.sql("select count(*)::int from liveview.inspection_checklist where inspection_id = :i").param("i", inspectionId).query(Integer.class).single();
        return n == null ? 0 : n;
    }

    public UUID insertChecklist(UUID inspectionId, String item, boolean done, String remarks) {
        return jdbc.sql("""
                insert into liveview.inspection_checklist (inspection_id, item, is_completed, remarks, position)
                values (:i, :item, :done, :remarks,
                        coalesce((select max(position) from liveview.inspection_checklist where inspection_id = :i), 0) + 1)
                returning id
                """).param("i", inspectionId).param("item", item).param("done", done).param("remarks", remarks).query(UUID.class).single();
    }

    /** @return the owning inspection id, if the checklist item exists */
    public Optional<UUID> checklistOwner(UUID checklistId) {
        return jdbc.sql("select inspection_id from liveview.inspection_checklist where id = :id").param("id", checklistId).query(UUID.class).optional();
    }

    public void updateChecklist(UUID id, String item, boolean done, String remarks) {
        jdbc.sql("update liveview.inspection_checklist set item = :item, is_completed = :done, remarks = :remarks where id = :id")
                .param("item", item).param("done", done).param("remarks", remarks).param("id", id).update();
    }

    public void deleteChecklist(UUID id) {
        jdbc.sql("delete from liveview.inspection_checklist where id = :id").param("id", id).update();
    }

    public Optional<ChecklistItem> findChecklist(UUID id) {
        return jdbc.sql("select id, item, is_completed, remarks from liveview.inspection_checklist where id = :id").param("id", id)
                .query((rs, n) -> new ChecklistItem(rs.getObject("id", UUID.class), rs.getString("item"), rs.getBoolean("is_completed"), rs.getString("remarks")))
                .optional();
    }

    // ------------------------------------------------------------------ photos

    public List<PhotoRow> photos(List<UUID> inspectionIds) {
        if (inspectionIds.isEmpty()) return List.of();
        return jdbc.sql("select id, inspection_id, storage_path, caption from liveview.inspection_photos where inspection_id in (:ids) order by inspection_id, created_at")
                .param("ids", inspectionIds).query(InspectionRepository::mapPhoto).list();
    }

    public Optional<PhotoRow> photo(UUID id) {
        return jdbc.sql("select id, inspection_id, storage_path, caption from liveview.inspection_photos where id = :id").param("id", id)
                .query(InspectionRepository::mapPhoto).optional();
    }

    public int photoCount(UUID inspectionId) {
        Integer n = jdbc.sql("select count(*)::int from liveview.inspection_photos where inspection_id = :i").param("i", inspectionId).query(Integer.class).single();
        return n == null ? 0 : n;
    }

    public UUID insertPhoto(UUID inspectionId, String path, String caption, String contentType, int size, UUID by) {
        return jdbc.sql("""
                insert into liveview.inspection_photos (inspection_id, storage_path, caption, content_type, size_bytes, created_by)
                values (:i, :path, :caption, :type, :size, :by) returning id
                """).param("i", inspectionId).param("path", path).param("caption", caption).param("type", contentType).param("size", size).param("by", by)
                .query(UUID.class).single();
    }

    public void deletePhoto(UUID id) {
        jdbc.sql("delete from liveview.inspection_photos where id = :id").param("id", id).update();
    }

    private static Row map(ResultSet rs, int n) throws SQLException {
        return new Row(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("stage"), rs.getString("status"),
                rs.getObject("inspection_date", LocalDate.class), rs.getString("inspected_by"), rs.getString("remarks"));
    }

    private static PhotoRow mapPhoto(ResultSet rs, int n) throws SQLException {
        return new PhotoRow(rs.getObject("id", UUID.class), rs.getObject("inspection_id", UUID.class), rs.getString("storage_path"), rs.getString("caption"));
    }
}
