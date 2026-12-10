package com.opalzora.liveview.profile;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ProfileRepository {

    private static final String SELECT = """
            select id, full_name, email, username, role::text as role, is_active,
                   must_change_password, must_complete_account_setup,
                   temporary_password_verifier, setup_password_verifier,
                   tokens_valid_after, tokens_valid_session_id
              from liveview.profiles
            """;
    private static final String SETUP_SESSION = SELECT + """
             where setup_session_hash = :hash and setup_session_expires_at > :now
               and role = 'CUSTOMER' and is_active and must_complete_account_setup
            """;

    private final JdbcClient jdbc;

    public ProfileRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<Profile> findById(UUID id) {
        return jdbc.sql(SELECT + " where id = :id")
                .param("id", id)
                .query(ProfileRepository::map)
                .optional();
    }

    public Optional<Profile> findByEmail(String email) {
        return jdbc.sql(SELECT + " where email = :email")
                .param("email", email).query(ProfileRepository::map).optional();
    }

    public Optional<Profile> findByUsername(String username) {
        return jdbc.sql(SELECT + """
                 where username = :username and role = 'CUSTOMER' and is_active
                   and not must_complete_account_setup
                """)
                .param("username", username)
                .query(ProfileRepository::map)
                .optional();
    }

    /** Rotate the setup session only if the temporary credential just verified is still current. */
    public boolean startSetupSession(UUID id, String temporaryVerifier, byte[] hash, Instant expiresAt) {
        return jdbc.sql("""
                update liveview.profiles
                   set setup_session_hash = :hash, setup_session_expires_at = :expiresAt
                 where id = :id and is_active and must_complete_account_setup
                   and temporary_password_verifier = :verifier
                """)
                .param("id", id).param("verifier", temporaryVerifier).param("hash", hash)
                .param("expiresAt", OffsetDateTime.ofInstant(expiresAt, ZoneOffset.UTC)).update() == 1;
    }

    public Optional<Profile> findSetupSession(byte[] hash, Instant now) {
        return jdbc.sql(SETUP_SESSION)
                .param("hash", hash).param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .query(ProfileRepository::map).optional();
    }

    /** In the setup transaction, revalidate the session and serialize with reset and deactivation. */
    public Optional<Profile> lockSetupSession(UUID id, byte[] hash, Instant now) {
        return jdbc.sql(SETUP_SESSION + " and id = :id for update")
                .param("id", id).param("hash", hash).param("now", OffsetDateTime.ofInstant(now, ZoneOffset.UTC))
                .query(ProfileRepository::map).optional();
    }

    public Optional<UUID> endSetupSession(byte[] hash) {
        return jdbc.sql("""
                update liveview.profiles
                   set setup_session_hash = null, setup_session_expires_at = null
                 where setup_session_hash = :hash
                returning id
                """)
                .param("hash", hash).query(UUID.class).optional();
    }

    public boolean reserveAccountSetup(UUID id, String username, String passwordVerifier) {
        return jdbc.sql("""
                update liveview.profiles
                   set username = :username, setup_password_verifier = :verifier
                 where id = :id and role = 'CUSTOMER' and is_active and must_complete_account_setup
                   and username is null and setup_password_verifier is null
                """)
                .param("id", id).param("username", username).param("verifier", passwordVerifier)
                .update() == 1;
    }

    public boolean clearAccountSetupReservation(UUID id, String username) {
        return jdbc.sql("""
                update liveview.profiles
                   set username = null, setup_password_verifier = null
                 where id = :id and role = 'CUSTOMER' and must_complete_account_setup
                   and username = :username
                """)
                .param("id", id).param("username", username)
                .update() == 1;
    }

    public boolean completeAccountSetup(UUID id, String username, Instant validAfter) {
        return jdbc.sql("""
                update liveview.profiles
                   set must_change_password = false, must_complete_account_setup = false,
                       temporary_password_verifier = null, setup_password_verifier = null,
                       setup_session_hash = null, setup_session_expires_at = null,
                       tokens_valid_after = :validAfter, tokens_valid_session_id = null
                 where id = :id and role = 'CUSTOMER' and is_active and must_complete_account_setup
                   and username = :username and setup_password_verifier is not null
                """)
                .param("id", id).param("username", username)
                .param("validAfter", OffsetDateTime.ofInstant(validAfter, ZoneOffset.UTC))
                .update() == 1;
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
                 where id = :id and not must_complete_account_setup
                """)
                .param("validAfter", OffsetDateTime.ofInstant(validAfter, ZoneOffset.UTC))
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
                rs.getString("username"),
                Role.valueOf(rs.getString("role")),
                rs.getBoolean("is_active"),
                rs.getBoolean("must_change_password"),
                rs.getBoolean("must_complete_account_setup"),
                rs.getString("temporary_password_verifier"),
                rs.getString("setup_password_verifier"),
                validAfter == null ? null : validAfter.toInstant(),
                rs.getObject("tokens_valid_session_id", UUID.class));
    }
}
