# Phase 4G — Admin Dashboard (frontend only): final report

Scope: React admin dashboard on top of the **existing, verified Phase 3/4 APIs** and the existing cookie authentication.
No migration, Supabase or deployment change was made. Nothing was committed or pushed.

> **Follow-up (see §14):** the four missing dashboard totals are now supplied by a new read-only endpoint, `GET /api/admin/dashboard/summary`. §2–§13 describe the original delivery, where those tiles were "Not available yet"; §9 item 2 and the test counts are superseded by §14.

The RCA and git investigation are in [`phase-4g-rca.md`](phase-4g-rca.md) (API contract table, gaps G1–G8). Summary below.

## 1. Status split (read this first)

| Level | Status |
|---|---|
| Implemented locally | Yes — all six screens, layout, dialogs, toasts, uploads |
| Tested locally | Yes — Vitest, Playwright against the real Spring Boot backend + embedded PostgreSQL 17 with the real migration SQL |
| Tested against Supabase | **No** — nothing here touched Supabase. Auth and Storage were exercised through local fakes (`FakeSupabaseAuth`, `FakeSupabaseStorage`) |
| Deployed | **No** |

## 2. RCA and git investigation (summary)

- The `login` commit (`9bfc6ca`) was inspected and left untouched; no reset, revert, force-push or branch deletion.
- Frontend had no admin area. The backend already enforces `ADMIN` on `/api/admin/**`, and roles are read from `liveview.profiles` on every request.
- Eight API gaps (G1–G8) are recorded in the RCA. The ones that affect the UI are listed in §8.

## 3. Screens delivered (`frontend/src/admin/`)

| Route | Screen |
|---|---|
| `/admin` | Dashboard: customer counts, project counts by status, recent activity, quick actions |
| `/admin/customers` | List, debounced search, pagination, create (temporary password shown once) |
| `/admin/customers/:id` | Detail, edit, activate / deactivate (confirm), reset password (confirm), their projects |
| `/admin/projects` | List, search, status + customer filter, create (default stages and inspections) |
| `/admin/projects/:id` | Detail, edit, assign customer, status, per-stage status, inspections, photo/report counts |
| `/admin/photos` | Project-first. Upload with per-file progress, previews, JPEG/PNG/WebP ≤ 10 MB (checked client-side and by the server), gallery with date/stage filter, delete with confirmation, expired signed-URL tiles with "Reload photos" |
| `/admin/reports` | Create, update, project and date filters |
| `/admin/inspections` | Status, date, inspector, notes, checklist, photos, change history (from the audit log) |

UI: sidebar (slide-in drawer ≤ 980 px), toasts, confirmation dialogs, loading skeletons, empty and error states, responsive tables. Customer screens were not redesigned; design tokens in `opalzora.css` were not edited (admin styles are `admin.css`, `ad-` prefixed).

## 4. APIs integrated

Only endpoints that exist in the backend (contract table in the RCA). Admin: customers (list/get/create/update/active/reset-password), projects (list/get/create/update/status, stages), project photos (upload/list/dates/delete), reports (create/update/list), inspections (list/get/update/checklist/photos), audit logs. Session handling, CSRF double-submit and refresh-and-retry reuse the existing `request()` helper; uploads use XHR (for progress) after `prepareUpload()` obtains a CSRF token. No endpoint URL or response property was invented.

## 5. Files

**Created**
- `docs/phase-4g-rca.md`, `docs/phase-4g-report.md`
- `frontend/src/admin/`: `types.ts`, `adminApi.ts`, `AdminLayout.tsx`, `admin.css`, `ui/{Modal,Feedback,Controls,PhotoUploader,Editors}.tsx`, `pages/{Dashboard,Customers,CustomerDetail,Projects,ProjectDetail,AdminPhotos,AdminReports,AdminInspections}Page.tsx`, `pages/{customerParts,projectParts,reportParts}.tsx`
- Tests: `src/test/fakeAdminApi.ts`, `src/test/renderAdmin.tsx`, `src/admin/admin.test.tsx`, `tests/integration/admin.integration.spec.ts`, `tests/integration/admin-mobile.integration.spec.ts`
- Screenshots: `frontend/tests/screenshots/admin/*.png`

**Modified (small, necessary)**
- `src/api/httpApi.ts` — exports `request`, adds `prepareUpload()`, re-exports `ApiError`/`statusToCode`
- `src/App.tsx` — `/admin` routes behind `RequireAuth` + `RequireAdmin`
- `src/main.tsx` — imports `admin.css`
- `src/pages/LoginPage.tsx`, `src/pages/ChangePasswordPage.tsx` — admins land on `/admin`
- `src/components/Header.tsx` — "Admin dashboard" menu link for admins
- `playwright.integration.config.ts` — four projects (see §6)
- **`tests/integration/auth.integration.spec.ts` — one existing test changed on purpose** (see §9)

Backend, `supabase/`, migrations: **0 files changed** (verified by timestamp scan).

## 6. Test results

| Check | Result |
|---|---|
| `tsc -b` (strict) | 0 errors |
| ESLint | 0 problems (rule banning `dangerouslySetInnerHTML` / `innerHTML` active) |
| Vitest | 62 / 62 (6 files; 19 new admin tests) |
| Production build + bundle scan | OK; no demo data, keys or test passwords in the bundle |
| Demo-mode e2e | 30 / 30 |
| Integration e2e, all 4 projects (real backend) | 55 passed, 0 failed, 0 flaky, 1 skipped by design (phone first-login password change runs once, on desktop) |
| — desktop-1280 / phone-390 / admin-1280 / admin-390 | 15 / 15 / 23 / 3 |
| Admin suite re-run after the final CSS fixes | 26 / 26 |

The 55-test run was made before the last two cosmetic CSS edits (§10); the admin suite (26) was re-run afterwards and passed; the 30 customer-portal integration tests do not load admin CSS rules that changed.

Coverage by area: authentication (admin landing, customer redirected away from `/admin`, 403 from admin APIs); customers (create, search, edit, deactivate, reactivate, reset, one-time password); projects (create, edit, status, stages); photos (upload, progress, rejected type/size, delete confirm, expired link); reports (create, update, filters); inspections (status, notes, checklist, photos, history).

## 7. Phase 3 and 4 regression

`mvnw clean verify` in `backend`: **155 / 155 passed, 0 failures, BUILD SUCCESS**, jar built. Log scan for tokens, test passwords, local secrets: 0 hits. The customer-portal integration tests (auth, isolation, CSRF, silent refresh, sign-out) all pass.

## 8. Security checks

- Route guard `RequireAdmin` is UX only; the server is the authority: a customer calling any `/api/admin/**` URL gets **403**, a foreign project gets **404** (both asserted in the browser tests).
- Cookies stay HttpOnly/Secure/SameSite=Strict; the CSRF double-submit header is sent on every state-changing request, including uploads.
- **Temporary passwords** are held only in component state for the one-time dialog, never written to localStorage, sessionStorage or cookies (asserted in the unit and browser tests); the code never passes it to a URL or logger (by review, not asserted), and it is cleared when the dialog closes.
- Confirmation dialogs before deactivation, reactivation and password reset; destructive photo delete also confirms.
- Upload checks (type, 10 MB, count) run client-side for feedback and again server-side (file signature, dimensions).
- No `dangerouslySetInnerHTML`; user text is rendered as text. Signed photo URLs are not persisted; expiry is handled.

## 9. Things you should know / decisions needed

1. **Existing test edited on purpose.** `auth.integration.spec.ts` › "admin signs in and can see every project" previously expected the customer home right after admin login. Admins now land on `/admin`, so the test asserts `/admin`, then navigates to `/` and checks the unchanged customer view. Intended behaviour change, not a regression.
2. **Four dashboard totals are unavailable**: total photos, total reports, pending and completed inspections. There is no endpoint that counts them across projects; counting in the browser would need one request per project. They are shown as "Not available yet" with an explanation (not faked). Proposed fix: a read-only `GET /api/admin/dashboard/summary`, **no schema change** — needs your approval; it is a backend change, so not done here.
3. Photos, reports and inspections screens are **project-first** (no cross-project list exists). Customer/project pickers load the first 100 records.
4. Audit rows carry actor ids, not names, so history shows "Admin" / "Customer" plus a short id.
5. Schema-blocked features not built, per your rule (no INACTIVE/ARCHIVED status, no migrations): project description, report archive, dedicated inspection-history table. The inspections screen says history comes from the audit log.
6. Demo mode is customer-only (no admin there).

## 10. Late fixes from screenshot review

- Stat-tile icons were grey on navy (a selector `.ad-stat span` overrode the icon colour) — scoped to the label.
- Inspection picker cards had uneven widths — set to full width.
- Phone screenshots caught the nav drawer mid-slide; the test now waits for it to close (the UI itself closes correctly).

## 11. Remaining blockers (carried over, all need you)

D1 Supabase inspection output; dedicated vs shared Supabase; R6 migration-hardening approval (and R7–R12); approval for the three schema additions; which project status represents "deactivated"; approval of the dashboard summary endpoint.

## 12. Screenshots

`frontend/tests/screenshots/admin/`: `dashboard`, `customers`, `projects`, `project-detail`, `photos`, `reports`, `inspections` (desktop 1280) and `phone-dashboard`, `phone-customers`, `phone-projects`, `phone-photos`, `phone-reports`, `phone-inspections`, `phone-new-customer` (390 px).

## 13. Run it locally

Backend (test harness, port 8081), in `backend`:
`.\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication" "-Dspring-boot.run.jvmArguments=-Dserver.port=8081"`

Frontend, in `frontend`:
`$env:BACKEND_URL='http://localhost:8081'; npx vite --port 5173 --strictPort --host localhost`

Open http://localhost:5173 — admin `admin@opalzora.test` / `Test-Passw0rd-2026` (local test data only).

## 14. Follow-up: Dashboard Summary API

### Data-model verification (done before any code)
| Total | Source | Why it is accurate |
|---|---|---|
| Total photos | `count(*)` of `liveview.project_photos` | Hard deletes only (no `deleted_at`/archive column); one row per photo. Inspection photos live in `inspection_photos` and are **not** included, so the tile is labelled "Site photos" |
| Total reports | `count(*)` of `liveview.daily_reports` | One row per project per day (unique constraint); no soft delete |
| Pending inspections | `count(*)` of `inspections` where `status <> 'COMPLETED'` | `progress_status` is the closed enum UPCOMING / IN_PROGRESS / COMPLETED, so pending = UPCOMING + IN_PROGRESS; the same definition the project page already uses |
| Completed inspections | `count(*)` of `inspections` where `status = 'COMPLETED'` | same enum |

No schema change, migration, index or policy was needed. The four counts come from one SQL statement (one snapshot). At this scale a sequential count is fine; if the tables ever reach millions of rows a materialised counter would be worth discussing, which would need your approval.

### API contract
`GET /api/admin/dashboard/summary` (ADMIN only; 401 signed-out, 403 customer). Response header `Cache-Control: no-store`. No audit entry is written, so a dashboard refresh does not flood the audit log.

```json
{ "success": true,
  "data": { "totalPhotos": 2, "totalReports": 3, "pendingInspections": 1, "completedInspections": 1 },
  "error": null, "timestamp": "...", "requestId": "..." }
```
Counts only. There are no ids, names, paths or per-customer figures, so nothing about any customer can leak. The role is read from the database on every request (existing `/api/admin/**` rule).

### Implementation
- Backend (new package `com.opalzora.liveview.dashboard`): `AdminDashboardController`, `DashboardRepository`, `DashboardSummary`.
- Frontend: `getDashboardSummary()` in `AdminApi`/`httpAdminApi`, `DashboardSummary` type, the dashboard page loads the totals independently (a failure shows a retry in that row only), the "Why four figures are missing" note and the placeholder tiles were removed.
- Tests: `AdminDashboardControllerTest` (2, unit), `DashboardSummaryTest` (10, integration: 401/403, deactivated account, envelope and no-store, counts-only shape, equals direct SQL counts, pending/completed across other customers' projects, delete lowers totals, empty system returns zeros, read-only with no audit writes, no write verbs accepted). Frontend: dashboard unit test now checks the four totals, plus a failure-and-retry test; the integration test checks 2 / 3 / 1 / 1 in the browser.

### Changed files (this follow-up)
- Created: `backend/src/main/java/com/opalzora/liveview/dashboard/{AdminDashboardController,DashboardRepository,DashboardSummary}.java`, `backend/src/test/java/com/opalzora/liveview/dashboard/{AdminDashboardControllerTest,DashboardSummaryTest}.java`
- Modified: `frontend/src/admin/{types.ts,adminApi.ts,admin.css,pages/DashboardPage.tsx,admin.test.tsx}`, `frontend/src/test/fakeAdminApi.ts`, `frontend/tests/integration/{admin.integration.spec.ts,admin-mobile.integration.spec.ts}`, `docs/phase-4g-report.md`
- Not touched: `supabase/`, `backend/src/main/resources` (no migrations), security configuration, existing backend classes.

### Test results (after the follow-up)
| Check | Result |
|---|---|
| Backend `mvnw clean verify` | **167 / 167** (155 existing + 12 new), BUILD SUCCESS; log scan for tokens/passwords: 0 hits |
| Frontend `tsc -b`, ESLint | 0 / 0 |
| Vitest | 63 / 63 |
| Production build | OK |
| Integration, all 4 projects (real backend) | 55 passed, 0 failed, 1 skipped by design |
| Demo-mode e2e | 30 / 30 |

### Git safety re-check (read-only; nothing reset, reverted, committed or pushed)
Branch `login/design` is at `9bfc6ca "login"`, authored 2026-12-02 17:58 by the configured git user, on top of `09618ad "first commit"` (`main`). Both are on `origin`. The reflog shows a normal `commit: login` after `checkout main -> login/design`, so nothing was rewritten. It holds the brochure/app HTML, images, PDF and the unapplied `supabase/` migration files (167 files). It was made outside this session, so it was "unexpected" only in that sense; it was left as is. Phase 3/4/4G work is uncommitted on top of it (52 changed paths).
