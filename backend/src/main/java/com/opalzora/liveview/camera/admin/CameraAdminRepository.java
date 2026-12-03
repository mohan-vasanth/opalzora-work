package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.camera.StreamKind;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.AdminCamera;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.GatewayRef;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SiteRef;
import com.opalzora.liveview.camera.admin.AdminCameraDtos.SourceInfo;
import com.opalzora.liveview.camera.crypto.CameraCredentialCipher.Sealed;
import java.security.SecureRandom;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Admin reads and writes for cameras and their sealed stream sources. No query here selects rtsp_ciphertext or
 * rtsp_nonce back out, and gateway_path is generated here but never returned.
 */
@Repository
public class CameraAdminRepository {

    private static final String PATH_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";
    private static final SecureRandom RANDOM = new SecureRandom();

    private static final String SELECT = """
            select c.id, c.project_id, p.project_name, cu.full_name as customer_name, c.camera_name, c.camera_identifier, c.position,
                   c.is_active, c.is_test_source, c.site_id, s.name as site_name, c.gateway_id, g.name as gateway_name,
                   g.status::text as gateway_status, c.brand, c.model, c.codec::text as codec, c.main_enabled,
                   sub.key_version as sub_key_version, sub.updated_at as sub_updated_at,
                   main.key_version as main_key_version, main.updated_at as main_updated_at,
                   c.created_at, c.updated_at
              from liveview.cameras c
              join liveview.projects p on p.id = c.project_id
              join liveview.profiles cu on cu.id = p.customer_id
              left join liveview.camera_sites s on s.id = c.site_id
              left join liveview.site_gateways g on g.id = c.gateway_id
              left join liveview.camera_sources sub on sub.camera_id = c.id and sub.stream_kind = 'SUB'
              left join liveview.camera_sources main on main.camera_id = c.id and main.stream_kind = 'MAIN'
            """;

    private static final String FILTER = """
             where (cast(:project as uuid) is null or c.project_id = cast(:project as uuid))
               and (cast(:site as uuid) is null or c.site_id = cast(:site as uuid))
               and (cast(:active as boolean) is null or c.is_active = cast(:active as boolean))
               and (cast(:q as text) is null or c.camera_name ilike cast(:like as text) or c.camera_identifier ilike cast(:like as text)
                    or p.project_name ilike cast(:like as text) or s.name ilike cast(:like as text))
            """;

    private final JdbcClient jdbc;

    public CameraAdminRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ reads

    public Optional<AdminCamera> find(UUID id) {
        return jdbc.sql(SELECT + " where c.id = :id").param("id", id).query(CameraAdminRepository::map).optional();
    }

    public List<AdminCamera> list(UUID projectId, UUID siteId, Boolean active, String q, int limit, int offset) {
        return jdbc.sql(SELECT + FILTER + " order by lower(p.project_name), c.position, c.id limit :limit offset :offset")
                .param("project", projectId).param("site", siteId).param("active", active)
                .param("q", q).param("like", q == null ? null : "%" + escapeLike(q) + "%")
                .param("limit", limit).param("offset", offset)
                .query(CameraAdminRepository::map).list();
    }

    public long count(UUID projectId, UUID siteId, Boolean active, String q) {
        Long n = jdbc.sql("""
                select count(*) from liveview.cameras c
                  join liveview.projects p on p.id = c.project_id
                  left join liveview.camera_sites s on s.id = c.site_id
                """ + FILTER)
                .param("project", projectId).param("site", siteId).param("active", active)
                .param("q", q).param("like", q == null ? null : "%" + escapeLike(q) + "%")
                .query(Long.class).single();
        return n == null ? 0 : n;
    }

    public boolean projectExists(UUID projectId) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.projects where id = :id)")
                .param("id", projectId).query(Boolean.class).single());
    }

    public boolean identifierTaken(UUID projectId, String identifier, UUID exceptCameraId) {
        return Boolean.TRUE.equals(jdbc.sql("""
                select exists (select 1 from liveview.cameras
                                where project_id = :p and lower(camera_identifier) = lower(:i)
                                  and (cast(:except as uuid) is null or id <> cast(:except as uuid)))
                """).param("p", projectId).param("i", identifier).param("except", exceptCameraId).query(Boolean.class).single());
    }

    public boolean positionTaken(UUID projectId, int position, UUID exceptCameraId) {
        return Boolean.TRUE.equals(jdbc.sql("""
                select exists (select 1 from liveview.cameras
                                where project_id = :p and position = :pos
                                  and (cast(:except as uuid) is null or id <> cast(:except as uuid)))
                """).param("p", projectId).param("pos", position).param("except", exceptCameraId).query(Boolean.class).single());
    }

    /** The first free position after the last camera of the project (1 for the first camera). */
    public int nextPosition(UUID projectId) {
        Integer n = jdbc.sql("select coalesce(max(position), 0) + 1 from liveview.cameras where project_id = :p")
                .param("p", projectId).query(Integer.class).single();
        return n == null ? 1 : n;
    }

    public Optional<SiteState> siteState(UUID siteId) {
        return jdbc.sql("select is_active from liveview.camera_sites where id = :id").param("id", siteId)
                .query((rs, n) -> new SiteState(rs.getBoolean("is_active"))).optional();
    }

    public Optional<GatewayState> gatewayState(UUID gatewayId) {
        return jdbc.sql("select site_id, status::text as status from liveview.site_gateways where id = :id").param("id", gatewayId)
                .query((rs, n) -> new GatewayState(rs.getObject("site_id", UUID.class), rs.getString("status"))).optional();
    }

    public record SiteState(boolean active) {}

    public record GatewayState(UUID siteId, String status) {}

    // ------------------------------------------------------------------ camera writes

    /** New cameras start disabled; a customer cannot see them until an admin enables them. */
    public UUID insert(UUID projectId, AdminCameraDtos.CameraRequest r, int position, boolean mainEnabled, boolean testSource) {
        return jdbc.sql("""
                insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, is_test_source, is_active,
                                              site_id, gateway_id, brand, model, codec, main_enabled)
                values (:p, :name, :ident, :pos, :path, :test, false, :site, :gw, :brand, :model,
                        cast(:codec as liveview.camera_codec), :main)
                returning id
                """)
                .param("p", projectId).param("name", r.name()).param("ident", r.identifier()).param("pos", position)
                .param("path", newGatewayPath()).param("test", testSource)
                .param("site", r.siteId()).param("gw", r.gatewayId()).param("brand", r.brand()).param("model", r.model())
                .param("codec", r.codec() == null ? "UNKNOWN" : r.codec()).param("main", mainEnabled)
                .query(UUID.class).single();
    }

    public boolean update(UUID id, AdminCameraDtos.CameraRequest r, int position, boolean mainEnabled, boolean testSource) {
        return jdbc.sql("""
                update liveview.cameras
                   set camera_name = :name, camera_identifier = :ident, position = :pos, is_test_source = :test,
                       site_id = :site, gateway_id = :gw, brand = :brand, model = :model,
                       codec = cast(:codec as liveview.camera_codec), main_enabled = :main
                 where id = :id
                """)
                .param("name", r.name()).param("ident", r.identifier()).param("pos", position).param("test", testSource)
                .param("site", r.siteId()).param("gw", r.gatewayId()).param("brand", r.brand()).param("model", r.model())
                .param("codec", r.codec() == null ? "UNKNOWN" : r.codec()).param("main", mainEnabled).param("id", id)
                .update() == 1;
    }

    public boolean setActive(UUID id, boolean active) {
        return jdbc.sql("update liveview.cameras set is_active = :a where id = :id").param("a", active).param("id", id).update() == 1;
    }

    public boolean moveToProject(UUID id, UUID projectId, int position) {
        return jdbc.sql("update liveview.cameras set project_id = :p, position = :pos where id = :id")
                .param("p", projectId).param("pos", position).param("id", id).update() == 1;
    }

    /** Disables every enabled non-test camera that uses the gateway; returns their ids. */
    public List<UUID> disableCamerasOfGateway(UUID gatewayId) {
        return jdbc.sql("update liveview.cameras set is_active = false where gateway_id = :g and is_active and not is_test_source returning id")
                .param("g", gatewayId).query(UUID.class).list();
    }

    // ------------------------------------------------------------------ sealed sources (write-only)

    public void upsertSource(UUID cameraId, StreamKind kind, Sealed sealed, UUID updatedBy) {
        jdbc.sql("""
                insert into liveview.camera_sources (camera_id, stream_kind, rtsp_ciphertext, rtsp_nonce, key_version, updated_by)
                values (:c, cast(:k as liveview.stream_kind), :ct, :nonce, :ver, :by)
                on conflict (camera_id, stream_kind) do update
                   set rtsp_ciphertext = excluded.rtsp_ciphertext, rtsp_nonce = excluded.rtsp_nonce,
                       key_version = excluded.key_version, updated_by = excluded.updated_by
                """)
                .param("c", cameraId).param("k", kind.name()).param("ct", sealed.ciphertext()).param("nonce", sealed.nonce())
                .param("ver", sealed.keyVersion()).param("by", updatedBy)
                .update();
    }

    public boolean deleteSource(UUID cameraId, StreamKind kind) {
        return jdbc.sql("delete from liveview.camera_sources where camera_id = :c and stream_kind = cast(:k as liveview.stream_kind)")
                .param("c", cameraId).param("k", kind.name()).update() == 1;
    }

    /** Presence, key version and time only. */
    public SourceInfo sourceInfo(UUID cameraId, StreamKind kind) {
        return jdbc.sql("""
                select key_version, updated_at from liveview.camera_sources
                 where camera_id = :c and stream_kind = cast(:k as liveview.stream_kind)
                """)
                .param("c", cameraId).param("k", kind.name())
                .query((rs, n) -> new SourceInfo(true, (int) rs.getShort("key_version"), iso(rs.getObject("updated_at", OffsetDateTime.class))))
                .optional().orElse(new SourceInfo(false, null, null));
    }

    // ------------------------------------------------------------------ helpers

    static String newGatewayPath() {
        StringBuilder sb = new StringBuilder(32);
        for (int i = 0; i < 32; i++) sb.append(PATH_ALPHABET.charAt(RANDOM.nextInt(PATH_ALPHABET.length())));
        return sb.toString();
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static String iso(OffsetDateTime t) {
        return t == null ? null : t.withOffsetSameInstant(ZoneOffset.UTC).toString();
    }

    private static AdminCamera map(ResultSet rs, int row) throws SQLException {
        UUID siteId = rs.getObject("site_id", UUID.class);
        UUID gatewayId = rs.getObject("gateway_id", UUID.class);
        SiteRef site = siteId == null ? null : new SiteRef(siteId, rs.getString("site_name"));
        GatewayRef gateway = gatewayId == null ? null : new GatewayRef(gatewayId, rs.getString("gateway_name"), rs.getString("gateway_status"));
        Integer subVersion = rs.getObject("sub_key_version", Integer.class);
        Integer mainVersion = rs.getObject("main_key_version", Integer.class);
        SourceInfo sub = new SourceInfo(subVersion != null, subVersion, iso(rs.getObject("sub_updated_at", OffsetDateTime.class)));
        SourceInfo main = new SourceInfo(mainVersion != null, mainVersion, iso(rs.getObject("main_updated_at", OffsetDateTime.class)));
        boolean testSource = rs.getBoolean("is_test_source");
        boolean mainEnabled = rs.getBoolean("main_enabled");
        return new AdminCamera(rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("project_name"),
                rs.getString("customer_name"), rs.getString("camera_name"), rs.getString("camera_identifier"), rs.getInt("position"),
                rs.getBoolean("is_active"), testSource, site, gateway, rs.getString("brand"), rs.getString("model"), rs.getString("codec"),
                mainEnabled, sub, main, AdminCameraDtos.setupOf(testSource, gateway, sub.configured(), mainEnabled, main.configured()),
                iso(rs.getObject("created_at", OffsetDateTime.class)), iso(rs.getObject("updated_at", OffsetDateTime.class)));
    }
}
