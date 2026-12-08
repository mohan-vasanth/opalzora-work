package com.opalzora.liveview.camera.gateway;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Gateway-side data: agent token hash, heartbeat metrics, and the stored (sealed) sources of a gateway's cameras. */
@Repository
public class GatewayAgentRepository {

    public record GatewayRow(UUID id, UUID siteId, String name) {}

    /** A sealed stream address exactly as stored. Never leaves this package except through the cipher. */
    public record SealedSource(UUID cameraId, String gatewayPath, String kind, byte[] ciphertext, byte[] nonce, int keyVersion) {}

    /** Metrics from a heartbeat. */
    public record Metrics(String agentVersion, Integer cpu, Integer ram, Integer disk, Integer handshakeAge, Integer latencyMs) {}

    private final JdbcClient jdbc;

    public GatewayAgentRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime ts(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    public Optional<GatewayRow> findByTokenHash(byte[] hash) {
        return jdbc.sql("select id, site_id, name from liveview.site_gateways where agent_token_hash = :h and status <> 'REVOKED'")
                .param("h", hash)
                .query((rs, n) -> new GatewayRow(rs.getObject("id", UUID.class), rs.getObject("site_id", UUID.class), rs.getString("name")))
                .optional();
    }

    /** Stores the hash of a new token, replacing any earlier one. False if the gateway is unknown or revoked. */
    public boolean storeTokenHash(UUID gatewayId, byte[] hash) {
        return jdbc.sql("update liveview.site_gateways set agent_token_hash = :h where id = :id and status <> 'REVOKED'")
                .param("h", hash).param("id", gatewayId).update() == 1;
    }

    public boolean exists(UUID gatewayId) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.site_gateways where id = :id)")
                .param("id", gatewayId).query(Boolean.class).single());
    }

    public boolean isRevoked(UUID gatewayId) {
        return Boolean.TRUE.equals(jdbc.sql("select status = 'REVOKED' from liveview.site_gateways where id = :id")
                .param("id", gatewayId).query(Boolean.class).optional().orElse(false));
    }

    public void recordHeartbeat(UUID gatewayId, Metrics m, Instant now) {
        jdbc.sql("""
                update liveview.site_gateways
                   set status = 'ONLINE', last_seen_at = :now, agent_version = :v, cpu_percent = :cpu, ram_percent = :ram,
                       disk_percent = :disk, wg_handshake_age_seconds = :hs, uplink_latency_ms = :lat
                 where id = :id and status <> 'REVOKED'
                """)
                .param("now", ts(now)).param("v", m.agentVersion())
                .param("cpu", m.cpu() == null ? null : m.cpu().shortValue()).param("ram", m.ram() == null ? null : m.ram().shortValue())
                .param("disk", m.disk() == null ? null : m.disk().shortValue()).param("hs", m.handshakeAge()).param("lat", m.latencyMs())
                .param("id", gatewayId).update();
    }

    public Set<UUID> cameraIdsOf(UUID gatewayId) {
        return Set.copyOf(jdbc.sql("select id from liveview.cameras where gateway_id = :g").param("g", gatewayId).query(UUID.class).list());
    }

    /** Sealed sources of this gateway's enabled cameras: the sub stream always, the main stream only when it is on. */
    public List<SealedSource> sealedSourcesOf(UUID gatewayId) {
        return jdbc.sql("""
                select c.id as camera_id, c.gateway_path, s.stream_kind::text as kind, s.rtsp_ciphertext, s.rtsp_nonce, s.key_version
                  from liveview.cameras c join liveview.camera_sources s on s.camera_id = c.id
                 where c.gateway_id = :g and c.is_active and (s.stream_kind = 'SUB' or (s.stream_kind = 'MAIN' and c.main_enabled))
                 order by c.position, c.id, s.stream_kind
                """)
                .param("g", gatewayId)
                .query((rs, n) -> new SealedSource(rs.getObject("camera_id", UUID.class), rs.getString("gateway_path"), rs.getString("kind"),
                        rs.getBytes("rtsp_ciphertext"), rs.getBytes("rtsp_nonce"), rs.getInt("key_version")))
                .list();
    }

    /** Gateways that have not reported for too long are marked OFFLINE. Returns their ids. */
    public List<UUID> markStaleOffline(Instant cutoff) {
        return jdbc.sql("update liveview.site_gateways set status = 'OFFLINE' where status = 'ONLINE' and (last_seen_at is null or last_seen_at < :cutoff) returning id")
                .param("cutoff", ts(cutoff)).query(UUID.class).list();
    }
}
