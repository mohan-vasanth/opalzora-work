# Supabase database changes — review and apply guide

**Status: NOT APPLIED.** Nothing in this folder has been run against your Supabase project. The files are tested only against a throwaway local PostgreSQL 17 on the developer machine.

**All three files are applied by hand, in the SQL Editor, only after approval.** Nothing applies them automatically: the application never creates or changes database objects (`spring.sql.init.mode: never`), and there is no migration tool, CI job or deploy step that reads this folder. Only the local test database and `CctvMigrationTest` read it, and they use a throwaway PostgreSQL. Do **not** run `supabase db push` or any other Supabase CLI command against a real project: the folder and file names follow the CLI's convention, so it would push all three files.

## Order and dependencies

| # | File | Needs first | What it does |
|---|---|---|---|
| 1 | `migrations/20261202120000_liveview_schema.sql` | Supabase's `auth.users` table | Creates the `liveview` schema with 16 tables, constraints, indexes and triggers (append-only audit log, `updated_at`, the `touch_updated_at()` function). Touches nothing outside `liveview`. |
| 2 | `migrations/20261202120100_liveview_security.sql` | File 1; the `liveview_app` role (Step 1); Supabase's `storage.buckets` | Revokes everything in `liveview` from `public`, `anon` and `authenticated`. Grants least privilege to `liveview_app` (no UPDATE/DELETE on the audit log). Enables RLS on every table with a backend-only policy. Creates three **private** storage buckets. |
| 3 | `migrations/20261203120000_liveview_cctv.sql` | Files 1 and 2; the `liveview_app` role | Adds the multi-site CCTV tables (sites, gateways, camera health and status history, stream sessions), links cameras to a site and a gateway, and allows two stored sources per camera (SUB and MAIN). Does its own grants and RLS for its new tables. Changes only the `cameras` and `camera_sources` tables of the earlier files, and only by adding columns and keys. |

The file names sort in this order, so "run them in name order" is correct. Each file runs in **one transaction**: either all of it applies or none of it does. None of them can be run twice (a second run fails cleanly, because the types and tables already exist). File 3 checks that the `liveview.cameras` and `camera_sources` tables and the `liveview_app` role exist, but it does **not** check that file 2 ran, so never apply 3 without 2.

**Deploying with file 3:** file 3 only adds things, so it is safe to apply before the backend release that uses it, and the earlier backend keeps working after it. The reverse is not true: a backend that includes the CCTV admin screens, started against a database **without** file 3, still starts and serves customers, but the admin camera, site and gateway endpoints fail because their tables are missing. Apply file 3 first.

## Before applying anything to a shared Supabase project

Every item below is required. The local tests do not replace any of them.

1. **D1: read-only inspection of the existing project** (docs/phase-1-rca-and-plan.md §7.1), compared with these files:
   - a `liveview` schema or the enum types already exist → stop and review (file 1 uses `create schema if not exists`, so it would reuse an existing schema silently);
   - buckets with the same ids already exist → the insert is skipped, so check they are private;
   - a role named `liveview_app` already exists → check it.
2. **R6: hardening of files 1 and 2** (docs/phase-3-remediation-plan.md). It needs its own approval to edit those files and is **not done yet**: fail if the schema or a bucket already exists, and add a restrictive `storage.objects` policy so an existing permissive policy cannot expose project photos. After any R6 edit, re-run `./mvnw verify` (it includes `CctvMigrationTest`, which applies all three files).
3. **R8: decide between a dedicated and a shared Supabase project.** A dedicated project is recommended.
4. **Create the `liveview_app` role** (Step 1) with a strong password kept only in the secret store.
5. **Set the Supabase Auth options** (Step 3) and **create the first admin** (Step 4).
6. **Explicit approval of the exact three files**, by name, from the project owner. Approval of one file is not approval of the others.
7. **Camera encryption key:** file 3 stores camera credentials only as ciphertext, produced by the backend with `LIVEVIEW_CAMERA_KEY_V1` (a 32-byte base64 key kept only in the secret store; see `backend/.env.example`). Set it before cameras are managed in production. It is never part of any SQL file.

**Changes compared with the Phase 1 proposal (§7.2):**
- `profiles.email` is plain text with a lower-case check and a unique index (no `citext` extension needed).
- New `profiles.tokens_valid_after` and `profiles.tokens_valid_session_id`: after a password change, older tokens stop working immediately.
- New `revoked_sessions` table: sign-out takes effect immediately instead of when the token expires.

## Step 1: create the backend role (once, in the SQL Editor)

```sql
-- Use a long random password from your password manager; store it only as a Coolify secret.
create role liveview_app login password '<long-random-password>' noinherit;
```

## Step 2: apply the migrations

Only after every item in "Before applying anything to a shared Supabase project" is done. In Supabase Dashboard → SQL Editor, paste and run **file 1, then file 2, then file 3**, one at a time, checking each result before the next. Each file runs in one transaction: either all of it applies or none of it does. If a file fails, nothing from it was applied; fix the cause and run that file again, never skip ahead.

## Step 3: Supabase Auth settings (Dashboard → Authentication)

- **Turn off "Allow new users to sign up".** Only Opalzora admins create accounts.
- **JWT signing keys:** use the asymmetric (JWKS) keys and set `SUPABASE_JWT_VERIFICATION=JWKS`. If the project still uses the legacy JWT secret, use `LEGACY_HS256` with `SUPABASE_LEGACY_JWT_SECRET`.
- **Refresh token rotation:** on. Access token lifetime: 3600 s (default).
- **Minimum password length:** 10, matching the backend rule.

## Step 4: first admin account

1. Dashboard → Authentication → Users → **Add user**. Enter the email, set a temporary password, and tick **Auto confirm**. Copy the user id.
2. Run in the SQL Editor:

```sql
insert into liveview.profiles (id, full_name, email, role, must_change_password)
values ('<auth-user-id>', '<Full name>', lower('<email>'), 'ADMIN', true);
```

The admin is asked to replace the temporary password at first sign-in. From Phase 4, customers are created from the admin dashboard.

## Step 5: verify

```sql
select tablename, rowsecurity from pg_tables where schemaname = 'liveview';       -- all true
select id, public from storage.buckets where id in ('project-photos','inspection-photos','report-attachments'); -- all false
set role anon; select * from liveview.profiles;  -- must fail: permission denied
reset role;
```

## Connection string for the backend

Use the direct connection, or the Supavisor **session** pooler on port 5432. With the pooler, the username format is `liveview_app.<project-ref>`. Supavisor's support for custom login roles must be confirmed on your project at first connection; the direct connection is the fallback.

## Rollback (only before any real data exists)

```sql
drop schema liveview cascade;
delete from storage.buckets where id in ('project-photos','inspection-photos','report-attachments');
drop role liveview_app;
```
