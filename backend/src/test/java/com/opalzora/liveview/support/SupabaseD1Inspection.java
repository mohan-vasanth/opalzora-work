package com.opalzora.liveview.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * LOCAL / MANUAL ONLY — lives in src/test, so it is never part of the production jar and never runs as
 * part of {@code mvnw verify} (it has a {@code main}, not a JUnit {@code @Test}).
 *
 * A strictly READ-ONLY connectivity and inspection check against a real (non-production) Supabase
 * Postgres project, run by hand:
 *
 *   SUPABASE_DB_URL=jdbc:postgresql://<host>:5432/postgres?sslmode=require \
 *   SUPABASE_DB_USER=postgres \
 *   SUPABASE_DB_PASSWORD=<password, never committed, never pasted into chat> \
 *   ./mvnw -q test-compile exec:java -Dexec.mainClass=com.opalzora.liveview.support.SupabaseD1Inspection \
 *     -Dexec.classpathScope=test
 *
 * (or run the class directly from an IDE with those three environment variables set).
 *
 * It opens exactly one connection, sets the session to {@code READ ONLY}, and runs only the
 * read-only queries from docs/supabase-deployment-readiness.md §3.2 (Q1-Q11, D1 inspection). It never
 * issues INSERT/UPDATE/DELETE/CREATE/ALTER/DROP, never applies a migration, and never creates a role.
 * The connection string, username and password are read only from environment variables and are never
 * printed; only query results are printed, and Q5/Q11 deliberately return counts only (no emails, ids,
 * or personal data). Review the printed output before sharing it, per §3.1 of the readiness doc.
 */
public final class SupabaseD1Inspection {

    private SupabaseD1Inspection() {}

    private static final Map<String, String> QUERIES = new LinkedHashMap<>();

    static {
        QUERIES.put("Q1 existing tables outside system schemas", """
                select table_schema, table_name from information_schema.tables
                where table_schema not in ('pg_catalog','information_schema') and table_schema not like 'pg\\_%'
                  and table_schema not in ('auth','storage','realtime','supabase_functions','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','cron')
                order by 1, 2""");
        QUERIES.put("Q2a RLS status on app schemas", """
                select schemaname, tablename, rowsecurity from pg_tables where schemaname in ('public','liveview') order by 1,2""");
        QUERIES.put("Q2b policies on app/storage schemas", """
                select schemaname, tablename, policyname, permissive, cmd, roles, qual, with_check from pg_policies
                where schemaname in ('public','liveview','storage') order by 1,2,3""");
        QUERIES.put("Q3 custom enum types", """
                select n.nspname as schema, t.typname as type from pg_type t join pg_namespace n on n.oid = t.typnamespace
                where n.nspname in ('public','liveview') and t.typtype = 'e'""");
        QUERIES.put("Q4 storage buckets", """
                select id, public, file_size_limit, allowed_mime_types from storage.buckets""");
        QUERIES.put("Q5a auth users (COUNT ONLY)", "select count(*) as auth_users from auth.users");
        QUERIES.put("Q5b extensions", "select extname, extversion from pg_extension order by 1");
        QUERIES.put("Q6a schema 'liveview' must not exist", """
                select nspname, nspowner::regrole from pg_namespace where nspname = 'liveview'""");
        QUERIES.put("Q6b roles (role 'liveview_app' must not exist)", """
                select rolname, rolcanlogin, rolsuper, rolbypassrls, rolinherit, rolconnlimit from pg_roles
                where rolname !~ '^pg_' order by 1""");
        QUERIES.put("Q7a PUBLIC/browser-role namespace ACLs", """
                select nspname, nspacl from pg_namespace where nspname in ('public','storage','auth','extensions') order by 1""");
        QUERIES.put("Q7b default ACLs", "select defaclnamespace::regnamespace, defaclrole::regrole, defaclobjtype, defaclacl from pg_default_acl");
        QUERIES.put("Q7c functions executable by PUBLIC", """
                select n.nspname, count(*) as functions_executable_by_public from pg_proc p join pg_namespace n on n.oid = p.pronamespace
                where n.nspname in ('public','extensions') and (p.proacl is null or exists (select 1 from aclexplode(p.proacl) a where a.grantee = 0 and a.privilege_type = 'EXECUTE')) group by 1""");
        QUERIES.put("Q7d table grants to PUBLIC/anon/authenticated", """
                select grantee, table_schema, count(*) from information_schema.role_table_grants
                where grantee in ('PUBLIC','anon','authenticated') and table_schema not in ('information_schema','pg_catalog') group by 1,2 order by 2,1""");
        QUERIES.put("Q8 storage policies in full", """
                select policyname, permissive, roles, cmd, qual, with_check from pg_policies where schemaname = 'storage' order by tablename, policyname""");
        QUERIES.put("Q9a event triggers", "select evtname, evtevent, evtfoid::regproc from pg_event_trigger");
        QUERIES.put("Q9b publications", "select pubname, puballtables from pg_publication");
        QUERIES.put("Q9c publication tables", "select schemaname, tablename from pg_publication_tables");
        QUERIES.put("Q9d webhook-shaped triggers", """
                select count(*) as database_webhook_triggers from pg_trigger t join pg_proc p on p.oid = t.tgfoid where p.proname = 'http_request'""");
        QUERIES.put("Q10a version", "select version()");
        QUERIES.put("Q10b max_connections", "show max_connections");
        QUERIES.put("Q10c ssl", "show ssl");
        QUERIES.put("Q10d timezone", "show timezone");
        QUERIES.put("Q10e statement_timeout", "show statement_timeout");
        QUERIES.put("Q10f active connections", "select count(*) as active_connections from pg_stat_activity");
        QUERIES.put("Q10g database size", "select pg_size_pretty(pg_database_size(current_database())) as database_size");
        QUERIES.put("Q11 sign-in provider counts (COUNTS ONLY)", """
                select coalesce(raw_app_meta_data->>'provider','(none)') as provider, count(*) from auth.users group by 1""");
    }

    public static void main(String[] args) throws SQLException {
        String url = require("SUPABASE_DB_URL");
        String user = require("SUPABASE_DB_USER");
        String password = require("SUPABASE_DB_PASSWORD");

        System.out.println("Connecting read-only (connection details are not printed)...");
        try (Connection c = DriverManager.getConnection(url, user, password)) {
            c.setReadOnly(true);
            c.setAutoCommit(false); // every statement below runs inside one READ ONLY transaction, rolled back at the end
            try (Statement setRo = c.createStatement()) {
                setRo.execute("set transaction read only");
            }
            for (Map.Entry<String, String> q : QUERIES.entrySet()) {
                System.out.println();
                System.out.println("== " + q.getKey() + " ==");
                try (Statement st = c.createStatement(); ResultSet rs = st.executeQuery(q.getValue())) {
                    printResultSet(rs);
                } catch (SQLException e) {
                    System.out.println("  (skipped: " + e.getMessage() + ")");
                }
            }
            c.rollback(); // belt-and-braces: nothing here should ever write, and nothing is committed either way
        }
        System.out.println();
        System.out.println("Done. Review this output against docs/supabase-deployment-readiness.md §3.4 (stop conditions)");
        System.out.println("before sharing it or approving anything further.");
    }

    private static void printResultSet(ResultSet rs) throws SQLException {
        ResultSetMetaData md = rs.getMetaData();
        int cols = md.getColumnCount();
        int rows = 0;
        while (rs.next()) {
            rows++;
            StringBuilder line = new StringBuilder("  ");
            for (int i = 1; i <= cols; i++) {
                if (i > 1) line.append(" | ");
                line.append(md.getColumnLabel(i)).append('=').append(rs.getString(i));
            }
            System.out.println(line);
        }
        if (rows == 0) System.out.println("  (no rows)");
    }

    private static String require(String envVar) {
        String v = System.getenv(envVar);
        if (v == null || v.isBlank()) {
            throw new IllegalStateException("Set " + envVar + " as an environment variable before running this check (never pass it on the command line or commit it).");
        }
        return v;
    }
}
