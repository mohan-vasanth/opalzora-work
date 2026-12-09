package com.opalzora.liveview.support;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.stream.Stream;
import javax.sql.DataSource;

/**
 * A throwaway PostgreSQL 17 started on this machine for tests. It receives:
 * a stub of the Supabase-managed objects, then the REAL migration files from ../supabase/migrations,
 * then test-only seed data. Nothing here ever connects to Supabase.
 */
public final class LocalDatabase {

    public static final String APP_USER = "liveview_app";
    public static final String APP_PASSWORD = "liveview_app_local_test_only";

    private static LocalDatabase shared;

    private final EmbeddedPostgres pg;

    private LocalDatabase(EmbeddedPostgres pg) {
        this.pg = pg;
    }

    public static synchronized LocalDatabase shared() {
        if (shared == null) {
            try {
                EmbeddedPostgres pg = EmbeddedPostgres.builder().start();
                LocalDatabase db = new LocalDatabase(pg);
                db.execResource("db/supabase-stub.sql");
                for (Path migration : migrations()) db.exec(Files.readString(migration, StandardCharsets.UTF_8));
                db.execResource("db/seed-test.sql");
                Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                    try {
                        pg.close();
                    } catch (IOException ignored) {
                        // shutting down
                    }
                }));
                shared = db;
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return shared;
    }

    /** Migration files in name order, from the repository's supabase/migrations folder. */
    static List<Path> migrations() throws IOException {
        Path dir = Path.of("..", "supabase", "migrations").toAbsolutePath().normalize();
        try (Stream<Path> files = Files.list(dir)) {
            List<Path> list = files.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList();
            if (list.isEmpty()) throw new IllegalStateException("No migrations found in " + dir);
            return list;
        }
    }

    public String appJdbcUrl() {
        return "jdbc:postgresql://localhost:" + pg.getPort() + "/postgres";
    }

    /** Superuser connection (test setup and database-level security checks only). */
    public DataSource superuser() {
        return pg.getPostgresDatabase();
    }

    /** Restores the seed data between tests. */
    public void reset() {
        // R6-04 added a BEFORE TRUNCATE trigger on audit_logs that blocks TRUNCATE for every role,
        // including the table owner used here. The harness disables it only for this reset, as the
        // owner, and re-enables it immediately after — the same capability (and limitation) the R6
        // report documents: the trigger stops ordinary TRUNCATE, not an owner deliberately disabling it.
        exec("""
                alter table liveview.audit_logs disable trigger audit_logs_no_truncate;
                truncate liveview.audit_logs, liveview.revoked_sessions, liveview.app_settings,
                         liveview.profiles, auth.users restart identity cascade;
                alter table liveview.audit_logs enable trigger audit_logs_no_truncate;
                """);
        execResource("db/seed-test.sql");
    }

    public void exec(String sql) {
        try (Connection c = superuser().getConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException("SQL failed: " + e.getMessage(), e);
        }
    }

    private void execResource(String name) {
        try (var in = LocalDatabase.class.getClassLoader().getResourceAsStream(name)) {
            if (in == null) throw new IllegalStateException("Missing resource " + name);
            exec(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
