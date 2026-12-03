# Phase 4 report — customers, projects, photos, reports, inspections

Status: **implemented and tested locally; not applied to Supabase, not deployed, not committed.**

Evidence labels: **TESTED** (an executed test or scripted run proved it) · **IMPLEMENTED, NOT VERIFIED** (code exists, but only a stand-in could be tested) · **NOT IMPLEMENTED**.

## 1. RCA findings and blockers

Full RCA: `docs/phase-4-rca-and-blockers.md` (written before any code). Summary:

- **Root cause of the "Couldn't load" tabs:** the frontend already called 8 endpoints the backend never had. Five are now served (photo-dates, photos, reports, report by date, inspections). The camera **list** is served (empty until Phase 6). The camera **status** and **stream** endpoints are CCTV and **not implemented**, by design.
- **Root cause of "no way to create anything":** no admin write endpoints, no Storage client, no upload handling. All added.
- **Blockers still open (nothing was done that depends on them):** D1 inspection results, dedicated-vs-shared Supabase, R6 migration hardening. **No migration was created, edited or applied.** All code runs against the existing approved schema, tested only on the local throwaway database and local Supabase stand-ins.

## 2. Not implemented, and why

These Phase 4 prompt items need a schema change, which is not approved:

| Prompt item | Reason | Instead |
|---|---|---|
| Project **description** | no column in `projects` | proposed in the RCA §5 |
| **Archive** reports | no archive column | proposed in the RCA §5 |
| Inspection **history table** | no table | every change is recorded in the audit log with project id and status transition, readable through `GET /api/admin/audit-logs?projectId=` (**TESTED**) |
| **Deactivate project** | no "inactive" status; the statuses are PLANNED, ACTIVE, ON_HOLD, COMPLETED | `PATCH /api/admin/projects/{id}/status` sets any of the four. **Decision needed** (below). |
| Report attachments | not in the Phase 4 prompt | the report response returns `attachments: []`, which is accurate |
| Camera status and stream | Phase 6 (CCTV) | not implemented; return 404 (**TESTED**) |

## 3. API endpoints implemented

All `/api/admin/**` routes require ADMIN (read from the database) and CSRF. All `/api/projects/{id}/**` routes go through `ProjectAccessService` (404 for a project you can't see).

| Stage | Endpoint | Notes |
|---|---|---|
| **4A** | `GET /api/admin/customers` (`q`, `page`, `size`) | customers only; `%` and `_` are literal |
| | `POST /api/admin/customers` | creates a Supabase Auth user and profile; returns a 16-character temporary password **once** (`Cache-Control: no-store`, never stored or logged) |
| | `GET /{id}`, `PUT /{id}` | name and phone only; the sign-in email can't be changed |
| | `PATCH /{id}/status` `{active}` | deactivate or reactivate |
| | `POST /{id}/reset-password` | new temporary password, forces change, ends all sessions |
| **4B** | `GET/POST /api/admin/projects`, `GET/PUT /{id}`, `PATCH /{id}/status` | create adds 5 stages + 6 inspections in one transaction |
| | `GET /{id}/stages`, `PATCH /{id}/stages/{stageId}` | one stage in progress at a time |
| **4C** | `GET /api/projects/{id}/photo-dates`, `GET /api/projects/{id}/photos?date=&stageId=` | signed URLs, 10 minutes |
| | `POST /api/admin/projects/{id}/photos` (multipart) | up to 10 files, each accepted or rejected on its own |
| | `PUT /api/admin/photos/{id}`, `DELETE /api/admin/photos/{id}` | |
| **4D** | `GET /api/projects/{id}/reports`, `GET /api/projects/{id}/reports/{date}` | |
| | `POST /api/admin/projects/{id}/reports`, `PUT /api/admin/reports/{id}` | one per project per date (409); latest report updates project progress (D6) |
| **4E** | `GET /api/projects/{id}/inspections` | checklist and photos nested |
| | `GET /api/admin/inspections/{id}`, `POST /api/admin/projects/{id}/inspections`, `PUT /api/admin/inspections/{id}` | completing needs a date |
| | `POST /api/admin/inspections/{id}/checklist`, `PUT`/`DELETE /api/admin/checklist/{id}` | |
| | `POST /api/admin/inspections/{id}/photos`, `DELETE /api/admin/inspection-photos/{id}` | |
| **4F** | `GET /api/projects/{id}/cameras` | read-only list; never returns stream paths or keys |

## 4. Database and Supabase

- **Changes proposed or applied: none.** No migration file was touched; the Phase 3 files are exactly as reviewed.
- Backend behaviour against a real Supabase project (Auth admin API, Storage API, signed-URL shapes) is **IMPLEMENTED, NOT VERIFIED**: it follows Supabase's documented API and is tested against local stand-ins only.

## 5. Security verification (all TESTED unless marked)

| Requirement | Result |
|---|---|
| Admin-only management endpoints | every admin route returns 403 to a customer, 401 when signed out, and 403 (CSRF) without the token |
| Customer data isolation | customer A gets 404 for B's photos, reports, inspections, cameras and project; a forged stage id matches nothing |
| Passwords | temporary passwords come from `SecureRandom`; absent from the database, audit log and later API responses; scanned in logs |
| Secrets | no Supabase key reaches the frontend; production bundle scanned |
| Deactivation | ends sessions at once (cut-off) and blocks new sign-ins; if Supabase can't be reached the customer is still deactivated here and the admin is told |
| Photos: real signature | text, GIF, SVG, PDF and empty files are rejected even with image names and types; a PNG declared as JPEG is rejected |
| Photos: size and dimensions | exactly 10 MB accepted, 10 MB + 1 byte gets 413; absurd dimensions rejected without decoding |
| Path traversal | `../../` file names can't change storage paths; names are never used as storage names |
| Private storage | no public or unauthenticated read works; a guessed token fails |
| Signed URL expiry | requested for 600 s; stops working after 601 s on the stand-in (real expiry enforcement by Supabase is **NOT VERIFIED**) |
| Failure handling | storage failure stores nothing; a database failure after upload removes the file again; project creation rolls back completely |
| Sensitive data in logs | none found in the full test log |

## 6. Test results (executed 3 Dec 2026)

| Suite | Result |
|---|---|
| Backend `mvnw clean verify` | **155 / 155 pass** (76 existing + 79 new); jar built, no test code in it |
| New backend tests by stage | customers 18, projects 13, photos 21, reports 12, inspections 12, cameras 3 |
| Scripted admin-to-customer flow against the running backend | **21 / 21 checks** (create customer, project, photo, report; customer signs in, changes password, reads everything, is blocked from others, then deactivated) |
| Frontend typecheck, lint, unit tests | pass, **43 / 43** |
| Browser integration (real backend) | **29 passed, 1 skipped by design** (17 earlier + 12 new): photos load from signed URLs, reports, inspections, Live empty state, isolation between customers |
| Phase 2 regression (demo mode, 5 viewports) | **30 / 30** |
| Production frontend build and bundle scan | pass; clean |

## 7. Phase 3 regression

All 76 Phase 3 backend tests, 43 frontend unit tests, the original 17 integration tests and all 30 Phase 2 browser tests still pass. Sign-in, project switcher, Home, progress, stages, password change and sign-out work (browser-tested). The Phase 3 security probe script still shows only its one known harmless result (an upper-case `/API/` path is denied).

## 8. Files

**Modified (12, all backend):** `AuditAction.java`, `IdentityProvider.java`, `IdpException.java`, `SupabaseIdentityProvider.java` (create, remove and block users), `ApiException.java`, `ErrorCode.java` (413), `GlobalExceptionHandler.java` (upload and duplicate errors), `application.yml` (10 MB upload limit); tests: `FakeSupabaseAuth.java`, `IntegrationTestBase.java`, `TestHttp.java`, `TestLiveViewApplication.java`.

**Created, main code (27):** `camera/CameraController`; `common/Text`; `customer/{CustomerAdminController, CustomerDtos, CustomerRepository, CustomerService, TemporaryPassword}`; `project/{AdminProjectController, AdminProjectDtos, AdminProjectRepository, AdminProjectService}`; `photo/{PhotoController, PhotoDtos, PhotoRepository, PhotoService}`; `report/{ReportController, ReportDtos, ReportRepository, ReportService}`; `inspection/{InspectionController, InspectionDtos, InspectionRepository, InspectionService}`; `storage/{ImageUploader, ImageValidator, ObjectStorage, StorageException, SupabaseObjectStorage}`.

**Created, tests (8):** `CameraListTest`, `CustomerAdminTest`, `AdminProjectTest`, `PhotoTest`, `ReportTest`, `InspectionTest`, `support/FakeSupabaseStorage`, `support/TestImages`.

**Frontend:** no source, style or package change. One test file added: `frontend/tests/integration/phase4.integration.spec.ts`.

**Docs:** `docs/phase-4-rca-and-blockers.md`, `docs/phase-4-report.md`. `pom.xml` unchanged: no new dependency.

## 9. Remaining limitations and risks

1. **Real Supabase untested** (Auth admin API, Storage, signed URLs, per-IP limits). First step before any real use: a safe non-production project.
2. **Migrations unapplied** and need R6 review, D1 results and your approval; a dedicated Supabase project is still recommended.
3. **No admin screens yet:** admin features work through the API only (decision below).
4. **One-second token precision:** a customer who signs in within the same second as a password reset or deactivation cut-off is refused and must sign in again. Practically invisible, because the admin hands the password over later.
5. **Reactivation** keeps old sessions dead (by design); the customer signs in again.
6. **Orphans:** if storage deletion fails after a database delete, a file may remain; it is logged, never reachable by customers.
7. **Rate limits are in memory** (single backend instance), as before.
8. **HEIC photos** are rejected (not requested).
9. Open Phase 3 review items remain: F-02, F-03, F-04, F-10 to F-15 (R6 to R12).

## 10. Decisions needed

1. Which project status means "deactivated", and should customers still see non-ACTIVE projects?
2. Approve the proposed small schema additions (project description, report archive, inspection history table) together with R6, then D1 re-review.
3. Admin dashboard: build the screens (recommended next) or keep using the API?
4. Dedicated vs shared Supabase, and the D1 output.

## 11. Deployment instructions

**Nothing is deployed.** Run locally:

```powershell
# Window 1: backend with a throwaway local database and local Supabase stand-ins (never real Supabase)
cd C:\Mohan\opalzora\backend
.\mvnw.cmd spring-boot:test-run "-Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication" "-Dspring-boot.run.jvmArguments=-Dserver.port=8081"
# Window 2: frontend pointed at it
cd C:\Mohan\opalzora\frontend
$env:BACKEND_URL = "http://localhost:8081"; npm run dev
```

Sign in at http://localhost:5173 with `customer.a@opalzora.test` (Customer A) or `admin@opalzora.test`, password `Test-Passw0rd-2026`. Production deployment (Docker, Coolify, the real Supabase project and approved migrations) is Phase 7 and needs your approval.
