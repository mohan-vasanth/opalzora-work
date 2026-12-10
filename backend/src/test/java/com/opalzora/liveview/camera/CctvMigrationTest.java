package com.opalzora.liveview.camera;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.opalzora.liveview.support.LocalDatabase;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Validates migration 3 (supabase/migrations/..._liveview_cctv.sql). The migrations are applied to a separate
 * throwaway PostgreSQL that exists only for this test; Supabase never sees them.
 */
class CctvMigrationTest {

    private static final String PROFILE = "00000000-0000-4000-8000-0000000000a1";
    private static final String PROJECT = "10000000-0000-4000-8000-0000000000a1";
    private static final String KEY = "A".repeat(43) + "=";

    private static EmbeddedPostgres pg;
    private static JdbcClient db;

    @BeforeAll
    static void startDatabaseAndApplyEverything() throws Exception {
        pg = EmbeddedPostgres.builder().start();
        db = JdbcClient.create(pg.getPostgresDatabase());
        run(resource("db/supabase-stub.sql"));
        List<Path> migrations = files("migrations");
        assertThat(migrations).extracting(p -> p.getFileName().toString()).as("migrations in apply order")
                .containsSubsequence("20261202120000_liveview_schema.sql", "20261202120100_liveview_security.sql",
                        "20261203120000_liveview_cctv.sql", "20261210120000_liveview_customer_account_setup.sql");
        for (Path migration : migrations) run(Files.readString(migration, StandardCharsets.UTF_8));

        db.sql("insert into auth.users (id, email) values (cast(:id as uuid), 'cctv-migration@opalzora.test')").param("id", PROFILE).update();
        db.sql("""
                insert into liveview.profiles (id, full_name, email, role)
                values (cast(:id as uuid), 'Migration Test Customer', 'cctv-migration@opalzora.test', 'CUSTOMER')""").param("id", PROFILE).update();
        db.sql("""
                insert into liveview.projects (id, customer_id, project_name, project_location)
                values (cast(:p as uuid), cast(:c as uuid), 'Migration test project', 'Test town')""").param("p", PROJECT).param("c", PROFILE).update();
    }

    @AfterAll
    static void stopDatabase() throws IOException {
        if (pg != null) pg.close();
    }

    private static List<Path> files(String folder) throws IOException {
        Path dir = Path.of("..", "supabase", folder).toAbsolutePath().normalize();
        try (Stream<Path> s = Files.list(dir)) {
            return s.filter(p -> p.getFileName().toString().endsWith(".sql")).sorted().toList();
        }
    }

    private static String resource(String name) throws IOException {
        try (var in = LocalDatabase.class.getClassLoader().getResourceAsStream(name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static void run(String sql) throws SQLException {
        try (Connection c = pg.getPostgresDatabase().getConnection(); Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    // ------------------------------------------------------------------ helpers that create valid rows

    private String site(String name) {
        return db.sql("insert into liveview.camera_sites (name, connection_type) values (:n, '4G') returning cast(id as text)")
                .param("n", name).query(String.class).single();
    }

    private String gateway(String siteId, String name, String ip, String publicKey) {
        return db.sql("""
                insert into liveview.site_gateways (site_id, name, tunnel_ip, wg_public_key)
                values (cast(:s as uuid), :n, cast(:ip as inet), :k) returning cast(id as text)""")
                .param("s", siteId).param("n", name).param("ip", ip).param("k", publicKey).query(String.class).single();
    }

    private String camera(String siteId, String gatewayId) {
        String slug = java.util.UUID.randomUUID().toString().replace("-", "");
        String identifier = "C" + slug.substring(0, 8);
        return db.sql("""
                insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, site_id, gateway_id)
                values (cast(:p as uuid), 'Camera', :i, (select coalesce(max(position), 0) + 1 from liveview.cameras where project_id = cast(:p as uuid)),
                        :g, cast(:s as uuid), cast(:gw as uuid)) returning cast(id as text)""")
                .param("p", PROJECT).param("i", identifier).param("g", slug).param("s", siteId).param("gw", gatewayId)
                .query(String.class).single();
    }

    private static String randomKey(int seed) {
        char c = (char) ('A' + (seed % 26));
        return String.valueOf(c).repeat(43) + "=";
    }

    // ------------------------------------------------------------------ the draft applies and is locked down like migration 2

    @Test
    void newTablesAreLockedToTheBackendRoleOnly() {
        List<String> tables = List.of("camera_sites", "site_gateways", "camera_health", "camera_status_events", "stream_sessions");
        for (String t : tables) {
            assertThat(db.sql("select rowsecurity from pg_tables where schemaname = 'liveview' and tablename = :t").param("t", t).query(Boolean.class).single())
                    .as("RLS on " + t).isTrue();
            for (String role : List.of("anon", "authenticated", "public")) {
                for (String priv : List.of("select", "insert", "update", "delete")) {
                    assertThat(db.sql("select has_table_privilege(:r, :t, :p)").param("r", role).param("t", "liveview." + t).param("p", priv)
                            .query(Boolean.class).single()).as(role + " " + priv + " on " + t).isFalse();
                }
            }
            for (String priv : List.of("select", "insert", "update", "delete")) {
                assertThat(db.sql("select has_table_privilege('liveview_app', :t, :p)").param("t", "liveview." + t).param("p", priv)
                        .query(Boolean.class).single()).as("liveview_app " + priv + " on " + t).isTrue();
            }
            assertThat(db.sql("select has_table_privilege('liveview_app', :t, 'truncate')").param("t", "liveview." + t).query(Boolean.class).single()).isFalse();
        }
        assertThat(db.sql("select count(*) from pg_policies where schemaname = 'liveview' and tablename = any(cast(:t as text[]))")
                .param("t", tables.toArray(new String[0])).query(Long.class).single()).isEqualTo(5L);
    }

    @Test
    void theBackendRoleCanReadTheNewTablesButCannotChangeTheSchema() throws SQLException {
        try (Connection c = DriverManager.getConnection("jdbc:postgresql://localhost:" + pg.getPort() + "/postgres",
                LocalDatabase.APP_USER, LocalDatabase.APP_PASSWORD); Statement s = c.createStatement()) {
            assertThat(s.executeQuery("select count(*) from liveview.stream_sessions").next()).isTrue();
            assertThatThrownBy(() -> s.execute("drop table liveview.stream_sessions")).hasMessageContaining("must be owner");
            assertThatThrownBy(() -> s.execute("alter table liveview.cameras drop column site_id")).hasMessageContaining("must be owner");
            assertThatThrownBy(() -> s.execute("create table liveview.evil (id int)")).hasMessageContaining("permission denied");
        }
    }

    // ------------------------------------------------------------------ gateways

    @Test
    void aGatewayHasAUniqueIpv4HostAddressInsideTheTunnelAndAWellFormedKey() {
        String s = site("Gateway rules");
        gateway(s, "gw-ok", "10.100.7.1/32", randomKey(1));
        assertThatThrownBy(() -> gateway(s, "gw-subnet", "10.100.8.0/24", randomKey(2))).hasMessageContaining("tunnel_ip");
        assertThatThrownBy(() -> gateway(s, "gw-v6", "fd00::1/128", randomKey(3))).hasMessageContaining("tunnel_ip");
        assertThatThrownBy(() -> gateway(s, "gw-dup-ip", "10.100.7.1/32", randomKey(4))).hasMessageContaining("site_gateways_tunnel_ip_key");
        assertThatThrownBy(() -> gateway(s, "gw-dup-key", "10.100.7.2/32", randomKey(1))).hasMessageContaining("site_gateways_wg_public_key_key");
        assertThatThrownBy(() -> gateway(s, "gw-bad-key", "10.100.7.3/32", "not-a-key")).hasMessageContaining("wg_public_key");
        assertThatThrownBy(() -> gateway(s, "gw-ok", "10.100.7.4/32", randomKey(5))).hasMessageContaining("site_gateways_site_id_name_key");
    }

    // ------------------------------------------------------------------ cameras

    @Test
    void aCameraCanOnlyUseAGatewayOfItsOwnSite() {
        String siteA = site("Site A cams");
        String siteB = site("Site B cams");
        String gwA = gateway(siteA, "gw-a", "10.100.20.1/32", randomKey(10));

        assertThat(camera(siteA, gwA)).isNotBlank();
        assertThatThrownBy(() -> camera(siteB, gwA)).hasMessageContaining("cameras_gateway_site_fk");
        assertThatThrownBy(() -> db.sql("""
                insert into liveview.cameras (project_id, camera_name, camera_identifier, position, gateway_path, gateway_id)
                values (cast(:p as uuid), 'No site', 'NOSITE', 90, :g, cast(:gw as uuid))""")
                .param("p", PROJECT).param("g", "b".repeat(32)).param("gw", gwA).update()).hasMessageContaining("cameras_gateway_needs_site_ck");
        assertThat(db.sql("select codec::text || '/' || main_enabled from liveview.cameras where id = cast(:c as uuid)")
                .param("c", camera(siteA, gwA)).query(String.class).single()).isEqualTo("UNKNOWN/false");
    }

    @Test
    void aSiteOrGatewayInUseCannotBeDeleted() {
        String s = site("In use");
        String gw = gateway(s, "gw-in-use", "10.100.30.1/32", randomKey(11));
        camera(s, gw);
        assertThatThrownBy(() -> db.sql("delete from liveview.site_gateways where id = cast(:g as uuid)").param("g", gw).update())
                .hasMessageContaining("cameras_gateway_site_fk");
        assertThatThrownBy(() -> db.sql("delete from liveview.camera_sites where id = cast(:s as uuid)").param("s", s).update())
                .hasMessageContaining("violates foreign key");
    }

    // ------------------------------------------------------------------ one encrypted source per camera and stream

    @Test
    void aCameraHasOneStoredSourcePerStreamKindAndTheTriggerStampsChanges() throws Exception {
        String s = site("Sources");
        String cam = camera(s, gateway(s, "gw-src", "10.100.40.1/32", randomKey(12)));
        String insert = """
                insert into liveview.camera_sources (camera_id, stream_kind, rtsp_ciphertext, rtsp_nonce)
                values (cast(:c as uuid), cast(:k as liveview.stream_kind), decode('00ff', 'hex'), decode('000102030405060708090a0b', 'hex'))""";
        db.sql(insert).param("c", cam).param("k", "SUB").update();
        db.sql(insert).param("c", cam).param("k", "MAIN").update();
        assertThatThrownBy(() -> db.sql(insert).param("c", cam).param("k", "SUB").update()).hasMessageContaining("camera_sources_pkey");
        assertThat(db.sql("select count(*) from liveview.camera_sources where camera_id = cast(:c as uuid)").param("c", cam).query(Long.class).single()).isEqualTo(2L);

        db.sql("update liveview.camera_sources set updated_at = now() - interval '1 day' where camera_id = cast(:c as uuid)").param("c", cam).update();
        db.sql("update liveview.camera_sources set key_version = 2 where camera_id = cast(:c as uuid) and stream_kind = 'MAIN'").param("c", cam).update();
        assertThat(db.sql("select updated_at > now() - interval '1 minute' from liveview.camera_sources where camera_id = cast(:c as uuid) and stream_kind = 'MAIN'")
                .param("c", cam).query(Boolean.class).single()).as("trigger refreshed updated_at").isTrue();
    }

    // ------------------------------------------------------------------ health, history, sessions

    @Test
    void healthAndStatusHistoryFollowTheirCameraAndStayWithinTheirLimits() {
        String s = site("Health");
        String cam = camera(s, gateway(s, "gw-health", "10.100.50.1/32", randomKey(13)));
        db.sql("insert into liveview.camera_health (camera_id, state) values (cast(:c as uuid), 'READY')").param("c", cam).update();
        assertThatThrownBy(() -> db.sql("insert into liveview.camera_health (camera_id, state) values (cast(:c as uuid), 'READY')").param("c", cam).update())
                .hasMessageContaining("camera_health_pkey");
        assertThatThrownBy(() -> db.sql("update liveview.camera_health set consecutive_failures = -1 where camera_id = cast(:c as uuid)").param("c", cam).update())
                .hasMessageContaining("consecutive_failures");
        db.sql("insert into liveview.camera_status_events (camera_id, from_state, to_state, detail) values (cast(:c as uuid), 'READY', 'OFFLINE', 'no heartbeat')")
                .param("c", cam).update();
        assertThat(db.sql("select id from liveview.camera_status_events where camera_id = cast(:c as uuid)").param("c", cam).query(Long.class).single()).isPositive();

        db.sql("delete from liveview.cameras where id = cast(:c as uuid)").param("c", cam).update();
        assertThat(db.sql("select count(*) from liveview.camera_health where camera_id = cast(:c as uuid)").param("c", cam).query(Long.class).single()).isZero();
        assertThat(db.sql("select count(*) from liveview.camera_status_events where camera_id = cast(:c as uuid)").param("c", cam).query(Long.class).single()).isZero();
    }

    @Test
    void streamSessionsStoreOnlyAHashAndRejectNonsense() {
        String s = site("Sessions");
        String cam = camera(s, gateway(s, "gw-sessions", "10.100.60.1/32", randomKey(14)));
        String insert = """
                insert into liveview.stream_sessions (user_id, camera_id, project_id, quality, token_hash, issued_at, expires_at)
                values (cast(:u as uuid), cast(:c as uuid), cast(:p as uuid), 'SUB', decode(:h, 'hex'), now(), now() + cast(:ttl as interval))""";
        String hash = "ab".repeat(32);
        db.sql(insert).param("u", PROFILE).param("c", cam).param("p", PROJECT).param("h", hash).param("ttl", "5 minutes").update();

        assertThatThrownBy(() -> db.sql(insert).param("u", PROFILE).param("c", cam).param("p", PROJECT).param("h", hash).param("ttl", "5 minutes").update())
                .hasMessageContaining("stream_sessions_token_hash_key");
        assertThatThrownBy(() -> db.sql(insert).param("u", PROFILE).param("c", cam).param("p", PROJECT).param("h", "cd".repeat(31)).param("ttl", "5 minutes").update())
                .hasMessageContaining("token_hash");
        assertThatThrownBy(() -> db.sql(insert).param("u", PROFILE).param("c", cam).param("p", PROJECT).param("h", "ef".repeat(32)).param("ttl", "-1 minute").update())
                .hasMessageContaining("stream_sessions_check");

        assertThat(db.sql("select count(*) from liveview.stream_sessions where camera_id = cast(:c as uuid) and ended_at is null and revoked_at is null")
                .param("c", cam).query(Long.class).single()).isEqualTo(1L);
        db.sql("delete from liveview.cameras where id = cast(:c as uuid)").param("c", cam).update();
        assertThat(db.sql("select count(*) from liveview.stream_sessions where camera_id = cast(:c as uuid)").param("c", cam).query(Long.class).single()).isZero();
    }

    @Test
    void siteNamesAreUniqueIgnoringCase() {
        site("Unique Name Site");
        assertThatThrownBy(() -> site("UNIQUE name site")).hasMessageContaining("camera_sites_name_uq");
    }
}
