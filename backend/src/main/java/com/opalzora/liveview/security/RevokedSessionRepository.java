package com.opalzora.liveview.security;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Supabase access tokens are self-contained and stay valid until they expire. Sessions the user signs out
 * of (or that are replaced by a password change) are recorded here so their tokens are rejected at once.
 */
@Repository
public class RevokedSessionRepository {

    private final JdbcClient jdbc;

    public RevokedSessionRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void revoke(UUID sessionId, UUID userId, Instant expiresAt) {
        jdbc.sql("""
                insert into liveview.revoked_sessions (session_id, user_id, expires_at)
                values (:sid, :uid, :exp)
                on conflict (session_id) do nothing
                """)
                .param("sid", sessionId)
                .param("uid", userId)
                .param("exp", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC))
                .update();
        // housekeeping: entries are useless once the token would have expired anyway
        jdbc.sql("delete from liveview.revoked_sessions where expires_at < now() - interval '1 day'").update();
    }

    public boolean isRevoked(UUID sessionId) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.revoked_sessions where session_id = :sid)")
                .param("sid", sessionId)
                .query(Boolean.class)
                .single());
    }
}
