# Phase 4G — Admin Dashboard: RCA, Git investigation, API contracts and gaps

Written before any dashboard code. Everything below was checked against the repository on 3 Dec 2026.

## 1. Git investigation (read-only; nothing was reset, reverted, committed, pushed or deleted)

| Question | Finding |
|---|---|
| Branch | `login/design`; remote `origin` = `github.com/mohan-vasanth/opalzora-work` |
| History | `09618ad first commit` (2 Dec 15:48) → branch `login/design` created 16:23 from `main` → `9bfc6ca login` (2 Dec 17:58) |
| Author / committer of `login` | `Mohan <amohan@opalminds.com>`, the same identity as the first commit, so it was made with the user's own git client |
| How HEAD moved (reflog) | one `commit: login` on `login/design`; no reset, rebase or force operation |
| Pushed? | **Yes**, by the user: `origin/login/design` points at `9bfc6ca`. `main` / `origin/main` are still at the first commit. (The coding agent never pushed.) |
| Contents | 167 files: `frontend/` 68, `backend/` 65, `images/` 20, `docs/` 5, `supabase/` 3, brochure files, `.gitignore`. A snapshot of Phases 1–3 **including the R1–R5 fixes**; **no Phase 4 file** is in it |
| Secrets | none found by pattern scan (no `sb_secret_`, `sb_publishable_`, JWTs, private keys, DB URLs with passwords). The single `service_role` hit is a code comment. `.env.example` holds placeholders only. |
| Working tree vs commit | 12 tracked files modified and 40 new files, all Phase 4 work and docs. Nothing from the commit was overwritten. |
| Conclusion | The commit is the user's own snapshot of Phases 1–3. Not "unexpected" after all; no action needed. |

## 2. Existing frontend architecture (VERIFIED)

React 19 + Vite + TypeScript, plain CSS (`opalzora.css` approved, `additions.css` new states). Routing: `react-router` with `RequireAuth` → `CustomerLayout`. Auth: `AuthContext` (user includes `role`), cookie session, CSRF and refresh-and-retry in `src/api/httpApi.ts`. Reusable: `Icon` sprite (users, building, camera, report, shield, home, user…), `Loading`, `EmptyState`, `ErrorState`, `ProgressBar`, `Lightbox`, `useAsync`, `lib/time.ts`.

Admin role handling today: the backend returns `role` in `/api/auth/me`; the frontend has **no admin routes at all**. An admin who signs in sees the customer portal with every project. Authorization is enforced by the backend (`/api/admin/**` needs ROLE_ADMIN from the database); the dashboard's route guard is only a convenience.

## 3. Exact API contracts used (read from the controllers and DTOs)

| Area | Endpoint | Request | Response |
|---|---|---|---|
| Customers | `GET /api/admin/customers?q&page&size(≤100)` | | `{items:[{id,fullName,email,phone,active,mustChangePassword,projectCount,createdAt}],total,page,size}` |
| | `POST /api/admin/customers` | `{fullName,email,phone?}` | 201 `{customer,temporaryPassword}` (409 duplicate email) |
| | `GET/PUT /api/admin/customers/{id}` | PUT `{fullName,phone?}` | customer |
| | `PATCH …/{id}/status` | `{active}` | `{customer,providerSynced}` |
| | `POST …/{id}/reset-password` | | `{customer,temporaryPassword}` |
| Projects | `GET /api/admin/projects?q&customerId&status&page&size` | | `{items:[AdminProject],total,page,size}` |
| | `GET /{id}`, `POST`, `PUT /{id}` | `{customerId,projectName,projectLocation,projectType?,builtUpAreaSqft?,startDate?,expectedCompletionDate?,status?,progressPercentage?,viewingStart?,viewingEnd?,timezone?}` | `AdminProject{id,customerId,customerName,projectName,projectLocation,projectType,builtUpAreaSqft,startDate,expectedCompletionDate,status,progressPercentage,viewingHours{start,end,timezone},createdAt}` |
| | `PATCH /{id}/status` | `{status}` ∈ PLANNED/ACTIVE/ON_HOLD/COMPLETED | AdminProject |
| | `GET /{id}/stages`, `PATCH /{id}/stages/{sid}` | `{name?,status?}` | `Stage[]{id,name,position,status,startedOn,completedOn}` |
| Photos | `GET /api/projects/{id}/photos?date&stageId`, `GET …/photo-dates` | | `Photo[]{id,url,caption,photoDate,takenAt,stageId,stageName}` (signed URLs, 10 min) |
| | `POST /api/admin/projects/{id}/photos` (multipart) | `files[]`, `photoDate`, `stageId?`, `takenAt?`, `captions` (repeated) | `{created,rejected,results:[{fileName,status,reason,photo}]}` |
| | `PUT /api/admin/photos/{id}`, `DELETE /api/admin/photos/{id}` | | |
| Reports | `GET /api/projects/{id}/reports`, `…/reports/{date}` | | `[{id,reportDate,number}]` / full report |
| | `POST /api/admin/projects/{id}/reports`, `PUT /api/admin/reports/{id}` | `{reportDate,workCompleted[],manpower[{role,headcount}],materials[{material,quantity,unit}],siteProgressSummary?,progressPercentage,nextDayPlan[],remarks?}` | report (409 duplicate date; date can't change on PUT) |
| Inspections | `GET /api/projects/{id}/inspections` | | `[{id,stage,status,inspectionDate,inspectedBy,remarks,checklist[{id,item,isCompleted,remarks}],photos[{id,url,caption}]}]` |
| | `PUT /api/admin/inspections/{id}` | `{status,inspectionDate?,inspectedBy?,remarks?}` (COMPLETED needs a date) | inspection |
| | `POST /api/admin/projects/{id}/inspections` | `{stage}` | 201 inspection (409 exists) |
| | checklist: `POST /api/admin/inspections/{id}/checklist`, `PUT`/`DELETE /api/admin/checklist/{id}` | `{item,isCompleted?,remarks?}` | |
| | photos: `POST /api/admin/inspections/{id}/photos` (multipart), `DELETE /api/admin/inspection-photos/{id}` | | |
| History | `GET /api/admin/audit-logs?projectId&actorId&limit(≤200)` | | `[{id,actorId,actorRole,action,entityType,entityId,projectId,details,ipAddress,createdAt}]` |

## 4. Gaps found (reported, not faked)

| # | Gap | Effect on the dashboard | Handling |
|---|---|---|---|
| G1 | **No summary endpoint.** Nothing returns total photos, total reports, or inspection counts across projects. | The Dashboard cannot show **total photos, total reports, pending inspections, completed inspections** from existing APIs. Computing them in the browser would need one request per project (and the inspections call signs every photo), which does not scale. | Those four tiles are shown as **"Needs a summary endpoint"** with the reason; they are never filled with made-up numbers. Per-project counts of photos, reports and inspections are real and shown on each project's page. Proposed fix: one read-only `GET /api/admin/dashboard/summary` (counts only, **no schema change**). Needs your approval because this task is frontend-only. |
| G2 | **Active customers** is not a filter on the customers API. | Computed by paging through the customers list (100 per request) and counting `active`. Real data, fine for hundreds of customers. | implemented |
| G3 | Project counts by status | The projects API filters by `status` and returns `total`, so five small requests give exact counts. | implemented |
| G4 | **No cross-project lists** for photos, reports and inspections. | Those three screens start by choosing a project. Date and status filters work within the chosen project. | implemented as project-first screens |
| G5 | Customer pickers load the **100 most recent** customers (API page limit). | Fine for now; beyond 100 customers a search-as-you-type picker is needed. | documented |
| G6 | Audit rows contain actor ids, not names. | History shows role and a short id. | documented |
| G7 | **Blocked by schema:** project description, report archive, inspection history table, project "inactive" status. | Not built. Project "deactivate" uses the existing ON_HOLD status. | documented |
| G8 | Demo mode has no admin account. | The dashboard works only against the real backend. | documented |

## 5. Plan

Stages (each verified before the next): 1 layout, route guard and navigation → 2 dashboard summary → 3 customers → 4 projects → 5 photos → 6 reports → 7 inspections → 8 security checks → 9 regression. Reuses the approved design tokens; the customer screens, `opalzora.css` and `additions.css` are not edited. Small, necessary edits to existing files: `httpApi.ts` (export the shared request helper), `App.tsx` (admin routes), `LoginPage.tsx` / `ChangePasswordPage.tsx` (send an admin to `/admin`), `Header.tsx` (admin link in the account menu), `main.tsx` (import the admin stylesheet).
