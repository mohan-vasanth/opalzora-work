# Supabase deployment readiness: migrations, R6 review, D1 inspection, project decision, `liveview_app` role

Status of this document: **planning only.** Nothing described here has been run against any Supabase project. No migration has been applied, no role created,
no Supabase setting changed, no secret handled. The only database that has ever received these files is the throwaway PostgreSQL started by the test suite.

Evidence labels used throughout: **VERIFIED (run)** = executed on the throwaway local PostgreSQL in this task; **VERIFIED (code)** = read in the repository;
**UNVERIFIED** = depends on the real Supabase platform and cannot be known until the D1 inspection or a rehearsal on a non-production project.

---

## 1. Current status of migrations 1–3

| # | File (in `supabase/migrations/`) | Creates | Applied to Supabase | Applied locally (throwaway PG) | SHA-256 of the file as it is today |
|---|---|---|---|---|---|
| 1 | `20261202120000_liveview_schema.sql` | schema `liveview`, 4 enum types, 16 tables, 2 functions, triggers, indexes | **No** | every backend test run | `d728556b042ac72d24d3189b69071a3e0e5cd4913fb9e6ef3c15aaf2e0fd4abe` |
| 2 | `20261202120100_liveview_security.sql` | revokes, grants to `liveview_app`, RLS + one policy per table, 3 private storage buckets | **No** | every backend test run | `e55433a5dd0a04cdb55c4decfc1e66fc7ccddfd6d73fc0c9f2bb3e601deb7753` |
| 3 | `20261203120000_liveview_cctv.sql` | 6 enum types, 5 tables (sites, gateways, camera health, status events, stream sessions), columns on `cameras` and `camera_sources`, its own grants and RLS | **No** | every backend test run (`CctvMigrationTest`, 9 tests) | `76671d79f680341a5f964434bf6f984fd6debffd60d513e7f21db4d33efd6de4` |

Facts (VERIFIED, code and run):
- All three files are committed in git and **unmodified** in the working tree; only `supabase/README.md` has uncommitted edits. Line endings are LF.
- After all three, the local database has **21 tables, all with row level security and a policy**; no table is reachable by `anon`, `authenticated` or `PUBLIC` (0 grants).
- Each file is one `begin … commit` transaction. None can be run twice (types and tables already exist, so a second run fails; it does not corrupt).
- Migration 3 checks that `liveview.cameras`, `liveview.camera_sources` and the role `liveview_app` exist. It does **not** check that migration 2 ran (R6-09 below).
- Migration 1 needs Supabase's `auth.users`; migration 2 needs `storage.buckets` and the role; no file needs an extension.
- Nothing applies them automatically: `spring.sql.init.mode: never`, no migration tool, no CI job. The Supabase CLI would push all three files, so it must not be used against a real project (README warns).
- The backend suite (455 tests, 0 failures) includes the migration tests; it runs against the **stub** `backend/src/test/resources/db/supabase-stub.sql`, which is only a minimal imitation of Supabase (no `storage.objects`, no Supabase default grants, no event triggers).

**Pin for approval.** Any approval must name the three files **and these hashes**. If R6 edits files 1 or 2 the hashes change and the approval must be renewed (section 6).

---

## 2. R6 migration-hardening review (migrations 1 and 2, with migration 3 where it matters)

R6 was planned in `docs/phase-3-remediation-plan.md` (F-03, F-10, F-14) and is **not done**. This is its completion as a review: findings, evidence, and the exact change list for approval.
Nothing in the migration files has been edited.

### 2.1 Findings

| ID | Sev. | Finding | Evidence |
|---|---|---|---|
| **R6-01** | Medium | `create schema if not exists liveview` (migration 1, line 21) silently builds inside an existing schema, possibly owned by something else. The later `create type` statements fail only if the same names exist; other objects could mix in. | VERIFIED (run): the statement succeeds on an existing schema; `create type` then fails with "already exists". |
| **R6-02** | Medium | Buckets use `insert … on conflict (id) do nothing` (migration 2, line 67). An existing **public** `project-photos` bucket stays public. | VERIFIED (run): a pre-existing public bucket was still `public = true` after the insert. |
| **R6-03** | Medium | No protection against a permissive policy on `storage.objects` that already exists (for example `to authenticated using (true)`): any signed-in Supabase user holding the publishable key could list or write those buckets. | VERIFIED (run, mechanism): with a permissive policy, `authenticated` listed rows of `project-photos` and inserted into it. A **restrictive** policy excluding the three buckets removed both, left other buckets working, and did not affect the owner/service path. UNVERIFIED: that Supabase allows creating policies on `storage.objects` from the SQL editor with the role used, and the exact table shape in the project's version. |
| **R6-04** | Low | The audit log is append-only only for the application role. The table owner can `TRUNCATE` (row triggers do not fire) or disable the trigger; the application role can store any `created_at`. | VERIFIED (run): app role UPDATE, DELETE, TRUNCATE all refused; owner UPDATE refused by the trigger; **owner TRUNCATE succeeded (0 rows left); owner could disable the trigger; app role stored `created_at = 2001-01-01`**. |
| **R6-05** | Info | `app_settings` has `updated_at` but no touch trigger; migration 1's header says every such table has one. (`camera_sources` was fixed in migration 3.) | VERIFIED (run): `app_settings` is the only table with `updated_at` and no trigger. |
| **R6-06** | Low | `liveview_app` inherits whatever PUBLIC is granted in the real database (F-14). | VERIFIED (run, stub): it has `USAGE` on `public`, no `CREATE`, and cannot read `auth` or `storage`. UNVERIFIED on Supabase: needs D1 (PUBLIC grants, default ACLs, functions executable by PUBLIC). |
| **R6-07** | Medium | The role is created out of band (README step 1) and the file only checks it exists. Nothing pins its attributes or limits. | VERIFIED (run): the test role has no connection limit and no per-role settings (`statement_timeout`, `idle_in_transaction_session_timeout`, `lock_timeout`, `search_path` all unset); `noinherit` is set. See section 5. |
| **R6-08** | Low | The role's password is typed into a SQL statement, which can be kept in the dashboard's SQL history and statement logs. | VERIFIED (code): README step 1. UNVERIFIED: what the project retains. |
| **R6-09** | Low | Migration 3 does not verify migration 2 ran. Applied without migration 2, its own five tables would be protected (it does its own revokes, grants and RLS) but the 16 earlier tables would have no grants and no RLS policy: the application would fail to start working rather than leak, yet the database would be in a state nobody approved. | VERIFIED (code). |
| **R6-10** | Info | Grants are "all tables at apply time" and there are deliberately **no default privileges** in `liveview` (0 configured locally). Any future migration must revoke and grant explicitly and enable RLS, as migration 3 does. This matters more on the real platform: Supabase may define its own default ACLs that grant new tables to `anon`/`authenticated`/`service_role` automatically; the explicit revokes after each `create table` are what neutralise that. | VERIFIED (run, local). UNVERIFIED on Supabase: D1 Q7 (`pg_default_acl`). |
| **R6-11** | Low | Personal data without retention: `audit_logs.ip_address`, `stream_sessions.ip`, `stream_sessions.user_agent` (and the typed email in `LOGIN_FAILED` details). No purge exists, and the append-only trigger blocks a normal `DELETE`. | VERIFIED (run, code). |
| **R6-12** | Low | The Data API (PostgREST) must not expose the `liveview` schema. Even if it did, `anon`/`authenticated` have no grants and RLS has no policy for them. | VERIFIED (run): 0 grants to `anon`, `authenticated`, `PUBLIC`. UNVERIFIED: the project's "Exposed schemas" setting (D1). |
| **R6-13** | Info | Migrations are applied by hand, so Supabase's own migration history does not record them. | VERIFIED (code). Keep an operations record (versions, hashes, who, when). |
| **R6-14** | Info | Deleting a Supabase auth user who owns data fails (`projects.customer_id … on delete restrict`); deleting an auth user with no projects cascades the profile. | VERIFIED (code). Operations runbook item. |
| **R6-15** | Info | `begin; … commit;` inside Supabase's SQL editor: if a statement fails the session is left in an aborted transaction until rolled back. | UNVERIFIED. Rehearse on a non-production project and add "run `rollback;`" to the runbook. |

Sound as written (VERIFIED, run and code): RLS and a backend-only policy on every table; `anon`/`authenticated` hold nothing; functions pin `search_path = ''` and are not executable by PUBLIC;
no table is owned by an application role; `liveview_app` cannot create objects in `liveview` or `public`; the three buckets are inserted private; audit rows are refused for UPDATE/DELETE/TRUNCATE for the app role;
data constraints (hours, dates, sizes, types) are enforced in the schema.

### 2.2 Exact change list for approval (nothing applied; each item needs the approval named in section 6)

| Change | File | Fixes | Test to add (local, throwaway database) |
|---|---|---|---|
| a. `create schema liveview;` without `if not exists`, preceded by a `do $$` pre-flight that raises if schema `liveview`, any `liveview.*` type, or a role named `liveview_app` with unexpected attributes already exists | migration 1 | R6-01 | applying to a database that already has the schema fails and changes nothing |
| b. Before the bucket insert, raise if any of the three ids exists; remove `on conflict do nothing` | migration 2 | R6-02 | applying with a public `project-photos` bucket fails and leaves it untouched |
| c. Add a **restrictive** policy on `storage.objects` for `anon` and `authenticated` excluding the three buckets, named `liveview_private_buckets` | migration 2 | R6-03 | the stub gets a minimal `storage.objects` with RLS; with a permissive policy present, the restrictive one blocks list and insert for the three buckets and leaves others; policy exists |
| d. `BEFORE TRUNCATE … FOR EACH STATEMENT` trigger that raises; `BEFORE INSERT` trigger that forces `created_at = now()` | migration 1 | R6-04 | owner TRUNCATE refused; inserted `created_at` overridden. Document that the owner can still drop triggers: real immutability needs export of the log to external storage. |
| e. `app_settings` touch trigger; correct the header comment | migration 1 | R6-05 | trigger present for every table with `updated_at` |
| f. Pre-flight in migration 2 that `liveview.profiles` exists and the role `liveview_app` has the attributes in section 5 (not superuser, not bypass RLS, no memberships); and in **migration 3** a pre-flight that `liveview.profiles` has row level security on and the policy `profiles_backend_only` exists | migrations 2, 3 | R6-07 (check), R6-09 | migration 3 on a database without migration 2 fails with a clear message |
| g. README: Data API setting, role creation procedure (section 5), retention decision, operations record, rollback | `supabase/README.md` | R6-06, 08, 11, 12, 13, 15 | none |
| h. `.env.example`: `sslmode=verify-full` and the Supabase CA note (F-15 / R12) | `backend/.env.example` | transport | none |

**Scope warning (decision C-1 in `docs/cctv-owner-decisions.md`).** The Phase 4 reports proposed three further schema additions to be approved "together with R6": a project description, a report archive and an inspection-history table, and asked which project status means "deactivated" (`docs/phase-4-report.md` section 10, `docs/phase-4g-report.md` section 11). If any is approved they join this same R6 batch, change the file hashes and the migration test set, and must be decided **before** R6 is implemented, not after. None of them is in the migrations today.

Not changed by R6 and why: default privileges stay absent (deliberate, R6-10); retention (R6-11) needs a decision and a purge design that respects the append-only rule (for example a `SECURITY DEFINER` purge function owned by a separate role, or time partitions), which is a separate approval; PUBLIC revocations (R6-06) wait for D1 because they affect every user of a shared database.

After approved edits: re-run `mvnw verify` (includes `CctvMigrationTest` and `DatabaseSecurityTest` plus the new tests), recompute the three SHA-256 values, and have the exact files approved again by name and hash.

---

## 3. D1 read-only inspection of the Supabase project

Purpose: prove what already exists in the target project before anything is applied, and decide the section 4 question with facts. **Read-only** throughout; nothing here creates, alters or deletes.

### 3.1 Rules
- Run by an **owner or administrator of the Supabase project**, in the SQL editor or dashboard. No credentials are sent to anyone; only the **outputs** are shared.
- Outputs contain **no personal data**: counts only for users (no emails, ids or metadata), no keys, no JWTs, no connection strings. Redact anything unexpected before sharing.
- Record for every output: project reference (not the keys), date and time, who ran it, Supabase Postgres version, and a screenshot or saved text file kept with the deployment record.
- Run it **twice if the project is shared**: once now, once immediately before applying (the state can change between).

### 3.2 SQL (all `select`/`show`; the first five are the original §7.1 of the Phase 1 plan)

```sql
-- Q1 existing tables outside system schemas
select table_schema, table_name from information_schema.tables
where table_schema not in ('pg_catalog','information_schema') and table_schema not like 'pg\_%'
  and table_schema not in ('auth','storage','realtime','supabase_functions','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','cron')
order by 1, 2;
-- Q2 RLS status and every policy on app schemas
select schemaname, tablename, rowsecurity from pg_tables where schemaname in ('public','liveview') order by 1,2;
select schemaname, tablename, policyname, permissive, cmd, roles, qual, with_check from pg_policies where schemaname in ('public','liveview','storage') order by 1,2,3;
-- Q3 custom enum types
select n.nspname as schema, t.typname as type from pg_type t join pg_namespace n on n.oid = t.typnamespace where n.nspname in ('public','liveview') and t.typtype = 'e';
-- Q4 storage buckets
select id, public, file_size_limit, allowed_mime_types from storage.buckets;
-- Q5 auth users (COUNT ONLY) and extensions
select count(*) as auth_users from auth.users;
select extname, extversion from pg_extension order by 1;

-- Q6 the schema we are about to create must not exist; the role must not exist
select nspname, nspowner::regrole from pg_namespace where nspname = 'liveview';
select rolname, rolcanlogin, rolsuper, rolbypassrls, rolinherit, rolconnlimit from pg_roles where rolname !~ '^pg_' order by 1;
-- Q7 what PUBLIC and the browser roles hold (F-14)
select nspname, nspacl from pg_namespace where nspname in ('public','storage','auth','extensions') order by 1;
select defaclnamespace::regnamespace, defaclrole::regrole, defaclobjtype, defaclacl from pg_default_acl;
select n.nspname, count(*) as functions_executable_by_public from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname in ('public','extensions') and (p.proacl is null or exists (select 1 from aclexplode(p.proacl) a where a.grantee = 0 and a.privilege_type = 'EXECUTE')) group by 1;
select grantee, table_schema, count(*) from information_schema.role_table_grants where grantee in ('PUBLIC','anon','authenticated') and table_schema not in ('information_schema','pg_catalog') group by 1,2 order by 2,1;
-- Q8 storage policies in full (R6-03)
select policyname, permissive, roles, cmd, qual, with_check from pg_policies where schemaname = 'storage' order by tablename, policyname;
-- Q9 things that could change behaviour behind our back
select evtname, evtevent, evtfoid::regproc from pg_event_trigger;
select pubname, puballtables from pg_publication;
select schemaname, tablename from pg_publication_tables;
select count(*) as database_webhook_triggers from pg_trigger t join pg_proc p on p.oid = t.tgfoid where p.proname = 'http_request';
-- Q10 capacity and transport
select version();
show max_connections; show ssl; show timezone; show statement_timeout;
select count(*) as active_connections from pg_stat_activity;
select pg_size_pretty(pg_database_size(current_database())) as database_size;
-- Q11 how existing users sign in (COUNTS ONLY)
select coalesce(raw_app_meta_data->>'provider','(none)') as provider, count(*) from auth.users group by 1;
```

### 3.3 Dashboard items (no SQL; record each as a screenshot or a typed value)
| Area | Record | Needed for |
|---|---|---|
| Project settings → Data API | on or off; **exposed schemas** (must not contain `liveview`); extra search path; max rows | R6-12 |
| Authentication → sign-in/providers | email sign-up **disabled**; email confirmation setting; other providers enabled | F-04; admin-created accounts only |
| Authentication → JWT signing keys | new asymmetric keys in use, or legacy secret; key ids | `SUPABASE_JWT_VERIFICATION=JWKS` |
| Authentication → rate limits | sign-in, token refresh, sign-up, per-IP limits | R7 (F-02: one backend IP carries all customers) |
| Authentication → sessions, password rules, MFA, SMTP | session timebox/inactivity, minimum password length (backend rule is 10), custom SMTP or not, redirect URLs | consistency with the backend; D2 |
| Database → network restrictions | on/off and allowed addresses | limit the database to the backend host |
| Database → SSL enforcement and the CA certificate | enforced yes/no; where the CA download is | `sslmode=verify-full` (R12/F-15) |
| Database → connection pooling | pooler mode (session/transaction), pool size, direct IPv4/IPv6 availability | the backend connection string and `LIVEVIEW_DB_POOL_SIZE` |
| Database → backups / point-in-time recovery | plan, retention, last backup time | rollback plan |
| Storage | buckets, global size limit, policies list | R6-02, R6-03 |
| Settings → API keys | new key format (publishable/secret) available; legacy keys disabled or not | `SUPABASE_PUBLISHABLE_KEY` / `SUPABASE_SECRET_KEY` |
| Organization → members | who has access, roles, whether two-factor is required for them | who can change Auth settings, run SQL, see keys |
| Integrations and Edge Functions | any database webhooks, functions, cron | surprises in a shared project |
| Plan and region | plan tier, region, compute size | latency, connection limits, PITR |

### 3.4 Stop conditions (do not proceed to applying anything)
1. Schema `liveview` exists (Q6) or any `liveview.*` type exists (Q3), or role `liveview_app` already exists.
2. Any of the three bucket ids exists (Q4).
3. A permissive policy on `storage.objects`/`storage.buckets` for `anon`/`authenticated`/`public` (Q8) that R6-03 would not neutralise, or policies that make buckets listable.
4. The Data API exposes `liveview`, or e-mail sign-up is enabled and the project must stay admin-created only.
5. Any role with `BYPASSRLS` or superuser that is not a Supabase-managed role, or an unexplained login role (Q6).
6. The project is shared with other applications' data or users and decision B in section 4 has not been taken with conditions.
7. Network restrictions or SSL enforcement cannot be set to what section 5 needs.

### 3.5 Evidence package (what the approvers receive)
A folder (kept with the deployment record, not in git if it contains project identifiers) holding: the Q1–Q11 outputs with date, time, operator and Postgres version; the dashboard table above completed; a one-page summary stating for each stop condition "not present" or "present, handled by …"; and a statement of whether the project is dedicated or shared.

---

## 4. Dedicated versus shared Supabase project (decision R8 / F-04 / F-14)

Why it matters (VERIFIED, code): the customer's `lv_at` cookie is an ordinary Supabase `authenticated` token for the **whole project**, readable in the customer's own browser tools; deactivation is enforced only by this backend; Auth settings (sign-ups, token lifetime, rate limits) are project-wide; the password change calls `signOut(OTHERS)`, which would also sign the user out of any other application in the same project.

| | **A. Dedicated Supabase project** (recommended) | **B. Shared project, own schema** (current design) | C. Self-hosted Postgres/Auth/Storage |
|---|---|---|---|
| Blast radius of a leaked customer token | only this application | other applications' `authenticated` policies apply to Live View customers, and the reverse | only this application |
| Auth settings and limits | own sign-up switch, token lifetime, rate limits, SMTP; the shared per-IP limit (F-02) affects only this app | shared with the other app; changing them for one affects both | full control, but you operate it |
| PUBLIC and default grants, storage policies | clean slate, verified by D1 | inherited from the existing project; R6-03 and R6-06 must neutralise them | clean slate |
| Dashboard access | only the people who should see Live View data and the secret key | everyone with access to the other app can also reach this data | host access only |
| Backups, restore, PITR | independent: restore without touching another app | one restore affects both; PITR window shared | you build and test them |
| Migrations | no interaction | must be audited against the other app's objects each time (D1 twice) | none |
| Operational cost | an additional project on a paid plan (check current pricing; backups/PITR need the paid tier) | none extra | servers, patching, on-call, security updates |
| Connection limits and pooler | own compute and connection budget | competes with the other app | own |
| Time to first deployment | short | short if D1 is clean; long if it is not | longest |
| Residual risks | normal Supabase platform risks | F-04, F-14, R6-03 all stay live; extra approval of the other app's owner needed | everything above is on you |

**Recommendation: A**, with a **second dedicated project for rehearsal (staging)** so the UNVERIFIED items in section 2 and the R7 sign-out/limits behaviour can be tested before production.

If B is chosen anyway, minimum conditions (all must be recorded as accepted): D1 run twice; the other application's RLS and storage policies audited by its owner; R6 changes a, b, c done; deactivating a customer also bans them in Supabase Auth (already attempted by the backend; verify the result flag); the password-change `signOut(OTHERS)` consequence accepted; the other application's owner signs off on shared Auth settings; no one else gets dashboard access to this data.

Decision record to fill: chosen option, date, decided by, conditions accepted, staging project reference, plan tier, region.

---

## 5. Requirements for creating the `liveview_app` database role

The role must exist **before** migrations 2 and 3 (they check for it). Creating it is a Supabase change: it needs its own approval and happens only after D1.

### 5.1 Required attributes
| Attribute | Required value | Why |
|---|---|---|
| Login | yes | the backend connects with it |
| Superuser, create database, create role, replication, bypass RLS | **all no** | RLS is the control; the role must never bypass it |
| Inherit | **no** (`noinherit`) | it must not pick up privileges from any group role |
| Member of other roles | none (in particular not `anon`, `authenticated`, `service_role`, `postgres`, `supabase_admin`) | VERIFY after creation |
| Connection limit | a small number above the pool size (the pool is `LIVEVIEW_DB_POOL_SIZE`, default 5): propose 10 | stops runaway connections; one backend replica only |
| `statement_timeout` | propose 15 s (admin reports may need more: decide after measurement) | stops runaway queries |
| `idle_in_transaction_session_timeout` | propose 30 s | frees locks if the app stalls |
| `lock_timeout` | propose 5 s | avoids waiting forever on locks |
| `search_path` | `liveview` only (the code uses qualified names) | no accidental objects from other schemas |
| Password | generated by a password manager (at least 32 random characters), stored **only** in the secret store as `LIVEVIEW_DB_PASSWORD`; never in chat, git, tickets or the SQL history | the credential |
| Privileges | exactly what migration 2 and 3 grant: usage on schema `liveview`; select/insert/update/delete on its tables (no update/delete/truncate on `audit_logs`; no truncate anywhere); usage/select on sequences | least privilege (VERIFIED, run) |

Template, **without a secret**, to be run only after approval (placeholders in angle brackets):

```sql
create role liveview_app login nosuperuser nocreatedb nocreaterole noreplication nobypassrls noinherit connection limit 10 password '<from the secret store>';
alter role liveview_app set statement_timeout = '15s';
alter role liveview_app set idle_in_transaction_session_timeout = '30s';
alter role liveview_app set lock_timeout = '5s';
alter role liveview_app set search_path = liveview;
```

### 5.2 How to create it without leaking the password
Preferred: the dashboard's **Database → Roles** page (or equivalent) if it offers attributes and password entry; otherwise the SQL editor, after which the query is **deleted from the SQL history** and the password is treated as exposed if the project logs statements (then rotate it by `alter role … password` using the same precautions). A person other than the operator must be unable to see the password. UNVERIFIED: which of these the project offers; rehearse on the staging project.

### 5.3 Verification after creation (read-only; send outputs, not secrets)
```sql
select rolname, rolsuper, rolcreatedb, rolcreaterole, rolreplication, rolbypassrls, rolinherit, rolconnlimit, rolcanlogin from pg_roles where rolname = 'liveview_app';
select r.rolname as member_of from pg_auth_members m join pg_roles r on r.oid = m.roleid join pg_roles u on u.oid = m.member where u.rolname = 'liveview_app';  -- expect no rows
select setconfig from pg_db_role_setting s join pg_roles r on r.oid = s.setrole where r.rolname = 'liveview_app';
```
After migrations: the Step 5 checks of `supabase/README.md`, plus connecting **as `liveview_app`** from the backend host and confirming it can read/write `liveview` tables and **cannot** read `auth.users`, create objects, or update/delete/truncate `audit_logs` (the local `DatabaseSecurityTest` shows the expected answers).

### 5.4 Connection requirements
- Direct connection or the session-mode pooler (port 5432). With the pooler the user name is `liveview_app.<project-ref>`; **UNVERIFIED** that Supavisor accepts a custom login role on this project: confirm at first connection, direct connection is the fallback. If the host has no IPv6 route to the direct host, the pooler or the IPv4 add-on is needed.
- The transaction-mode pooler (port 6543) is **not** assumed to work: JDBC prepared statements need `prepareThreshold=0` there; test before use.
- `sslmode=verify-full` with Supabase's CA certificate in the backend image or secret mount (R12/F-15), not `require`.
- Network restrictions on the project allow only the backend host's egress address (if the project supports them on the plan).

### 5.5 Rotation and removal
Rotate by `alter role … password` (same precautions), update the secret store, restart the single backend, confirm login works, confirm the old value fails. Removal order (only before real data exists, see README rollback): drop schema, delete the three buckets, drop the role.

---

## 6. Order of work, dependencies and approvals

| Step | What | Needs | Approver |
|---|---|---|---|
| 1 | **Decision R8** (dedicated or shared) and staging project | section 4 | project owner |
| 2 | **D1** on the target project (and on staging) | operator with project access; section 3 | project owner provides outputs; reviewer signs off |
| 3 | **R6 edit approval** for migrations 1–2 (and the migration 3 pre-flight) | section 2.2; D1 results | project owner |
| 4 | Implement R6, add tests, `mvnw verify`, recompute hashes | approved R6 | review |
| 5 | **Rehearsal on staging**: create role (section 5), apply 1–3 one at a time with checks, first admin, backend against staging, R7 checks, rollback drill | staging project, secret store | project owner approves each action |
| 6 | **Per-file approval** for production: "files 1, 2, 3 with hashes …", one approval each | rehearsal evidence | project owner |
| 7 | Create role in production; apply 1, check, 2, check, 3, check; first admin; Auth settings | steps 1–6 | project owner present |
| 8 | Operations record entry (versions, hashes, operator, time, outputs) | — | operator |

Other dependencies recorded elsewhere: the Phase 3 plan lists **R7–R12 as "before production"** and, at this commit, R7 (Supabase Auth limits and app-wide caps; needs the staging project and a small backend change), R9 (rate limiter robustness), R10 (sign-out failure message; needs UI approval), R11 (optional) and R12 (`sslmode=verify-full`, documentation corrections) are all **not done** (R1–R5 are). They are separate approvals and belong before gate G2 in `docs/cctv-deployment-plan.md`. Also: the retention decision (R6-11) and `docs/cctv-deployment-plan.md` for everything after the database.

## 7. Remaining risks and blockers (database side)
1. D1 has not been run: F-03, F-04, F-14 stay unresolved; R6-03 is only mechanism-verified.
2. R6 not implemented; migrations 1 and 2 as they stand must not be applied to a shared project.
3. R8 undecided; role procedure and Supavisor/custom-role behaviour unverified.
4. Supabase-specific behaviour unverified until a non-production project is used: policy creation on `storage.objects`, bucket table columns, SQL-editor transaction behaviour, sign-out semantics, Auth rate limits.
5. No retention policy or purge design for audit/stream personal data.
6. Backups: the plan tier and PITR availability are unknown; the rollback in the README is valid only before real data exists.
