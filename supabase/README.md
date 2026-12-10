# Supabase database changes — review and apply guide

**Status: NOT APPLIED.** Files 1–3 have prior test results from throwaway local PostgreSQL. The Stage 6A onboarding migration is pending local database acceptance.

**Apply each approved file by hand in the SQL Editor.** The application never creates or changes database objects (`spring.sql.init.mode: never`). The local database test harness reads this folder and applies the migrations to throwaway PostgreSQL. Keep `supabase db push` out of this workflow because it would discover all four files.

## Order and dependencies

| # | File | Needs first | What it does |
|---|---|---|---|
| 1 | `migrations/20261202120000_liveview_schema.sql` | Supabase's `auth.users` table | Creates the `liveview` schema with 16 tables, constraints, indexes and triggers (append-only audit log, `updated_at`, the `touch_updated_at()` function). Touches nothing outside `liveview`. |
| 2 | `migrations/20261202120100_liveview_security.sql` | File 1; the `liveview_app` role (Step 1); Supabase's `storage.buckets` | Revokes everything in `liveview` from `public`, `anon` and `authenticated`. Grants least privilege to `liveview_app` (no UPDATE/DELETE on the audit log). Enables RLS on every table with a backend-only policy. Creates three **private** storage buckets. |
| 3 | `migrations/20261203120000_liveview_cctv.sql` | Files 1 and 2; the `liveview_app` role | Adds the multi-site CCTV tables (sites, gateways, camera health and status history, stream sessions), links cameras to a site and a gateway, and allows two stored sources per camera (SUB and MAIN). Does its own grants and RLS for its new tables. Changes only the `cameras` and `camera_sources` tables of the earlier files, and only by adding columns and keys. |
| 4 | `migrations/20261210120000_liveview_customer_account_setup.sql` | Apply after files 1–3. Checks for the backend-only profile policy created by file 2. | Adds username, setup state, password verifiers and a setup-session digest and expiry to `liveview.profiles`. Adds uniqueness and consistency constraints. Existing rows keep email sign-in. |

**SHA-256 values to record with each file approval**

| File | SHA-256 |
|---|---|
| `20261202120000_liveview_schema.sql` | `d01528364c209abae3e028d30a14690088f1149d64f60e376ecefd5d7b2493c9` |
| `20261202120100_liveview_security.sql` | `04ef05579124c0664edbdb21f57586bc4c663996febe7fc15aa4203a4f698020` |
| `20261203120000_liveview_cctv.sql` | `176f4e18fd6e7d7f6220e05f147a9fd7802a83fc4130cdf89b8c20ea82c7adca` |
| `20261210120000_liveview_customer_account_setup.sql` | `046af489dc7ffe2c735b9db861b900c2d6ecdf3732d4812f52ca8d476202f1c3` |

The file names sort in this order, so "run them in name order" is correct. Each file runs in **one transaction**: either all of it applies or none of it does. None of them can be run twice (a second run fails cleanly, because the types and tables already exist, or because an explicit pre-flight check now raises first — see R6 below). File 3 now explicitly checks that file 2 ran (not only that files 1's tables exist), so applying 3 without 2 fails with a clear message instead of leaving the database in an unapproved state.

**Deploying with file 3:** file 3 only adds things, so it is safe to apply before the backend release that uses it, and the earlier backend keeps working after it. The reverse is not true: a backend that includes the CCTV admin screens, started against a database **without** file 3, still starts and serves customers, but the admin camera, site and gateway endpoints fail because their tables are missing. Apply file 3 first.

**Preparing file 4 for local database acceptance**

- Use throwaway PostgreSQL and the local identity-provider fixture after the owner authorizes database tests. Validate migration order, legacy rows, the username uniqueness and setup-state constraints, and profile access as `liveview_app`, `anon` and `authenticated`. Include `CctvMigrationTest`, `DatabaseSecurityTest`, and `CustomerAdminTest` in that run.
- Verify an Admin can still create and manage customers, Admin and legacy email logins still work, and new customers can reach their existing projects after setup. Check that completed customers must use their username and that activation clears the temporary verifier, pending verifier and setup-session digest.
- File 4 adds columns and indexes to the existing protected table and keeps its RLS policies and grants. It needs no backfill. Confirm the earlier draft of file 4 has never been applied to the target. If it has, prepare a separate forward migration for review.
- For any later authorized rollout, apply file 4 before the matching backend and switch the authentication and customer-creation traffic to the matching release together. An earlier backend can create legacy-style profiles and does not understand setup cookies. Once onboarding starts, preserve file 4 and use a forward fix if an application rollback is needed.

**Stage 6A activation and retries**

The app stores the temporary password as a bcrypt verifier and uses it to issue one setup-only cookie per customer, valid for 20 minutes. It stores only the cookie token's SHA-256 digest. The cookie has no refresh token. Sign-in with the temporary password remains available while setup is pending, including after a provider write whose reply was lost.

The backend commits the unique username reservation and a bcrypt verifier for the chosen password before updating Supabase Auth. It verifies the chosen password against the provider and confirms provider session revocation before finalizing in PostgreSQL. That final transaction activates the username and clears the temporary credential, reservation verifier and setup cookie together. Supabase access and refresh cookies are released after the commit. If activation is interrupted, retry with the same username and password. If the final commit succeeded and the reply was lost, sign in with the new username and password. This flow preserves the provider's customer ID and project assignments.

**Recovery proposal for owner approval**

| Case | Proposed procedure |
|---|---|
| Forgotten username | An authorized operator verifies the customer's identity and shares the username through the approved channel. Keep credentials and sessions as they are for a username reminder. |
| Forgotten permanent password | After verification, use a short-lived, single-use reset credential delivered manually through the approved channel. Restrict the resulting session to password replacement and keep the username. |
| Interrupted setup | Resume with the registered email, the original temporary password and the reserved choices. If the customer lost a required value, an authorized operator freezes the pending account, reconciles the provider state, and issues a fresh setup credential. Release a reservation only after outstanding provider updates are resolved. Keep the account pending throughout. |

- The owner approves the operator role, step-up or second-person approval for credential changes, acceptable identity evidence, a verified delivery channel, credential expiry, and audit retention. Use a channel already on file or another owner-approved verification procedure.
- Record the operator, target, case reference, verification outcome, approvals, action and result. Exclude passwords, reset credentials, session tokens and identity evidence from the audit record.
- On credential recovery, revoke access and refresh sessions by provider session ID or a locally enforced session generation. Require the provider to confirm refresh revocation before restoring access, and end live-view sessions and invalidate pending setup cookies. Track partial failures and the delivery outcome so an operator can resume safely.
- The existing Admin reset remains available within its current scope. The proposed recovery workflow awaits owner approval and implementation. Interrupted reservations still require the original setup choices.

## Before applying anything to a shared Supabase project

Every item below is required. The local tests do not replace any of them.

1. **D1: read-only inspection of the existing project** (docs/phase-1-rca-and-plan.md §7.1; full queries in `docs/supabase-deployment-readiness.md` §3), compared with these files. **Not yet run against any real project.** With R6 now implemented, each of these conditions makes the matching file **fail instead of silently reusing or skipping past the conflict**, but D1 should still be run first so a failure is never the first time you learn about it:
   - a `liveview` schema or any `liveview.*` type already exists → file 1 now raises and changes nothing;
   - a bucket with one of the three ids already exists → file 2 now raises and changes nothing (previously it silently skipped the insert, which would leave a pre-existing **public** bucket public);
   - a role named `liveview_app` already exists with an unexpected attribute (superuser, createdb, createrole, replication, bypassrls, or inherit) or is a member of another role → file 2 now raises; fix the role first (see §5 of the readiness doc for the exact attributes required).
2. **R6: hardening of files 1, 2 and 3 — done.** Implemented: schema/type pre-flight (file 1); bucket-id pre-flight (file 2); a restrictive `storage.objects` policy excluding the three private buckets, so an existing permissive policy on a shared project cannot expose project photos (file 2); role-attribute and migration-order pre-flights (files 2 and 3); an append-only `TRUNCATE` guard and a forced `created_at` on the audit log (file 1); the missing `app_settings` touch trigger (file 1). Verified locally: `./mvnw verify` (465 tests, 0 failures), including `CctvMigrationTest`, `DatabaseSecurityTest` and the new `R6MigrationHardeningTest`. **Still open, not changed by R6 (deliberately, needs its own decision):** PUBLIC/default-ACL grants on a shared project (waits for D1), and retention/purge for `audit_logs.ip_address` / `stream_sessions.ip` / `stream_sessions.user_agent` (append-only blocks a normal `DELETE`; a purge needs a separate, explicitly-approved design). Re-run `./mvnw verify` and recompute the SHA-256 of all three files after any further edit, and re-seek approval naming the new hashes.
3. **R8: decide between a dedicated and a shared Supabase project.** A dedicated project is recommended.
4. **Create the `liveview_app` role** (Step 1). **Prefer the dashboard's Database → Roles page** (if it accepts attributes and a password) over the SQL Editor — a password typed into the SQL Editor can remain in that project's SQL history and statement logs. If the SQL Editor is the only option, delete the statement from its history immediately afterward, and treat the password as exposed (rotate it) if the project retains statement logs. Either way, use a long random password from your password manager, stored only as a secret-store value — never in chat, a ticket, or git.
5. **Set the Supabase Auth options** (Step 3) and **create the first admin** (Step 4). Also confirm, in **Project settings → Data API**, that "Exposed schemas" does **not** include `liveview` — even though `anon`/`authenticated` hold no grants there (so PostgREST exposing it would still return nothing), it should not be listed.
6. **Explicit approval of each file**, by name and by the SHA-256 in the table above. An edit changes the hash and requires renewed approval for that file.
7. **Camera encryption key:** file 3 stores camera credentials only as ciphertext, produced by the backend with `LIVEVIEW_CAMERA_KEY_V1` (a 32-byte base64 key kept only in the secret store; see `backend/.env.example`). Set it before cameras are managed in production. It is never part of any SQL file.
8. **If a statement fails mid-apply in the SQL Editor:** the session may be left inside an aborted transaction. Run `rollback;` before retrying, and confirm with Step 5 below that nothing partial was left applied (each file is one transaction, so a clean failure applies nothing — but the editor session itself still needs the explicit `rollback;`).
9. **Operations record:** after every apply, record file name, SHA-256, operator, and timestamp somewhere kept with the deployment record (not necessarily in git) — Supabase's own migration history does not see these, since they are run by hand.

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

After the shared-project prerequisites and per-file approvals, run **files 1, 2, 3 and 4 in order** in Supabase Dashboard → SQL Editor. Check each result before continuing. Each file runs in one transaction. If a file fails, resolve the cause and rerun it before moving on. File 4 remains pending local database acceptance and approval.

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

`drop schema ... cascade` removes `audit_logs` and its triggers directly (it is not a `TRUNCATE`), so the R6 append-only
guard does not block this rollback. It is still only valid before any real data exists, as the heading says.
