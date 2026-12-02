package com.opalzora.liveview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.support.LocalDatabase;
import java.sql.Connection;
import java.sql.DriverManager;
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
