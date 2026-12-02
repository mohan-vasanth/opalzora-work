package com.opalzora.liveview.profile;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ProfileRepository {

    private final JdbcClient jdbc;

    public ProfileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Profile> findById(UUID id) {
        return jdbc.sql("""
                select id, full_name, email, role::text as role, is_active, must_change_password,
                       tokens_valid_after, tokens_valid_session_id
                  from liveview.profiles
                 where id = :id
                """)
                .param("id", id)
                .query(ProfileRepository::map)
                .optional();
    }

    /**
     * Clears the first-login flag and invalidates every token issued before the new session
     * ({@code validAfter} is the new token's own issue time, so no clock comparison across servers is involved).
     */
    public void completePasswordChange(UUID id, Instant validAfter, UUID newSessionId) {
        jdbc.sql("""
                update liveview.profiles
                   set must_change_password = false,
                       tokens_valid_after = :validAfter,
                       tokens_valid_session_id = :sid
                 where id = :id
                """)
                .param("validAfter", OffsetDateTime.ofInstant(validAfter, java.time.ZoneOffset.UTC))
                .param("sid", newSessionId)
                .param("id", id)
                .update();
    }

    private static Profile map(ResultSet rs, int row) throws SQLException {
        OffsetDateTime validAfter = rs.getObject("tokens_valid_after", OffsetDateTime.class);
        return new Profile(
                rs.getObject("id", UUID.class),
                rs.getString("full_name"),
                rs.getString("email"),
                Role.valueOf(rs.getString("role")),
                rs.getBoolean("is_active"),
                rs.getBoolean("must_change_password"),
                validAfter == null ? null : validAfter.toInstant(),
                rs.getObject("tokens_valid_session_id", UUID.class));
    }
}
