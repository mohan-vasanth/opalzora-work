package com.opalzora.liveview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.support.LocalDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Verifies the access-control migration against the real SQL (applied to the local test database). */
class DatabaseSecurityTest {

    private final LocalDatabase db = LocalDatabase.shared();

    @BeforeEach
    void reset() {
        db.reset();
    }

    private Connection asApp() throws SQLException {
        return DriverManager.getConnection(db.appJdbcUrl(), LocalDatabase.APP_USER, LocalDatabase.APP_PASSWORD);
    }

    @Test
    void browserRolesCannotTouchTheLiveviewSchema() {
        for (String role : List.of("anon", "authenticated")) {
            assertThatThrownBy(() -> db.exec("set role " + role + "; select * from liveview.profiles;"))
                    .as(role).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> db.exec("set role " + role + "; insert into liveview.audit_logs(action, entity_type) values ('X','Y');"))
                    .as(role).hasMessageContaining("permission denied");
        }
    }

    @Test
    void rowLevelSecurityIsOnForEveryTable() {
        List<Map<String, Object>> rows = JdbcClient.create(db.superuser())
                .sql("select tablename, rowsecurity from pg_tables where schemaname = 'liveview'").query().listOfRows();
        assertThat(rows).hasSizeGreaterThanOrEqualTo(15);
        assertThat(rows).allSatisfy(r -> assertThat(r.get("rowsecurity")).as((String) r.get("tablename")).isEqualTo(true));
    }

    @Test
    void backendRoleCanReadAndWriteButAuditLogIsAppendOnly() throws SQLException {
        try (Connection c = asApp(); Statement s = c.createStatement()) {
            assertThat(s.executeQuery("select count(*) from liveview.projects").next()).isTrue();
            s.executeUpdate("insert into liveview.audit_logs (action, entity_type) values ('TEST', 'test')");
            assertThatThrownBy(() -> s.executeUpdate("update liveview.audit_logs set action = 'TAMPERED'"))
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> s.executeUpdate("delete from liveview.audit_logs"))
                    .hasMessageContaining("permission denied");
            assertThatThrownBy(() -> s.executeUpdate("truncate liveview.projects"))
                    .hasMessageContaining("permission denied");
        }
    }

    @Test
    void auditLogTriggerBlocksChangesEvenForPrivilegedRoles() {
        db.exec("insert into liveview.audit_logs (action, entity_type) values ('TEST', 'test')");
        assertThatThrownBy(() -> db.exec("update liveview.audit_logs set action = 'TAMPERED'"))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> db.exec("delete from liveview.audit_logs"))
                .hasMessageContaining("append-only");
    }

    @Test
    void backendRoleCannotChangeSchemaOrReadOtherSchemas() throws SQLException {
        try (Connection c = asApp(); Statement s = c.createStatement()) {
            assertThatThrownBy(() -> s.execute("create table liveview.evil (id int)")).hasMessageContaining("permission denied");
            assertThatThrownBy(() -> s.execute("drop table liveview.projects")).hasMessageContaining("must be owner");
            assertThatThrownBy(() -> s.executeQuery("select * from auth.users")).hasMessageContaining("permission denied");
        }
    }

    @Test
    void storageBucketsArePrivate() {
        List<Map<String, Object>> buckets = JdbcClient.create(db.superuser())
                .sql("select id, public from storage.buckets").query().listOfRows();
        assertThat(buckets).extracting(b -> b.get("id")).containsExactlyInAnyOrder("project-photos", "inspection-photos", "report-attachments");
        assertThat(buckets).allSatisfy(b -> assertThat(b.get("public")).isEqualTo(false));
    }

    @Test
    void auditLogCannotBeTruncatedEvenByTheOwnerAndCreatedAtIsAlwaysForced() {
        // R6-04: row-level triggers never fire for TRUNCATE, so a statement-level trigger is required
        // to block it for every role, including the table owner (whom the superuser connection acts as).
        assertThatThrownBy(() -> db.exec("truncate liveview.audit_logs")).hasMessageContaining("append-only");

        db.exec("insert into liveview.audit_logs (action, entity_type, created_at) "
                + "values ('BACKDATED', 'test', '2001-01-01T00:00:00Z')");
        List<Map<String, Object>> rows = JdbcClient.create(db.superuser())
                .sql("select created_at from liveview.audit_logs where action = 'BACKDATED'").query().listOfRows();
        assertThat(rows).hasSize(1);
        assertThat(((java.sql.Timestamp) rows.get(0).get("created_at")).toLocalDateTime().getYear())
                .as("created_at must be forced to now(), not the caller-supplied value")
                .isGreaterThan(2001);
    }

    @Test
    void appSettingsTouchTriggerUpdatesUpdatedAt() {
        // R6-05: app_settings was missing its touch trigger even though it has updated_at.
        db.exec("insert into liveview.app_settings (key, value) values ('r_test_key', '{}') "
                + "on conflict (key) do update set value = '{}'");
        db.exec("update liveview.app_settings set updated_at = '2001-01-01T00:00:00Z' where key = 'r_test_key'");
        db.exec("update liveview.app_settings set value = '{\"x\":1}' where key = 'r_test_key'");
        List<Map<String, Object>> rows = JdbcClient.create(db.superuser())
                .sql("select updated_at from liveview.app_settings where key = 'r_test_key'").query().listOfRows();
        assertThat(((java.sql.Timestamp) rows.get(0).get("updated_at")).toLocalDateTime().getYear())
                .as("app_settings_touch trigger must refresh updated_at on update")
                .isGreaterThan(2001);
        db.exec("delete from liveview.app_settings where key = 'r_test_key'");
    }

    private long countAsAuthenticated(String sql) throws SQLException {
        try (Connection c = db.superuser().getConnection(); Statement s = c.createStatement()) {
            s.execute("set role authenticated");
            try (ResultSet rs = s.executeQuery(sql)) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    @Test
    void restrictivePolicyBlocksTheThreePrivateBucketsEvenWithAPermissivePolicyButLeavesOthersAlone() throws SQLException {
        // R6-03: simulate a pre-existing permissive policy on storage.objects (the scenario a shared,
        // already-configured Supabase project could present) and confirm the migration's restrictive
        // policy still excludes the three private buckets from anon/authenticated, while an unrelated
        // bucket stays reachable.
        var superJdbc = JdbcClient.create(db.superuser());
        superJdbc.sql("insert into storage.buckets (id, name, public) values ('other-bucket', 'other-bucket', false) "
                + "on conflict (id) do nothing").update();
        superJdbc.sql("drop policy if exists test_permissive_all on storage.objects").update();
        superJdbc.sql("create policy test_permissive_all on storage.objects for all to authenticated using (true) with check (true)").update();
        try {
            superJdbc.sql("insert into storage.objects (bucket_id, name) values ('project-photos', 'secret.jpg')").update();
            superJdbc.sql("insert into storage.objects (bucket_id, name) values ('other-bucket', 'ok.jpg')").update();

            assertThat(countAsAuthenticated("select count(*) from storage.objects where bucket_id = 'project-photos'"))
                    .as("the restrictive policy must block a private bucket despite the permissive policy")
                    .isEqualTo(0L);
            assertThat(countAsAuthenticated("select count(*) from storage.objects where bucket_id = 'other-bucket'"))
                    .as("an unrelated bucket must stay reachable")
                    .isEqualTo(1L);
        } finally {
            superJdbc.sql("delete from storage.objects where bucket_id in ('project-photos', 'other-bucket')").update();
            superJdbc.sql("delete from storage.buckets where id = 'other-bucket'").update();
            superJdbc.sql("drop policy if exists test_permissive_all on storage.objects").update();
        }
    }

    @Test
    void constraintsRejectInvalidData() {
        assertThatThrownBy(() -> db.exec("update liveview.projects set progress_percentage = 101"))
                .hasMessageContaining("check constraint");
        assertThatThrownBy(() -> db.exec("""
                insert into liveview.daily_reports (project_id, report_date, work_completed, progress_percentage)
                values ('10000000-0000-4000-8000-00000000000a', '2026-12-01', array['dup'], 10)"""))
                .hasMessageContaining("daily_reports_one_per_day_uq");
        assertThatThrownBy(() -> db.exec("update liveview.profiles set email = 'UPPER@opalzora.test' where role = 'ADMIN'"))
                .hasMessageContaining("check constraint");
    }
}
