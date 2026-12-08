package com.opalzora.liveview.camera.gateway;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Latest camera probe result (one row per camera) and the history of state changes. */
@Repository
public class CameraHealthRepository {

    /** One camera's probe result as the gateway reported it (already validated and sanitised). */
    public record Probe(UUID cameraId, String state, String lastError, String codec, Integer width, Integer height, Double fps, Integer bitrateKbps) {}

    public record Previous(String state, int consecutiveFailures) {}

    private final JdbcClient jdbc;

    public CameraHealthRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static OffsetDateTime ts(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    public Optional<Previous> previous(UUID cameraId) {
        return jdbc.sql("select state::text as state, consecutive_failures from liveview.camera_health where camera_id = :c")
                .param("c", cameraId)
                .query((rs, n) -> new Previous(rs.getString("state"), rs.getInt("consecutive_failures"))).optional();
    }

    public void upsert(Probe p, int consecutiveFailures, Instant now) {
        boolean ready = "READY".equals(p.state());
        jdbc.sql("""
                insert into liveview.camera_health (camera_id, state, last_ok_at, last_error, consecutive_failures, measured_codec,
                                                    measured_width, measured_height, measured_fps, measured_bitrate_kbps, checked_at)
                values (:c, cast(:state as liveview.camera_state), :ok, :err, :fails, cast(:codec as liveview.camera_codec), :w, :h, :fps, :br, :now)
                on conflict (camera_id) do update
                   set state = excluded.state,
                       last_ok_at = coalesce(excluded.last_ok_at, liveview.camera_health.last_ok_at),
                       last_error = excluded.last_error, consecutive_failures = excluded.consecutive_failures,
                       measured_codec = excluded.measured_codec, measured_width = excluded.measured_width,
                       measured_height = excluded.measured_height, measured_fps = excluded.measured_fps,
                       measured_bitrate_kbps = excluded.measured_bitrate_kbps, checked_at = excluded.checked_at
                """)
                .param("c", p.cameraId()).param("state", p.state()).param("ok", ready ? ts(now) : null).param("err", p.lastError())
                .param("fails", consecutiveFailures).param("codec", p.codec())
                .param("w", p.width() == null ? null : p.width().shortValue()).param("h", p.height() == null ? null : p.height().shortValue())
                .param("fps", p.fps()).param("br", p.bitrateKbps()).param("now", ts(now))
                .update();
    }

    public void recordTransition(UUID cameraId, String from, String to, String detail, Instant now) {
        jdbc.sql("""
                insert into liveview.camera_status_events (camera_id, at, from_state, to_state, detail)
                values (:c, :at, cast(:from as liveview.camera_state), cast(:to as liveview.camera_state), :d)
                """)
                .param("c", cameraId).param("at", ts(now)).param("from", from).param("to", to).param("d", detail).update();
    }

    /** A silent gateway can no longer vouch for its cameras: every READY camera of it becomes OFFLINE, with a history entry. */
    public List<UUID> markGatewayCamerasOffline(UUID gatewayId, Instant now, String detail) {
        List<UUID> changed = jdbc.sql("""
                update liveview.camera_health h set state = 'OFFLINE'
                  from liveview.cameras c
                 where c.id = h.camera_id and c.gateway_id = :g and h.state = 'READY'
                returning h.camera_id
                """).param("g", gatewayId).query(UUID.class).list();
        for (UUID id : changed) recordTransition(id, "READY", "OFFLINE", detail, now);
        return changed;
    }
}
