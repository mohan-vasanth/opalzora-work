package com.opalzora.liveview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.support.LocalDatabase;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * R6 migration hardening: each test here starts its own throwaway PostgreSQL and applies the
 * migration files out of the normal order, or against a database already holding a conflicting
 * object, to prove the new pre-flight checks fail loudly and change nothing instead of silently
 * reusing or skipping past the conflict. Never touches Supabase.
 */
class R6MigrationHardeningTest {

    private EmbeddedPostgres pg;

    @AfterEach
    void stopDatabase() throws IOException {
        if (pg != null) pg.close();
    }

    private void start() throws IOException {
        pg = EmbeddedPostgres.builder().start();
    }

    private void run(String sql) throws SQLException {
        try (Connection c = pg.getPostgresDatabase().getConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    private static String resource(String name) throws IOException {
        try (var in = LocalDatabase.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("Missing resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static List<Path> migrations() throws IOException {
        Path dir = Path.of("..", "supabase", "migrations").toAbsolutePath().normalize();
        try (Stream<Path> files = Files.list(dir)) {
            return files.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList();
        }
    }

    private static String migration(int indexOneBased) throws IOException {
        return Files.readString(migrations().get(indexOneBased - 1), StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ R6-01

    @Test
    void migration1FailsAndChangesNothingIfTheSchemaAlreadyExists() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));
        run("create schema liveview");

        assertThatThrownBy(() -> run(migration(1))).hasMessageContaining("Schema liveview already exists");
        // the schema is untouched by the migration: it still has none of the tables migration 1 would add
        assertThat(JdbcClient.create(pg.getPostgresDatabase())
                .sql("select count(*) from pg_tables where schemaname = 'liveview'").query(Long.class).single())
                .isZero();
    }

    // ------------------------------------------------------------------ R6-02

    @Test
    void migration2FailsAndLeavesAnExistingBucketUntouchedIfAnIdAlreadyExists() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));
        run(migration(1));
        run("insert into storage.buckets (id, name, public) values ('project-photos', 'project-photos', true)");

        assertThatThrownBy(() -> run(migration(2))).hasMessageContaining("already exists");
        assertThat(JdbcClient.create(pg.getPostgresDatabase())
                .sql("select public from storage.buckets where id = 'project-photos'").query(Boolean.class).single())
                .as("a pre-existing public bucket must stay exactly as it was")
                .isTrue();
    }

    // ------------------------------------------------------------------ R6-07 (check) + migration-1 precondition

    @Test
    void migration2FailsIfMigration1HasNotRun() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));

        assertThatThrownBy(() -> run(migration(2))).hasMessageContaining("Apply migration 1 first");
    }

    @Test
    void migration2FailsIfTheRoleHasAnElevatedAttribute() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));
        run(migration(1));
        run("alter role liveview_app bypassrls");

        assertThatThrownBy(() -> run(migration(2))).hasMessageContaining("unexpected attribute");
    }

    @Test
    void migration2FailsIfTheRoleIsAMemberOfAnotherRole() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));
        run(migration(1));
        run("create role some_other_group nologin");
        run("grant some_other_group to liveview_app");

        assertThatThrownBy(() -> run(migration(2))).hasMessageContaining("member of any other role");
    }

    // ------------------------------------------------------------------ R6-09

    @Test
    void migration3FailsIfMigration2HasNotRun() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));
        run(migration(1));

        assertThatThrownBy(() -> run(migration(3))).hasMessageContaining("Apply migration 2 first");
    }

    @Test
    void migration3SucceedsOnceMigrations1And2HaveRun() throws Exception {
        start();
        run(resource("db/supabase-stub.sql"));
        run(migration(1));
        run(migration(2));
        run(migration(3));

        assertThat(JdbcClient.create(pg.getPostgresDatabase())
                .sql("select count(*) from pg_tables where schemaname = 'liveview' and tablename = 'stream_sessions'")
                .query(Long.class).single()).isEqualTo(1L);
    }
}
