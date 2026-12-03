# Supabase database changes — review and apply guide

**Status: NOT APPLIED.** Nothing in this folder has been run against your Supabase project. The files are tested only against a throwaway local PostgreSQL 17 on the developer machine.

## Before applying

1. **Run the D1 read-only inspection** (docs/phase-1-rca-and-plan.md §7.1) and compare it with these files:
   - a `liveview` schema or the enum types already exist → stop and review;
   - buckets with the same ids already exist → the insert is skipped, so check they are private;
   - a role named `liveview_app` already exists → check it.
2. Get explicit approval of the exact files below.

## Files (apply in this order)

| File | What it does |
|---|---|
| `migrations/20261202120000_liveview_schema.sql` | Creates the `liveview` schema with 16 tables, constraints, indexes and triggers (append-only audit log, `updated_at`). Touches nothing outside `liveview`. |
| `migrations/20261202120100_liveview_security.sql` | Revokes everything in `liveview` from `public`, `anon` and `authenticated`. Grants least privilege to `liveview_app` (no UPDATE/DELETE on the audit log). Enables RLS on every table with a backend-only policy. Creates three **private** storage buckets. |

**Migration 3 (CCTV):** `migrations/20261203120000_liveview_cctv.sql` adds the multi-site CCTV tables (sites, gateways, camera health and status history, stream sessions), links cameras to a site and gateway, and allows two stored sources per camera (SUB and MAIN). It is **not applied to Supabase** and needs migrations 1 and 2 applied first. The local test database applies it; `CctvMigrationTest` validates it on a separate throwaway database.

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

In Supabase Dashboard → SQL Editor, paste and run file 1, then file 2. Each file runs in one transaction: either all of it applies or none of it does.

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
