package com.opalzora.liveview.camera.admin;

import com.opalzora.liveview.camera.admin.AdminCameraDtos.Gateway;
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
 * Site gateways (the small computer on a site that reaches the cameras). Phase B only records them: the agent token
 * hash is never written here and no health values are returned.
 */
@Repository
public class GatewayRepository {

    private static final String SELECT = """
            select g.id, g.site_id, s.name as site_name, g.name, host(g.tunnel_ip) as tunnel_ip, g.wg_public_key,
                   g.status::text as status, g.last_seen_at, g.agent_version, g.created_at,
                   (select count(*) from liveview.cameras c where c.gateway_id = g.id) as camera_count
              from liveview.site_gateways g join liveview.camera_sites s on s.id = g.site_id
            """;

    private final JdbcClient jdbc;

    public GatewayRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID insert(UUID siteId, String name, String tunnelIp, String wgPublicKey) {
        return jdbc.sql("""
                insert into liveview.site_gateways (site_id, name, tunnel_ip, wg_public_key)
                values (:site, :name, cast(:ip as inet), :key)
                returning id
                """)
                .param("site", siteId).param("name", name).param("ip", tunnelIp + "/32").param("key", wgPublicKey)
                .query(UUID.class).single();
    }

    public boolean update(UUID id, String name, String tunnelIp, String wgPublicKey) {
        return jdbc.sql("""
                update liveview.site_gateways set name = :name, tunnel_ip = cast(:ip as inet), wg_public_key = :key where id = :id
                """)
                .param("name", name).param("ip", tunnelIp + "/32").param("key", wgPublicKey).param("id", id)
                .update() == 1;
    }

    /** Revoked gateways keep their row (history, foreign keys) but lose any token and can never be used again. */
    public boolean revoke(UUID id) {
        return jdbc.sql("update liveview.site_gateways set status = 'REVOKED', agent_token_hash = null where id = :id")
                .param("id", id).update() == 1;
    }

    public Optional<Gateway> find(UUID id) {
        return jdbc.sql(SELECT + " where g.id = :id").param("id", id).query(GatewayRepository::map).optional();
    }

    public List<Gateway> list(UUID siteId) {
        return jdbc.sql(SELECT + " where (cast(:site as uuid) is null or g.site_id = cast(:site as uuid)) order by lower(s.name), lower(g.name)")
                .param("site", siteId).query(GatewayRepository::map).list();
    }

    public boolean nameTaken(UUID siteId, String name, UUID exceptId) {
        return exists("site_id = :site and lower(name) = lower(:v)", siteId, name, exceptId);
    }

    public boolean tunnelIpTaken(String tunnelIp, UUID exceptId) {
        return exists("tunnel_ip = cast(:v as inet)", null, tunnelIp + "/32", exceptId);
    }

    public boolean wgKeyTaken(String key, UUID exceptId) {
        return exists("wg_public_key = :v", null, key, exceptId);
    }

    private boolean exists(String condition, UUID siteId, String value, UUID exceptId) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.site_gateways where " + condition
                        + " and (cast(:except as uuid) is null or id <> cast(:except as uuid)))")
                .param("site", siteId).param("v", value).param("except", exceptId)
                .query(Boolean.class).single());
    }

    private static Gateway map(ResultSet rs, int row) throws SQLException {
        OffsetDateTime seen = rs.getObject("last_seen_at", OffsetDateTime.class);
        return new Gateway(rs.getObject("id", UUID.class), rs.getObject("site_id", UUID.class), rs.getString("site_name"),
                rs.getString("name"), rs.getString("tunnel_ip"), rs.getString("wg_public_key"), rs.getString("status"),
                seen == null ? null : seen.withOffsetSameInstant(ZoneOffset.UTC).toString(), rs.getString("agent_version"),
                rs.getInt("camera_count"), rs.getObject("created_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toString());
    }
}
