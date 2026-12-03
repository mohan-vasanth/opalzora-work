package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.camera.admin.AdminCameraDtos.Site;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SiteRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Camera sites (a physical location that has its own internet connection and gateway). */
@Repository
public class SiteRepository {

    private static final String SELECT = """
            select s.id, s.name, s.location, s.connection_type::text as connection_type, s.is_active, s.created_at,
                   (select count(*) from liveview.site_gateways g where g.site_id = s.id) as gateway_count,
                   (select count(*) from liveview.cameras c where c.site_id = s.id) as camera_count
              from liveview.camera_sites s
            """;

    private final JdbcClient jdbc;

    public SiteRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(SiteRequest r, boolean active, UUID createdBy) {
        return jdbc.sql("""
                insert into liveview.camera_sites (name, location, connection_type, is_active, created_by)
                values (:name, :loc, cast(:conn as liveview.camera_connection), :active, :by)
                returning id
                """)
                .param("name", r.name()).param("loc", r.location()).param("conn", r.connectionType())
                .param("active", active).param("by", createdBy)
                .query(UUID.class).single();
    }

    public boolean update(UUID id, SiteRequest r, boolean active) {
        return jdbc.sql("""
                update liveview.camera_sites
                   set name = :name, location = :loc, connection_type = cast(:conn as liveview.camera_connection), is_active = :active
                 where id = :id
                """)
                .param("name", r.name()).param("loc", r.location()).param("conn", r.connectionType())
                .param("active", active).param("id", id)
                .update() == 1;
    }

    public Optional<Site> find(UUID id) {
        return jdbc.sql(SELECT + " where s.id = :id").param("id", id).query(SiteRepository::map).optional();
    }

    public List<Site> list() {
        return jdbc.sql(SELECT + " order by lower(s.name)").query(SiteRepository::map).list();
    }

    /** Names are unique ignoring case. */
    public boolean nameTaken(String name, UUID exceptId) {
        return Boolean.TRUE.equals(jdbc.sql("""
                select exists (select 1 from liveview.camera_sites
                                where lower(name) = lower(:n) and (cast(:except as uuid) is null or id <> cast(:except as uuid)))
                """).param("n", name).param("except", exceptId).query(Boolean.class).single());
    }

    private static Site map(ResultSet rs, int row) throws SQLException {
        return new Site(rs.getObject("id", UUID.class), rs.getString("name"), rs.getString("location"), rs.getString("connection_type"),
                rs.getBoolean("is_active"), rs.getInt("gateway_count"), rs.getInt("camera_count"),
                rs.getObject("created_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toString());
    }
}
