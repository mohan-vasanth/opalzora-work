package com.opalzora.liveview.camera.stream;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Read-only facts about a camera that decide its status and whether a stream may start. Never selects a stream address. */
@Repository
public class CameraStreamRepository {

    /** Everything the status rule needs, read in one query. */
    public record CameraFacts(
            UUID id, UUID projectId, String name, boolean active, boolean testSource, boolean mainEnabled, String gatewayPath,
            UUID gatewayId, String gatewayStatus, Instant gatewayLastSeen, String tunnelIp, boolean subSet, boolean mainSet,
            String healthState, Instant healthCheckedAt) {}

    private static final String SELECT = """
            select c.id, c.project_id, c.camera_name, c.is_active, c.is_test_source, c.main_enabled, c.gateway_path, c.gateway_id,
                   g.status::text as gateway_status, g.last_seen_at, host(g.tunnel_ip) as tunnel_ip,
                   exists (select 1 from liveview.camera_sources s where s.camera_id = c.id and s.stream_kind = 'SUB')  as sub_set,
                   exists (select 1 from liveview.camera_sources s where s.camera_id = c.id and s.stream_kind = 'MAIN') as main_set,
                   h.state::text as health_state, h.checked_at
              from liveview.cameras c
              left join liveview.site_gateways g on g.id = c.gateway_id
              left join liveview.camera_health h on h.camera_id = c.id
            """;

    private final JdbcClient jdbc;

    public CameraStreamRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The camera, only if it belongs to {@code projectId}. */
    public Optional<CameraFacts> find(UUID projectId, UUID cameraId) {
        return jdbc.sql(SELECT + " where c.id = :c and c.project_id = :p")
                .param("c", cameraId).param("p", projectId).query(CameraStreamRepository::map).optional();
    }

    /** The first enabled camera of a project (by position), used for the Home card. */
    public Optional<CameraFacts> firstEnabled(UUID projectId) {
        return jdbc.sql(SELECT + " where c.project_id = :p and c.is_active order by c.position limit 1")
                .param("p", projectId).query(CameraStreamRepository::map).optional();
    }

    /** By id only (no project check): for internal synchronisation, never for a request that carries a project id. */
    public Optional<CameraFacts> findById(UUID cameraId) {
        return jdbc.sql(SELECT + " where c.id = :c").param("c", cameraId).query(CameraStreamRepository::map).optional();
    }

    public List<CameraFacts> allEnabled() {
        return jdbc.sql(SELECT + " where c.is_active order by c.id").query(CameraStreamRepository::map).list();
    }

    /** Every camera of the gateway, enabled or not. */
    public List<CameraFacts> allOfGateway(UUID gatewayId) {
        return jdbc.sql(SELECT + " where c.gateway_id = :g order by c.id").param("g", gatewayId).query(CameraStreamRepository::map).list();
    }

    public List<CameraFacts> enabledOfGateway(UUID gatewayId) {
        return jdbc.sql(SELECT + " where c.gateway_id = :g and c.is_active order by c.position, c.id")
                .param("g", gatewayId).query(CameraStreamRepository::map).list();
    }

    private static CameraFacts map(ResultSet rs, int row) throws SQLException {
        return new CameraFacts(
                rs.getObject("id", UUID.class), rs.getObject("project_id", UUID.class), rs.getString("camera_name"),
                rs.getBoolean("is_active"), rs.getBoolean("is_test_source"), rs.getBoolean("main_enabled"), rs.getString("gateway_path"),
                rs.getObject("gateway_id", UUID.class), rs.getString("gateway_status"), instant(rs, "last_seen_at"), rs.getString("tunnel_ip"),
                rs.getBoolean("sub_set"), rs.getBoolean("main_set"), rs.getString("health_state"), instant(rs, "checked_at"));
    }

    static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
