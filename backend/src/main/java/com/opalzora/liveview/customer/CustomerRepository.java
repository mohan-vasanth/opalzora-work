package com.opalzora.liveview.customer;

import com.opalzora.liveview.customer.CustomerDtos.Customer;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Customer rows of liveview.profiles. Only role CUSTOMER is ever read or changed here. */
@Repository
public class CustomerRepository {

    record PasswordResetState(boolean pendingSetup, boolean setupReserved) {}

    private static final String SELECT = """
            select p.id, p.full_name, p.email, p.phone, p.is_active, p.must_change_password, p.created_at,
                   (select count(*)::int from liveview.projects pr where pr.customer_id = p.id) as project_count
              from liveview.profiles p
            """;

    private final JdbcClient jdbc;

    public CustomerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public boolean emailExists(String email) {
        return Boolean.TRUE.equals(jdbc.sql("select exists (select 1 from liveview.profiles where email = :e)")
                .param("e", email).query(Boolean.class).single());
    }

    public void insert(UUID id, String fullName, String email, String phone, String temporaryVerifier) {
        jdbc.sql("""
                insert into liveview.profiles (id, full_name, email, phone, role, is_active,
                                               must_change_password, must_complete_account_setup, temporary_password_verifier)
                values (:id, :name, :email, :phone, 'CUSTOMER', true, true, true, :verifier)
                """)
                .param("id", id).param("name", fullName).param("email", email).param("phone", phone)
                .param("verifier", temporaryVerifier)
                .update();
    }

    public Optional<Customer> find(UUID id) {
        return jdbc.sql(SELECT + " where p.id = :id and p.role = 'CUSTOMER'")
                .param("id", id).query(CustomerRepository::map).optional();
    }

    public List<Customer> list(String q, int limit, int offset) {
        return jdbc.sql(SELECT + """
                 where p.role = 'CUSTOMER'
                   and (cast(:q as text) is null or p.full_name ilike cast(:like as text) or p.email ilike cast(:like as text))
                 order by p.created_at desc, p.full_name
                 limit :limit offset :offset
                """)
                .param("q", q).param("like", q == null ? null : "%" + escapeLike(q) + "%")
                .param("limit", limit).param("offset", offset)
                .query(CustomerRepository::map).list();
    }

    public long count(String q) {
        Long n = jdbc.sql("""
                select count(*) from liveview.profiles p
                 where p.role = 'CUSTOMER'
                   and (cast(:q as text) is null or p.full_name ilike cast(:like as text) or p.email ilike cast(:like as text))
                """)
                .param("q", q).param("like", q == null ? null : "%" + escapeLike(q) + "%")
                .query(Long.class).single();
        return n == null ? 0 : n;
    }

    /** Only a CUSTOMER row with no projects can reach here; CustomerService checks that first. */
    public boolean delete(UUID id) {
        return jdbc.sql("delete from liveview.profiles where id = :id and role = 'CUSTOMER'")
                .param("id", id).update() == 1;
    }

    public boolean update(UUID id, String fullName, String phone) {
        return jdbc.sql("update liveview.profiles set full_name = :n, phone = :p where id = :id and role = 'CUSTOMER'")
                .param("n", fullName).param("p", phone).param("id", id).update() == 1;
    }

    /**
     * Activates or deactivates. Deactivation also moves the token cut-off to {@code cutOff}, so every token
     * issued before it is rejected for good (reactivation does not bring old sessions back).
     */
    public boolean setActive(UUID id, boolean active, OffsetDateTime cutOff) {
        return jdbc.sql("""
                update liveview.profiles
                   set is_active = :active,
                       tokens_valid_after = coalesce(cast(:cutOff as timestamptz), tokens_valid_after),
                       tokens_valid_session_id = case when cast(:cutOff as timestamptz) is null then tokens_valid_session_id else null end,
                       setup_session_hash = case when :active then setup_session_hash else null end,
                       setup_session_expires_at = case when :active then setup_session_expires_at else null end
                 where id = :id and role = 'CUSTOMER'
                """)
                .param("active", active).param("cutOff", cutOff).param("id", id).update() == 1;
    }

    Optional<PasswordResetState> lockForPasswordReset(UUID id) {
        return jdbc.sql("""
                select must_complete_account_setup, must_complete_account_setup and username is not null as setup_reserved
                  from liveview.profiles
                 where id = :id and role = 'CUSTOMER'
                   for update
                """)
                .param("id", id).query((rs, row) -> new PasswordResetState(
                        rs.getBoolean("must_complete_account_setup"), rs.getBoolean("setup_reserved"))).optional();
    }

    boolean replaceTemporarySetupPassword(UUID id, String verifier) {
        return jdbc.sql("""
                update liveview.profiles
                   set temporary_password_verifier = :verifier,
                       setup_session_hash = null, setup_session_expires_at = null
                 where id = :id and role = 'CUSTOMER' and must_complete_account_setup and username is null
                """)
                .param("id", id).param("verifier", verifier).update() == 1;
    }

    /** After an admin sets a temporary password: force a change at next sign-in and end every session. */
    public boolean markTemporaryPassword(UUID id, OffsetDateTime cutOff) {
        return jdbc.sql("""
                update liveview.profiles
                   set must_change_password = true, tokens_valid_after = :cutOff, tokens_valid_session_id = null
                 where id = :id and role = 'CUSTOMER'
                """)
                .param("cutOff", cutOff).param("id", id).update() == 1;
    }

    public static OffsetDateTime utc(java.time.Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static String escapeLike(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static Customer map(ResultSet rs, int row) throws SQLException {
        return new Customer(
                rs.getObject("id", UUID.class), rs.getString("full_name"), rs.getString("email"), rs.getString("phone"),
                rs.getBoolean("is_active"), rs.getBoolean("must_change_password"), rs.getInt("project_count"),
                rs.getObject("created_at", OffsetDateTime.class).withOffsetSameInstant(ZoneOffset.UTC).toString());
    }
}
