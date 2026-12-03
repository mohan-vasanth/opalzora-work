package com.opalzora.liveview.photo;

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

@Repository
public class PhotoRepository {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");
    private static final String SELECT = """
            select ph.id, ph.project_id, ph.stage_id, s.name as stage_name, ph.storage_path, ph.caption, ph.photo_date, ph.taken_at
              from liveview.project_photos ph left join liveview.project_stages s on s.id = ph.stage_id
            """;

    /** A stored photo with its private storage path (never sent to the browser). */
    public record Row(UUID id, UUID projectId, UUID stageId, String stageName, String storagePath, String caption, LocalDate photoDate, String takenAt) {}

    private final JdbcClient jdbc;

    public PhotoRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<LocalDate> dates(UUID projectId) {
        return jdbc.sql("select distinct photo_date from liveview.project_photos where project_id = :p order by photo_date desc")
                .param("p", projectId).query(LocalDate.class).list();
    }

    public List<Row> list(UUID projectId, LocalDate date, UUID stageId) {
        return jdbc.sql(SELECT + """
                 where ph.project_id = :p
                   and (cast(:date as date) is null or ph.photo_date = cast(:date as date))
                   and (cast(:stage as uuid) is null or ph.stage_id = cast(:stage as uuid))
                 order by ph.photo_date desc, ph.taken_at nulls last, ph.created_at
                """)
                .param("p", projectId).param("date", date).param("stage", stageId)
                .query(PhotoRepository::map).list();
    }

    public Optional<Row> find(UUID id) {
        return jdbc.sql(SELECT + " where ph.id = :id").param("id", id).query(PhotoRepository::map).optional();
    }

    public boolean stageBelongsToProject(UUID stageId, UUID projectId) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.project_stages where id = :s and project_id = :p)")
                .param("s", stageId).param("p", projectId).query(Boolean.class).single());
    }

    public UUID insert(UUID projectId, UUID stageId, String storagePath, String caption, LocalDate photoDate, LocalTime takenAt,
                       String contentType, int sizeBytes, UUID uploadedBy) {
        return jdbc.sql("""
                insert into liveview.project_photos (project_id, stage_id, storage_path, caption, photo_date, taken_at, content_type, size_bytes, uploaded_by)
                values (:p, :stage, :path, :caption, :date, :taken, :type, :size, :by)
                returning id
                """)
                .param("p", projectId).param("stage", stageId).param("path", storagePath).param("caption", caption)
                .param("date", photoDate).param("taken", takenAt).param("type", contentType).param("size", sizeBytes).param("by", uploadedBy)
                .query(UUID.class).single();
    }

    public boolean update(UUID id, String caption, LocalDate photoDate, UUID stageId) {
        return jdbc.sql("update liveview.project_photos set caption = :c, photo_date = :d, stage_id = :s where id = :id")
                .param("c", caption).param("d", photoDate).param("s", stageId).param("id", id).update() == 1;
    }

    public boolean delete(UUID id) {
        return jdbc.sql("delete from liveview.project_photos where id = :id").param("id", id).update() == 1;
    }

    private static Row map(ResultSet rs, int row) throws SQLException {
        LocalTime taken = rs.getObject("taken_at", LocalTime.class);
        return new Row(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getObject("stage_id", UUID.class),
                rs.getString("stage_name"), rs.getString("storage_path"), rs.getString("caption"),
                rs.getObject("photo_date", LocalDate.class), taken == null ? null : taken.format(HHMM));
    }
}
