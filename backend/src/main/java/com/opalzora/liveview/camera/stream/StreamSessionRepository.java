package com.opalzora.liveview.camera.stream;

import com.opalzora.liveview.project.ProjectDtos.ViewingHours;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Stream sessions: one row per issued token. Tokens are only ever stored as SHA-256 hashes. */
@Repository
public class StreamSessionRepository {

    private static final DateTimeFormatter HHMM = DateTimeFormatter.ofPattern("HH:mm");

    /** What the authentication webhook needs to decide, read in one query. */
    public record SessionView(
            UUID id, UUID userId, UUID cameraId, UUID projectId, String quality, Instant issuedAt, Instant expiresAt,
            Instant endedAt, Instant revokedAt, String gatewayPath, boolean cameraActive, boolean userAllowed, Instant tokensValidAfter,
            ViewingHours hours) {

        public String path() {
            return gatewayPath + "-" + quality.toLowerCase();
        }
    }

    /** A revoked session whose media connection has not been confirmed closed yet. */
    public record PendingKick(UUID id, String path) {}

    public record Owned(UUID id, UUID userId, UUID cameraId, UUID projectId, Instant endedAt) {}

    private final JdbcClient jdbc;

    public StreamSessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static OffsetDateTime ts(Instant i) {
        return i == null ? null : OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }

    public UUID insert(UUID userId, UUID cameraId, UUID projectId, String quality, byte[] tokenHash, Instant issuedAt, Instant expiresAt) {
        return jdbc.sql("""
                insert into liveview.stream_sessions (user_id, camera_id, project_id, quality, token_hash, issued_at, expires_at)
                values (:u, :c, :p, cast(:q as liveview.stream_kind), :h, :issued, :exp)
                returning id
                """)
                .param("u", userId).param("c", cameraId).param("p", projectId).param("q", quality)
                .param("h", tokenHash).param("issued", ts(issuedAt)).param("exp", ts(expiresAt))
                .query(UUID.class).single();
    }

    public Optional<SessionView> findByTokenHash(byte[] hash) {
        return jdbc.sql("""
                select s.id, s.user_id, s.camera_id, s.project_id, s.quality::text as quality, s.issued_at, s.expires_at, s.ended_at, s.revoked_at,
                       c.gateway_path, c.is_active as camera_active,
                       (pr.is_active and (pr.role = 'ADMIN' or p.customer_id = s.user_id)) as user_allowed, pr.tokens_valid_after,
                       p.viewing_start_time, p.viewing_end_time, p.timezone
                  from liveview.stream_sessions s
                  join liveview.cameras c on c.id = s.camera_id and c.project_id = s.project_id
                  join liveview.projects p on p.id = s.project_id
                  join liveview.profiles pr on pr.id = s.user_id
                 where s.token_hash = :h
                """)
                .param("h", hash).query(StreamSessionRepository::mapView).optional();
    }

    public Optional<Owned> findOwned(UUID sessionId, UUID cameraId, UUID projectId) {
        return jdbc.sql("select id, user_id, camera_id, project_id, ended_at from liveview.stream_sessions where id = :s and camera_id = :c and project_id = :p")
                .param("s", sessionId).param("c", cameraId).param("p", projectId)
                .query((rs, n) -> new Owned(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getObject("camera_id", UUID.class),
                        rs.getObject("project_id", UUID.class), StreamSessionRepository.instantOf(rs, "ended_at")))
                .optional();
    }

    /**
     * Sessions that hold viewer capacity. A grant that has not connected yet only holds a slot for the token's start window
     * ({@code startWindow}); after that the token can no longer start anything, so a viewer who reloaded or closed the page
     * before connecting gets the slot back at once instead of when the session would have expired.
     */
    public int countActiveForUser(UUID userId, Instant now, Duration startWindow) {
        return count("user_id = :id", userId, now, startWindow);
    }

    public int countActiveForCamera(UUID cameraId, Instant now, Duration startWindow) {
        return count("camera_id = :id", cameraId, now, startWindow);
    }

    private int count(String where, UUID id, Instant now, Duration startWindow) {
        Integer n = jdbc.sql("select count(*)::int from liveview.stream_sessions where " + where
                        + " and ended_at is null and revoked_at is null and expires_at > :now"
                        + " and (last_seen_at is not null or issued_at > :startCut)")
                .param("id", id).param("now", ts(now)).param("startCut", ts(now.minus(startWindow))).query(Integer.class).single();
        return n == null ? 0 : n;
    }

    /** Records the first connection of a session. An address the database cannot store is skipped, never an error. */
    public void markStarted(UUID id, String protocol, String ip, String userAgent, Instant now) {
        String proto = protocol == null ? null : switch (protocol.toLowerCase()) {
            case "webrtc" -> "WEBRTC";
            case "hls" -> "HLS";
            default -> null;
        };
        String agent = userAgent == null ? null : userAgent.replaceAll("[\\p{Cntrl}]", "").strip();
        if (agent != null && agent.length() > 300) agent = agent.substring(0, 300);
        try {
            update(id, proto, ip, agent, now);
        } catch (DataAccessException e) {
            update(id, proto, null, agent, now);
        }
    }

    private void update(UUID id, String proto, String ip, String agent, Instant now) {
        jdbc.sql("""
                update liveview.stream_sessions
                   set last_seen_at = :now, ip = coalesce(ip, cast(:ip as inet)), user_agent = coalesce(user_agent, :ua),
                       protocol = coalesce(protocol, cast(:proto as liveview.stream_protocol))
                 where id = :id
                """)
                .param("now", ts(now)).param("ip", ip).param("ua", agent).param("proto", proto).param("id", id).update();
    }

    public boolean end(UUID id, Instant now) {
        return jdbc.sql("update liveview.stream_sessions set ended_at = :now where id = :id and ended_at is null")
                .param("now", ts(now)).param("id", id).update() == 1;
    }

    public void setOutcome(UUID id, String protocol, Integer startupMs, String outcome) {
        jdbc.sql("""
                update liveview.stream_sessions
                   set protocol = cast(:proto as liveview.stream_protocol), startup_ms = coalesce(:ms, startup_ms), outcome = :out
                 where id = :id
                """)
                .param("proto", protocol).param("ms", startupMs).param("out", outcome).param("id", id).update();
    }

    // ------------------------------------------------------------------ revocation

    public int revokeForCamera(UUID cameraId, Instant now) {
        return revoke("camera_id = :id", cameraId, now);
    }

    public int revokeForUser(UUID userId, Instant now) {
        return revoke("user_id = :id", userId, now);
    }

    public int revokeForProject(UUID projectId, Instant now) {
        return revoke("project_id = :id", projectId, now);
    }

    private int revoke(String where, UUID id, Instant now) {
        return jdbc.sql("update liveview.stream_sessions set revoked_at = :now where " + where + " and ended_at is null and revoked_at is null")
                .param("id", id).param("now", ts(now)).update();
    }

    /** Revoked sessions that may still hold a media connection. */
    public List<PendingKick> pendingKicks() {
        return jdbc.sql("""
                select s.id, c.gateway_path || '-' || lower(s.quality::text) as path
                  from liveview.stream_sessions s join liveview.cameras c on c.id = s.camera_id
                 where s.revoked_at is not null and s.ended_at is null
                """)
                .query((rs, n) -> new PendingKick(rs.getObject("id", UUID.class), rs.getString("path"))).list();
    }

    public void markEnded(List<UUID> ids, Instant now) {
        if (ids.isEmpty()) return;
        jdbc.sql("update liveview.stream_sessions set ended_at = :now where id in (:ids) and ended_at is null")
                .param("now", ts(now)).param("ids", ids).update();
    }

    /** Sessions whose time is up (the media server closes them itself at the same moment). */
    public int expireDue(Instant now) {
        return jdbc.sql("update liveview.stream_sessions set ended_at = :now where ended_at is null and revoked_at is null and expires_at <= :now")
                .param("now", ts(now)).update();
    }

    private static ViewingHoursHolder hours(ResultSet rs) throws SQLException {
        return new ViewingHoursHolder(rs.getObject("viewing_start_time", LocalTime.class).format(HHMM),
                rs.getObject("viewing_end_time", LocalTime.class).format(HHMM), rs.getString("timezone"));
    }

    private record ViewingHoursHolder(String start, String end, String tz) {}

    private static SessionView mapView(ResultSet rs, int row) throws SQLException {
        ViewingHoursHolder h = hours(rs);
        return new SessionView(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getObject("camera_id", UUID.class),
                rs.getObject("project_id", UUID.class), rs.getString("quality"), instantOf(rs, "issued_at"), instantOf(rs, "expires_at"),
                instantOf(rs, "ended_at"), instantOf(rs, "revoked_at"), rs.getString("gateway_path"), rs.getBoolean("camera_active"),
                rs.getBoolean("user_allowed"), instantOf(rs, "tokens_valid_after"), new ViewingHours(h.start(), h.end(), h.tz()));
    }

    static Instant instantOf(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
