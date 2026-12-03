# Phase 4 — RCA, Blockers and Migration Impact Report

Written before any Phase 4 code. Evidence is from the files in this repository as of 3 Dec 2026.

## 1. RCA findings (VERIFIED from code)

| Question | Finding |
|---|---|
| Backend architecture | Spring Boot 4.1.3 / Java 17, 38 classes. Filter chain: request id → CORS → CSRF → cookie JWT → authorization → first-login filter. Spring JDBC as the least-privilege role `liveview_app`. Supabase Auth behind `IdentityProvider`. |
| Existing endpoints (13) | `/api/auth/{csrf,login,refresh,logout,me,password}`, `/api/projects`, `/{id}`, `/{id}/stages`, `/{id}/summary`, `/api/admin/audit-logs`, `/actuator/health` |
| Tables (migration 1) | 16: `profiles`, `projects`, `project_stages`, `project_photos`, `daily_reports`, `daily_report_manpower`, `daily_report_materials`, `daily_report_attachments`, `inspections`, `inspection_checklist`, `inspection_photos`, `cameras`, `camera_sources`, `revoked_sessions`, `app_settings`, `audit_logs` |
| Auth flow | Cookie session; role and active status reloaded from `liveview.profiles` on every request; project access through `ProjectAccessService` (404 for foreign projects) |
| Missing for Phase 4 | No admin write endpoints; no Storage client; no multipart configuration; no admin way to create customers or projects; 8 frontend calls without a backend |
| Security gaps relevant to Phase 4 | New write surface needs: admin guard (exists), CSRF (exists), audit entries (new actions), upload validation (new), rate limits on uploads and customer creation (new), deactivation that also ends sessions (new) |
| Phase 3 → 4 dependencies | `ProjectAccessService` (every customer read), `AuditService`, `RateLimiter`, `IdentityProvider` (new admin calls), `profiles.tokens_valid_after` (cuts sessions on deactivation and password reset) |

## 2. The 8 frontend calls without a backend (VERIFIED from `frontend/src/api/httpApi.ts`)

| # | Frontend request | Phase 4 stage |
|---|---|---|
| 1 | `GET /projects/{id}/photo-dates` → `string[]` | 4C |
| 2 | `GET /projects/{id}/photos?date=&stageId=` → `Photo[]` | 4C |
| 3 | `GET /projects/{id}/reports` → `ReportListItem[]` | 4D |
| 4 | `GET /projects/{id}/reports/{date}` → `Report` | 4D |
| 5 | `GET /projects/{id}/inspections` → `Inspection[]` | 4E |
| 6 | `GET /projects/{id}/cameras` → `Camera[]` | **list only** (reads the `cameras` table, which stays empty until Phase 6, so the Live tab shows its "no camera yet" state instead of an error) |
| 7 | `GET /projects/{id}/cameras/{id}/status` | **Phase 6 (CCTV). Not implemented.** |
| 8 | `GET /projects/{id}/cameras/{id}/stream` | **Phase 6 (CCTV). Not implemented.** |

Calls 7 and 8 are real CCTV integration, which you excluded until Phase 6.

## 3. Blockers (not resolved; code that depends on them is not written)

| Blocker | Status | Effect |
|---|---|---|
| **D1 inspection results** | not received | Nothing is applied to Supabase. Real-Supabase behaviour stays UNVERIFIED. |
| **Dedicated vs shared Supabase** | not decided | Migrations stay unapplied. |
| **R6 migration hardening** | not approved | Migration files are not edited. |

All Phase 4 code is built and tested **only** against the existing approved schema, on the local throwaway database and local Supabase stand-ins. **Nothing is applied to Supabase.**

## 4. Schema gaps: Phase 4 prompt items the approved schema cannot hold

These need a **schema change**, which is not approved. They are **not implemented**:

| Prompt item | Why it's blocked | What I did instead |
|---|---|---|
| Project **description** | `projects` has no description column | Not implemented. Proposed column in §5. |
| **Archive** reports | `daily_reports` has no archive flag | Not implemented. Proposed column in §5. |
| Inspection **history** | No history table | Every inspection change is written to the audit log (entity type, id, project), readable through the existing `GET /api/admin/audit-logs?projectId=`. A dedicated history table is proposed in §5. |
| **Deactivate project** | `project_status` is `PLANNED / ACTIVE / ON_HOLD / COMPLETED`; there is no "inactive" | `PATCH /api/admin/projects/{id}/status` sets any of the four values. **Decision needed:** which value means "deactivated", and should customers still see non-ACTIVE projects? Customer visibility is unchanged for now. |
| Report **attachments** (original spec, optional) | Not in the Phase 4 prompt | The report response returns `attachments: []`, which is correct because none can exist yet. Upload comes later if you want it. |

## 5. Migration impact report (PROPOSED, nothing written or applied)

| Change | Risk on a database with existing data | Needs |
|---|---|---|
| `alter table liveview.projects add column description text` | Additive, nullable, no rewrite | approval |
| `alter table liveview.daily_reports add column archived_at timestamptz` | Additive, nullable | approval |
| New table `liveview.inspection_history` (+ RLS, grants, indexes) | Additive, new object only | approval |
| R6 items (restrictive storage policy, `create schema` without `if not exists`, bucket conflict check, TRUNCATE trigger) | Fail-closed by design; must be re-checked against D1 | approval + D1 |
| Composite reference so a photo's stage must belong to the same project | Additive constraint; fails if bad rows exist | approval + D1 |

**None of these have been written into the migration files.** Until approved, the application enforces the same rules in code (for example, a photo's stage must belong to its project).

## 6. Implementation approach

- Admin endpoints under `/api/admin/**` (ADMIN from the database, CSRF on every write).
- All customer reads go through `ProjectAccessService`.
- No new Maven dependencies. File-signature checks and image-dimension limits are written in plain Java.
- A local Supabase Storage stand-in (like the existing Auth stand-in) is added to the tests.
- Tests are written before or with each stage, and the full suite runs after every stage.
- **Frontend: no source changes.** Responses are checked against the existing `types.ts` contract by tests and a browser check.
