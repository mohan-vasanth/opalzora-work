# Phase 4 — Pre-Implementation Readiness Review

Status: **review only.** No source code, migration, configuration, Supabase object or deployment was changed. Nothing was committed. This file is the only file written. Phase 4 has **not** been started.

Date: 3 December 2026.

Labels: **VERIFIED** (checked in code or by running it) · **NOT PERFORMED** (could not be done safely or without information I don't have) · **ASSUMPTION** (stated as such).

---

## 1. Existing architecture summary (VERIFIED)

**Frontend** (`frontend/`): React 19, Vite 8, TypeScript. Five customer screens plus sign-in and password change. Data comes through one typed interface (`src/api/types.ts`) with two sources: the real HTTP client (`httpApi.ts`, cookie session, CSRF header, refresh-and-retry) and a demo fixture used only in `--mode demo`.

**Backend** (`backend/`): Spring Boot 4.1.3 on Java 17, 38 classes, about 1,976 lines. Spring Security filter chain: request id → CORS → CSRF → cookie token authentication → authorization → first-login password filter. Spring JDBC as the least-privilege database role. Supabase Auth through an `IdentityProvider` interface.

**Endpoints that exist today (13):**

| Endpoint | Access |
|---|---|
| `GET /api/auth/csrf`, `POST /api/auth/login`, `/refresh`, `/logout` | public (CSRF on the POSTs) |
| `GET /api/auth/me`, `PUT /api/auth/password` | signed in |
| `GET /api/projects`, `/{id}`, `/{id}/stages`, `/{id}/summary` | signed in + project access |
| `GET /api/admin/audit-logs` | ADMIN (role from the database) |
| `GET /actuator/health` | public, no details |

**Endpoints the frontend already calls but the backend doesn't have yet (VERIFIED from `httpApi.ts`):** `photo-dates`, `photos`, `reports`, `reports/{date}`, `inspections`, `cameras`, `cameras/{id}/status`, `cameras/{id}/stream` (all under `/api/projects/{id}/`). These are the ones that show "Couldn't load".

**Authorization:** two roles, `ADMIN` and `CUSTOMER`, read from `liveview.profiles` on every request. Project access goes through one gate, `ProjectAccessService.requireReadable`; a project the caller may not see returns 404. Customer SQL filters on `customer_id`.

**Data model (in the migration files, not applied anywhere real):** the `liveview` schema with 16 tables: `profiles`, `projects`, `project_stages`, `project_photos`, `daily_reports` (+ `_manpower`, `_materials`, `_attachments`), `inspections` (+ `inspection_checklist`, `inspection_photos`), `cameras`, `camera_sources`, `revoked_sessions`, `app_settings`, `audit_logs`. Three private storage buckets are defined.

**What is missing for Phase 4 (VERIFIED):**
- No Storage client and no upload code.
- No multipart or upload-size configuration.
- No Maven dependency for any of this (none is strictly needed).
- No admin write endpoints exist, other than reading the audit log.
- No way to create a customer or project except SQL.

## 2. Phase 3 verification results

| Check | Result | When |
|---|---|---|
| Backend `mvnw clean verify` | **76 / 76 pass**, jar built, no test code in the jar | after R1–R5 (2 Dec) |
| Frontend typecheck, lint, unit tests | pass, **43 / 43** | after R1–R5 |
| Browser integration against the real backend | **17 pass, 1 skipped by design** | after R1–R5 |
| Phase 2 regression (demo mode) | **30 / 30 pass** | after R1–R5 |
| Production bundle scan | clean (no demo data, keys, test passwords) | after R1–R5 |
| **Live check today** | Backend healthy on 8081, app on 5173, sign-in as Customer A through the app's proxy returned both projects; the Photos tab shows the expected "Couldn't load" | 3 Dec |

**Open items from the Phase 3 review (unchanged):** F-02, F-03, F-04, F-10 to F-15 and the unapproved R6–R12. The migrations are unapplied. Real-Supabase behaviour (JWKS, `sb_secret_` admin calls, per-IP limits, pooler with a custom role) is **UNVERIFIED**.

## 3. Supabase D1 inspection — NOT PERFORMED

**This review could not inspect your Supabase database, and I have not guessed any of it.** Verified on this machine (3 Dec): there are no Supabase credentials or `.env` files, no `SUPABASE_*` or database variables, no Supabase CLI or `psql`, and no D1 output file anywhere in the project, Downloads, Documents or Desktop. The backend currently running is the local test harness. You also asked earlier that credentials not be shared in chat, and I agree they shouldn't be.

**So the following are all unknown:** existing tables and columns, keys, indexes, RLS policies, functions, triggers, storage buckets and policies, extensions, and the Auth configuration.

### How to produce the D1 results (one safe, read-only script)

Run in Supabase Dashboard → **SQL Editor**, then paste the output here. It only reads catalog information and returns **no application data** (only a count of users). It runs in a read-only transaction.

```sql
begin read only;

-- 1. Tables and views outside Supabase's system schemas
select table_schema, table_name, table_type
from information_schema.tables
where table_schema not in ('pg_catalog','information_schema','auth','storage','realtime','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','supabase_functions','cron','pgbouncer','supabase_migrations')
  and table_schema not like 'pg\_%'
order by 1, 2;

-- 2. Columns of those tables
select c.table_schema, c.table_name, c.column_name, c.data_type, c.is_nullable, c.column_default
from information_schema.columns c
where c.table_schema not in ('pg_catalog','information_schema','auth','storage','realtime','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','supabase_functions','cron','pgbouncer','supabase_migrations')
  and c.table_schema not like 'pg\_%'
order by 1, 2, c.ordinal_position;

-- 3. Primary keys, foreign keys, unique and check constraints
select n.nspname as schema, cl.relname as table, con.conname, con.contype, pg_get_constraintdef(con.oid) as definition
from pg_constraint con
join pg_class cl on cl.oid = con.conrelid
join pg_namespace n on n.oid = cl.relnamespace
where n.nspname not in ('pg_catalog','information_schema','auth','storage','realtime','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','supabase_functions','cron','pgbouncer','supabase_migrations')
  and n.nspname not like 'pg\_%'
order by 1, 2, 3;

-- 4. Indexes
select schemaname, tablename, indexname, indexdef
from pg_indexes
where schemaname not in ('pg_catalog','information_schema','auth','storage','realtime','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','supabase_functions','cron','pgbouncer','supabase_migrations')
order by 1, 2, 3;

-- 5. Row level security: status and every policy (including on storage.objects)
select schemaname, tablename, rowsecurity from pg_tables
where schemaname not in ('pg_catalog','information_schema') and (schemaname in ('public','liveview','storage') or rowsecurity)
order by 1, 2;
select schemaname, tablename, policyname, permissive, roles, cmd, qual, with_check
from pg_policies order by 1, 2, 3;

-- 6. Functions and triggers in application schemas
select n.nspname as schema, p.proname, p.prosecdef as security_definer, pg_get_function_identity_arguments(p.oid) as args
from pg_proc p join pg_namespace n on n.oid = p.pronamespace
where n.nspname in ('public','liveview') order by 1, 2;
select event_object_schema, event_object_table, trigger_name, event_manipulation, action_timing
from information_schema.triggers where event_object_schema in ('public','liveview') order by 1, 2, 3;

-- 7. Custom types, extensions, schemas, roles
select n.nspname as schema, t.typname, string_agg(e.enumlabel, ', ' order by e.enumsortorder) as enum_values
from pg_type t join pg_enum e on e.enumtypid = t.oid join pg_namespace n on n.oid = t.typnamespace group by 1, 2;
select extname, extversion from pg_extension order by 1;
select nspname from pg_namespace where nspname not like 'pg\_%' and nspname <> 'information_schema' order by 1;
select rolname, rolcanlogin, rolinherit from pg_roles where rolname !~ '^pg_' order by 1;

-- 8. Privileges currently granted on the public schema (what a new login role would inherit via PUBLIC)
select grantee, privilege_type, count(*) as objects
from information_schema.role_table_grants where table_schema = 'public' group by 1, 2 order by 1, 2;
select nspname, nspacl::text from pg_namespace where nspname in ('public','storage','auth');

-- 9. Storage buckets (settings only, never file contents)
select id, name, public, file_size_limit, allowed_mime_types from storage.buckets order by 1;

-- 10. Auth: only a count, no emails
select count(*) as auth_user_count from auth.users;

rollback;
```

**Please also tell me, from Dashboard → Authentication (not available via SQL):**
- JWT signing keys: asymmetric (JWKS) or legacy secret.
- Whether "Allow new users to sign up" is on.
- Whether email confirmation is required.
- Auth rate limits (sign-ins, token refreshes per 5 minutes per IP).
- Session time-box and inactivity timeout, and whether refresh-token rotation is on.
- Whether other applications use this project (any other websites or apps that sign in with it).
- Plan tier (Free or Pro).

**Never paste:** API keys, database passwords, JWT secrets, or any row data.

## 4. Dedicated vs shared Supabase project

| Criterion | Dedicated project | Shared existing project |
|---|---|---|
| **Data isolation** | Complete: separate database, storage and Auth users | Same database and Auth user table. Isolation relies only on schemas, grants and RLS being right. |
| **Authentication** | Own users, own settings (sign-ups off, token lifetime, password rules), own JWT keys | Customers become users of the same Auth pool. Settings are project-wide, so turning sign-ups off or changing token lifetime affects the other app (F-04). |
| **Token blast radius (F-04)** | A leaked or copied customer token is valid only for this application's data | A customer's token is a valid `authenticated` token for the whole project. It can reach any `authenticated`-wide policy or storage rule in the other app. |
| **Existing-policy risk (F-03, F-14)** | None: nothing pre-exists | Real: unknown `storage.objects` policies, PUBLIC grants, same-named buckets (needs D1 to size) |
| **Customer deactivation** | Also ban or sign out the user in this project's Auth | Same, plus a risk of disabling or signing out a person who is also a user of the other app |
| **Maintenance** | One more project to monitor, back up and pay for | One project, but changes must be reviewed against the other app each time |
| **Scalability** | Plan limits (storage, bandwidth, connections) belong to this app only | Limits shared with the other app; photo storage could crowd out the other app |
| **Deployment complexity** | Simple: one URL, one set of keys, migrations applied to an empty database (the only safe case for the unmodified migrations) | More careful: migrations need hardening (R6), per-object conflict checks, and a rollback plan |
| **Cost** | Additional project cost (check current Supabase pricing) | No extra project cost |
| **Backup / restore** | Restore the whole project without affecting anyone else | A restore would roll back the other app's data too |

**Recommendation: a dedicated Supabase project.** Reasons, in order of weight:
1. The deciding factor is F-04. The app uses Supabase Auth tokens that customers can see in their own browser, so the safest design is one where such a token is worthless outside this application.
2. It is the only case where the migrations are known to be safe, because they were designed for an empty database; R6 hardening plus D1 would otherwise be needed for every release.
3. Customer photos and reports need their own bucket policies, backups and limits, independent of another product's.
4. The extra cost is small compared with the cost of one cross-application incident.

If you choose to share, I'd make **R6** (migration hardening) and the **D1 review** mandatory before anything is applied, and treat "deactivate customer" as also revoking Supabase sessions. In that case Phase 4 should not start until the D1 results are reviewed.

I have **not** created a Supabase project or changed any configuration.

## 5. Recommended architecture

- **Dedicated Supabase project** (Auth, Postgres, Storage) as the single source of identity, data and files.
- **Spring Boot backend is the only component that touches the database and Storage.** The browser never receives a Supabase key; the secret key stays in Coolify secrets.
- **Same-origin deployment** (frontend and `/api` behind one reverse proxy), so cookies stay `SameSite=Strict` and CORS stays closed.
- **All files go through the backend:** admin upload → validation → private bucket. Customers view through short-lived signed URLs issued only after the project-access check.
- **No new Maven dependency is required for Phase 4.** Storage is a small REST client on the existing `RestClient`, and file-type validation is done by checking file signatures with the JDK. (An image-parsing library would be added only with your approval.)

## 6. Phase 4 implementation plan

The original phase plan split this across Phases 4 (customers, projects), 5 (photos, reports, inspections) and 7 (admin dashboard). Below I keep that order, with explicit sub-steps, since each builds on the previous one. Each sub-step ends with all existing tests still passing plus its own new tests, and a report for your approval.

### Dependencies and order

```
 [prerequisites: D1/dedicated-project decision → migrations approved (R6) and applied to the chosen project → first admin created]
      │
 4A  Customer management ─┬─► 4B Project management ─┬─► 4C Photos ─┐
                          │                          ├─► 4D Reports ├─► 4F Frontend wiring + admin screens (if approved)
                          │                          └─► 4E Inspections ┘
      └─ shared: StorageClient (needed by 4C and 4E, and 4D attachments), audit, validation
```

### 4A — Customer management (item 1)

- **Identity provider:** add `createUser` (admin API: email, temporary password, email pre-confirmed) and `setBanned` / sign-out-all to `IdentityProvider` and `SupabaseIdentityProvider`.
- **Endpoints (ADMIN only, CSRF on all):**
  - `GET /api/admin/customers` (search, paging)
  - `POST /api/admin/customers` (name, email, phone → creates the Auth user with a generated temporary password, inserts the profile with `must_change_password = true`; the temporary password is returned **once** in the response and is never stored or logged)
  - `PUT /api/admin/customers/{id}` (name, phone; email changes need a decision, see §9)
  - `PATCH /api/admin/customers/{id}/status` (activate/deactivate: sets `is_active`, **and** bans and signs out the user in Supabase Auth)
  - `POST /api/admin/customers/{id}/reset-password` (new temporary password, forces change, ends sessions)
- **Rules:** role is always CUSTOMER here; the last active admin can't be deactivated; duplicate email → 409.
- **Audit:** every action, with actor, target and no secrets.

### 4B — Project management (items 2, 7)

- **Endpoints (ADMIN):** `GET/POST /api/admin/projects`, `GET/PUT /api/admin/projects/{id}`, `PUT /api/admin/projects/{id}/viewing-hours`, stages `GET/POST /api/admin/projects/{id}/stages`, `PUT /api/admin/stages/{id}`.
- **On create (one transaction):** the project, the 5 default construction stages, and the 6 inspections (all `UPCOMING`).
- **Rules:** assigning to an inactive customer is refused; reassigning moves access immediately (already tested); only one stage may be `IN_PROGRESS`; progress 0–100.
- **Existing customer endpoints are unchanged.**

### 4C — Project photos (item 3, plus storage item 8)

- **`StorageClient`** (private buckets): upload, delete, batch sign (10-minute expiry). Uses the secret key, server-side only. All calls have timeouts.
- **Endpoints:**
  - ADMIN: `POST /api/admin/projects/{id}/photos` (multipart, many files, with date, stage, caption), `PUT /api/admin/photos/{id}` (caption, stage, date), `DELETE /api/admin/photos/{id}`.
  - Customer (the ones the frontend already calls): `GET /api/projects/{id}/photo-dates`, `GET /api/projects/{id}/photos?date=&stageId=` (returns signed URLs).
- **Validation:** allowed types JPEG, PNG, WebP checked by **file signature** (not the declared type or extension); size ≤ 10 MB; maximum pixel dimensions (guards against decompression bombs); random storage names, never the client's file name; a limit on files per request; rate-limited.
- **Consistency:** upload to Storage first, then insert the row; if the insert fails, delete the object. Delete removes the row, then the object. Each file reports its own result so a failed one can be retried.
- **Isolation:** the stage must belong to the same project; every storage path begins with the project id; signed URLs are generated only after `ProjectAccessService`.

### 4D — Daily reports (item 4)

- **Endpoints:** ADMIN `POST /api/admin/projects/{id}/reports`, `PUT /api/admin/reports/{id}`, attachment add/remove; customer `GET /api/projects/{id}/reports` (dates), `GET /api/projects/{id}/reports/{date}`.
- **Rules:** one report per project per date (409 on duplicate, from the database constraint); progress 0–100; manpower and materials as validated lists; saving the latest-dated report updates the project's overall progress (decision D6, with admin override); "Report No." stays computed.
- **Attachments:** PDF/JPEG/PNG ≤ 20 MB, same validation and signed-URL rules as photos.

### 4E — Inspections (item 5)

- **Endpoints:** ADMIN `GET /api/admin/projects/{id}/inspections`, `PUT /api/admin/inspections/{id}` (status, date, inspector, remarks), checklist add/update/delete, inspection photo upload/delete; customer `GET /api/projects/{id}/inspections` (checklist and signed photo URLs included).
- **Rules:** one inspection per stage per project (decision D5); `COMPLETED` requires a date (also enforced by the database); customers can never write.

### 4F — Frontend integration (item 10)

- **Customer screens need no redesign.** The frontend already calls the Phase 4 customer endpoints and its types match; once the backend serves them, the "Couldn't load" tabs fill in. Minor adjustment may be needed if a response differs from `types.ts` (verified by the integration tests).
- **Admin dashboard:** the original plan puts it in Phase 7. Without it, admins can only use the API directly. See decision §9-4.
- Frontend changes will be proposed and approved separately, as in earlier phases.

### Cross-cutting (items 6, 7, 8, 9)

- **API design:** same envelope, error codes and validation style as today; all admin routes under `/api/admin/**`; all customer routes through `ProjectAccessService`.
- **Database requirements:** the migrations already contain all the tables Phase 4 needs. Things to decide with the migration approval (R6): add a combined (project, stage) reference so a photo's stage must belong to its project at the database level, trigger fixes, TRUNCATE protection for the audit log.
- **Storage requirements:** the three private buckets in migration 2, plus the restrictive `storage.objects` policy from R6.
- **Authentication and authorization:** no change to sign-in. New: Admin-only guard on `/api/admin/**` (exists), deactivation also revoking Supabase sessions, last-admin protection.
- **Audit:** new actions for customer, project, photo, report, inspection and stage changes.
- **Tests:** unit and integration tests for each endpoint; for every endpoint a "customer A cannot reach customer B's data" test, an admin-only test, CSRF, validation and size/type rejection, and storage-failure rollback tests (using the local stand-ins). Browser tests for the customer tabs once data exists.

## 7. Risks and dependencies

| # | Risk or dependency | Mitigation |
|---|---|---|
| 1 | **D1 not received; Supabase untested for real.** Real Auth admin API, Storage API and pooler behaviour are unverified. | A safe verification run against the dedicated project (or a staging project) as the first step of 4A and 4C. |
| 2 | **Migrations unapplied** and need R6 hardening before use. | Approve R6; apply to an empty dedicated project; then verify with the read-only checks in `supabase/README.md`. |
| 3 | **Shared-project trust issues** (F-04). | Dedicated project (recommended). |
| 4 | **File upload attack surface** (type spoofing, huge or crafted images, path tricks, storage cost). | Signature checks, size and pixel limits, random names, rate limits, per-request file cap. |
| 5 | **Partial failures** between Storage and the database. | Compensating delete, per-file results, an orphan-cleanup report. |
| 6 | **Supabase per-IP Auth limits shared by all customers** (F-02). | Verify limits; raise them; add app-wide caps (R7). |
| 7 | **Rate limiting is in memory** (single instance only). | Fine for one instance; separate approval if more are planned. |
| 8 | **Reverse proxy must pass the real client IP** (R5 depends on it). | Check in Phase 7 deployment. |
| 9 | **Temporary password handling** (shown once to the admin, then shared by Opalzora with the customer). | Returned once, never logged or stored, forced change at first sign-in; short validity is a later option. |
| 10 | **No admin screens until Phase 7** unless pulled forward. | Decision below. |
| 11 | **HEIC photos** (some iPhone settings) would be rejected. | Decision below. |
| 12 | Docker still not installed (approved earlier) — deployment testing waits for it. | Install before Phase 7. |

## 8. What I changed in this review

Nothing in the application. Only this file was created: `docs/phase-4-readiness-review.md`.

## 9. Decisions and information needed from you

1. **D1 output** from the script in §3, plus the Authentication settings list, **or** confirmation that you'll use a **dedicated** project (then there's nothing to inspect; I would instead review the fresh project's defaults after you create it).
2. **Dedicated or shared Supabase project.** Recommendation: **dedicated.** If dedicated, you create the project (I can't, and shouldn't, create it for you) and share only the project URL and a note of where the keys are stored, never the keys in chat.
3. **Approval of R6** (migration hardening) so the migrations can be corrected and re-reviewed. R1–R5 are already done.
4. **Admin screens:** build a basic admin dashboard during Phase 4 (so admins can create customers and upload photos from the browser), or keep it in Phase 7 and test through the API until then? Recommendation: pull a minimal version forward after 4C, since photo upload is not practical without it.
5. **Customer creation flow:** the admin creates the account and Opalzora hands over the temporary password (shown once). Is that acceptable, or do you want an emailed invitation (which needs an email service)?
6. **Photo rules:** JPEG, PNG and WebP up to 10 MB each. Should HEIC (iPhone) be supported (needs conversion, a new dependency)?
7. **Email changes:** may an admin change a customer's sign-in email? (Recommended: no in Phase 4; create a new account instead.)
8. **Retention:** when a project or customer is deleted, should photos be deleted too, or kept for a period? (Recommended: no hard delete of customers in Phase 4; deactivate only.)
9. **Phase 4 start approval** once items 1–3 are settled, and which sub-steps (4A–4F) you want in the first batch. Recommended first batch: 4A and 4B.

I'm stopping here and will make no changes until you reply.
