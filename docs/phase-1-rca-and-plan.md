# Opalzora Live View — Phase 1: RCA, Architecture and Implementation Plan

Status: **proposal for approval**. Nothing in the application, database, storage or deployment has been changed. This file is the only file added in Phase 1.

Date: 2 December 2026

---

## 1. Summary

The approved customer app (`opalzora-live-view-app.html`) is a single 644-line static page: hand-written CSS, an inline SVG icon set, five screens switched by URL hash, and every piece of data hard-coded in one `<script>` block. All five screens work in the browser, but none of the data is real. The page has no login, no backend and no storage, and the camera screen shows a still photo.

The conversion is mostly additive. The CSS and markup carry over into React almost unchanged, while the data layer, authentication, admin dashboard, storage and camera gateway are new.

Three things block parts of the plan and need input from you (section 11):

1. **No Supabase access yet.** I can't inspect the existing Supabase project, so I can't confirm which tables already exist. Section 7.1 has a read-only SQL script you can run, or you can give me credentials in a local `.env` file.
2. **No camera details.** Real CCTV needs the camera make and model, its video codec, and how the site connects to the internet. Without these, Phase 6 can only deliver an integration-ready module tested against a test stream. Acceptance criterion 8 (real cameras) stays open until real hardware is connected.
3. **Missing local tools.** Docker, Maven, psql and the Supabase CLI aren't installed. Section 9 explains the workaround for each.

---

## 2. Inventory of the existing project

| Item | Details |
|---|---|
| Repository | `c:\Mohan\opalzora`, git branch `main`, one commit (`README.md`), remote `github.com/mohan-vasanth/opalzora-work`. No `.gitignore` yet. |
| Approved app | `opalzora-live-view-app.html` (49 KB, 644 lines). Untracked. |
| Brochure | `opalzora-live-view-brochure.html`, `.pdf`, page PNGs. Separate marketing material; not part of the app. |
| Images | `images/`: 20 files. `opalzora-logo.png` and `finished-home.jpg` are brand assets. The other 18 are sample site photos taken from the Phase 1 pamphlet. |
| External dependencies | Google Fonts (Lato 300/400/700/900). No JS libraries. |
| Published preview | claude.ai artifact `35Kga9t5tE7pLCfm2Lp8eT` (sample data only, no secrets). |
| Local toolchain | Java 17.0.17 (JDK at `C:\Program Files\Java\jdk-17`), Node 26.13.1, npm 10.8.2, Git 2.55. **Missing:** Maven, Docker, psql, Supabase CLI, ffmpeg. |

### 2.1 How the page is built

- **CSS (~260 lines):** design tokens on `:root` (navy `#0b2d5b`, blue `#1767b9`, green `#6aa336`, cream `#f8f3ea`, ink, gray, gold, red), then component rules. Breakpoints: `860px` (stack columns) and `760px` (navigation moves to a fixed bottom bar).
- **Icon sprite:** 22 inline SVG `<symbol>`s (home, cctv, camera, report, shield, eye, calendar, award, chat, phone, check, arrow, x, left, right, maximize, clock, pin, user, building, ruler, users).
- **Markup:** header, navy nav bar, five `<section data-view>` screens, lightbox dialog.
- **Script (~200 lines):** sample-data constants, render functions that build HTML strings with `innerHTML`, hash router (`#home`, `#live`, `#photos`, `#reports`, `#inspections`), a one-second clock tick and a one-minute refresh of the Home screen.

### 2.2 The five screens

| Screen | What it shows now | Where the data comes from |
|---|---|---|
| Home | Title block, gold headline badge, 4 detail rows (client, location, type, area), live camera card, 5-step construction stage tracker, "Today's updates" (4 cards), Our Commitment strip, closing banner with phone and address | Hard-coded rows; stage list `STAGES`/`CURRENT`; today's cards derived from `DAYS[0]`, `INSP`, `CAMS` |
| Live CCTV | 16:9 frame with LIVE/OFFLINE pill, camera label, running date-time stamp, full-screen button, offline overlay, camera list (2), viewing-hours and status cards | `HOURS` (9–17), `CAMS`; **LIVE is decided by the viewer's own clock only** |
| Photos | Day chips (5 days), photo grid with navy caption bars, lightbox with previous/next and keyboard support | `DAYS[].photos` (12 photos), dates computed as "today minus n" |
| Reports | Day chips, report document: work completed, manpower tiles + total, materials table, activities + progress bar, next-day plan | `DAYS[]` (5 reports); "Report No." hard-coded per day |
| Inspections | Summary (completed / upcoming / major stages), accordion of 6 stages; completed ones open to checklist, 2 photos, remarks | `INSP` (4 completed, 2 upcoming) |

### 2.3 Reusable components identified

These become React components with the **same class names and CSS**:

`Header` (brand block + right label + green-accent rule) · `NavBar` (top on desktop, fixed bottom on phones) · `Tag` (navy chevron label, `.full` variant) · `PageTitle` (`.kick` + `.h1` + `.lead`) · `PhaseTag` · `GoldBadge` · `DetailRows` · `LiveCard` · `StageTracker` · `FeatureCard` · `CommitmentStrip` · `ClosingBanner` · `Note` · `LiveFrame` (badge, stamp, full-screen, offline overlay) · `CameraList` · `InfoCard` · `DayChips` · `PhotoCard` (caption bar) · `Gallery` · `Lightbox` · `ReportDoc` · `ManpowerTiles` · `MaterialsTable` · `ProgressBar` · `CheckItem` (done / next variants) · `SummaryCards` · `InspectionAccordion` · `StatusPill` (ok / up / live / off) · `Button` (primary / ghost) · `Icon`.

### 2.4 Sample/demo data to remove from the app

| Constant / text | Contents | Replaced by |
|---|---|---|
| Home detail rows | "Sample Client", "Tiruchirappalli", "Residential · G+1", "1,850 sq ft" | `profiles` + `projects` |
| `HOURS` | 9:00–17:00 | `projects.viewing_start_time/end_time/timezone` (checked on the server) |
| `CAMS` | 2 cameras with still images | `cameras` + streaming gateway |
| `STAGES`, `CURRENT` | 5 construction stages, current = Plinth | `project_stages` |
| `DAYS` | 5 days × (photos, work, manpower, materials, summary, %, plan, report number) | `project_photos`, `daily_reports` + child tables |
| `INSP` | 6 inspections with checklist, photos, remarks | `inspections`, `inspection_checklist`, `inspection_photos` |
| Phone `93630 55707`, Tollgate address | Real company contact | `app_settings` (editable in admin Settings) |
| Notes | "Sample project data…", "Sample camera image…" | Removed; replaced by real empty states |
| 18 sample site photos | From the pamphlet | Not shipped to production. Optionally used in a **clearly labelled demo seed** for local development only. |

---

## 3. Root-cause analysis: gaps and defects in the current page

| # | Finding | Why it matters | Fix in the new build |
|---|---|---|---|
| R1 | **The LIVE pill is driven by the viewer's clock (`isLive()`), not by a video stream.** Inside 9–5 it shows LIVE over a still image. | Breaks spec §6 ("no fake LIVE indicator"); misleads customers. | LIVE shows only when the video element is actually playing and the gateway reports the source as ready. Otherwise: Loading, Offline, Error or Outside Viewing Hours. |
| R2 | Viewing hours are checked only in the browser. | Anyone can bypass them. | Enforced on the backend when issuing stream tokens and again by the gateway on every connection. |
| R3 | All data ships inside the page source. | No privacy; anyone with the file sees everything. | Data is served only through authenticated, project-scoped APIs. |
| R4 | Rendering uses `innerHTML` string templates. | Safe with constants, but **an XSS hole once captions and remarks come from the database**. | React escapes text by default; `dangerouslySetInnerHTML` is banned (lint rule). |
| R5 | Photos are public static files. | Real site photos must be private. | Private Supabase Storage buckets; short-lived signed URLs issued only after an ownership check. |
| R6 | Dates are "today minus n days". | Fake timeline. | Real dates from the database; day chips list only dates that have data. |
| R7 | No loading, empty or error states. | Real data can be missing or slow. | Every screen gets designed states built from existing components (cream card + tag). |
| R8 | Home is missing fields the spec requires: project name, start date, expected completion, overall progress. | Spec §5. | Add rows to the existing `DetailRows` component and reuse the existing `ProgressBar`. No new visual language. |
| R9 | Photos have no stage filter. | Spec §7. | Second chip row using the existing `.chips/.chip` styles. |
| R10 | Construction stages (5, for the tracker) and inspection stages (6) are separate concepts, but the page has no model linking them to a project. | Needed for data. | Two tables: `project_stages` (editable per project) and `inspections` (fixed 6-value enum). |
| R11 | The report "No." has no source. | Not in the spec schema. | Computed as the report's sequence number within the project (no stored column). |
| R12 | Full screen uses `requestFullscreen` on a `<div>`. | iOS Safari doesn't support it on elements; it needs `video.webkitEnterFullscreen()`. | Fallback for iOS in the new player. |
| R13 | The date-time stamp uses the viewer's local time zone. | A customer abroad sees a different time from the site. | Show the time in the project's time zone (`Asia/Kolkata` by default). |
| R14 | Google Fonts is loaded from Google. | External dependency; extra request. | Self-host Lato via `@fontsource/lato` (identical rendering). Optional; your call. |
| R15 | No login, logout or change-password screens exist. | Spec §4. | New screens built from existing components (logo, cream card, chevron tag, navy button). |

---

## 4. Target architecture

```
                         Coolify (Docker)                                   Supabase (managed)
 ┌──────────┐   HTTPS   ┌──────────────────────┐                ┌───────────────────────────────┐
 │ Browser  │──────────▶│ frontend (nginx)     │                │ Auth (GoTrue)                  │
 │ customer │           │ React + Vite build   │                │ Postgres  schema: liveview     │
 │ / admin  │──/api────▶│ backend (Spring Boot)│──JDBC (TLS)───▶│ Storage   private buckets      │
 │          │           │ Java 17              │──REST (svc key)▶                               │
 │          │──stream──▶│ gateway (MediaMTX)   │◀─auth webhook─┐└───────────────────────────────┘
 └──────────┘ WebRTC/HLS└─────────┬────────────┘   (internal)  │
                                  │ RTSP pull on demand        │
                                  ▼                            │
                          Site cameras (RTSP) ◀── connectivity: see §6.3
```

### 4.1 Frontend: React + Vite + **TypeScript** (recommended)

- `src/styles/opalzora.css`: **the existing CSS copied verbatim.** Same class names and breakpoints, so the approved look carries over unchanged.
- Components as listed in §2.3. Icon sprite as one `Icons.tsx` component.
- Routing with `react-router`: `/`, `/live`, `/photos`, `/reports`, `/inspections`, `/login`, `/account/password`, and `/admin/*`. Nginx falls back to `index.html`.
- Data access through one `api.ts` client (`fetch` with `credentials: 'include'` and a CSRF header) and small hooks per screen. Uploads use `XMLHttpRequest` so the admin sees upload progress.
- Admin dashboard: separate layout and routes, same tokens and components, so it looks like Opalzora but doesn't change the customer screens.
- Camera player: WebRTC (WHEP) first, with HLS (`hls.js`) as fallback.

### 4.2 Backend: Java 17, Spring Boot 3.x, Maven (via the Maven Wrapper)

Packages: `auth`, `security`, `customer`, `project`, `stage`, `photo`, `report`, `inspection`, `camera`, `settings`, `audit`, `storage` (Supabase Storage client), `common` (response envelope, global exception handler, validation).

- **Spring Security as an OAuth2 resource server.** It validates Supabase JWTs: signature via JWKS (`/auth/v1/.well-known/jwks.json`, for projects on the new signing keys) or the legacy HS256 JWT secret (configurable), plus `iss`, `aud=authenticated` and `exp`.
- **The role comes from `liveview.profiles.role` in the database.** Never from the client, and never from `user_metadata`, which the user can edit.
- **Project authorization:** one `ProjectAccessService` used by every project endpoint.
  - ADMIN: allowed.
  - CUSTOMER: allowed only if `projects.customer_id = caller` and the profile is active.
  - **Anything else returns 404, not 403**, so project IDs can't be probed.
  - Child resources (photo, report, inspection, camera) are always loaded with a join to their project, so changing an ID in a URL or payload can never cross projects.
- **Validation:** Bean Validation on every request DTO. File checks look at the actual file content (magic bytes), not just the declared type. Size limits are enforced in Spring and in the buckets.
- **Errors:** global `@RestControllerAdvice` returning a safe envelope `{ success, data, error: { code, message }, timestamp, path }`. No stack traces or SQL details reach the client.
- **Rate limiting:** Bucket4j on login, password change, uploads and stream-token issue.
- **Audit:** an `AuditService` writes to `liveview.audit_logs` for every admin create, update or delete, upload, camera change and customer status change. Logins and logouts are logged too.
- **Health:** Spring Actuator `/actuator/health` (liveness and readiness); everything else in Actuator is off.
- **CORS:** an explicit allow-list from an env variable; credentials allowed only for those origins.

### 4.3 Authentication flow (recommended: login goes through the backend, tokens kept in httpOnly cookies)

1. `POST /api/auth/login {email, password}`: the backend calls Supabase Auth `POST /auth/v1/token?grant_type=password` (anon key, server side).
2. The backend checks that the profile exists and is active. If not, it returns a generic "invalid credentials" and logs the attempt.
3. It sets two cookies: `lv_at` (access token, short-lived) and `lv_rt` (refresh token, `Path=/api/auth`). Both are `HttpOnly; Secure; SameSite=Strict`. Tokens never touch JavaScript, which removes token theft by XSS.
4. `POST /api/auth/refresh` rotates the tokens. `POST /api/auth/logout` revokes the session in Supabase and clears the cookies.
5. CSRF: `SameSite=Strict` cookies plus Spring's CSRF token (double-submit cookie) on every state-changing request.
6. Deactivating a customer:
   - sets `profiles.is_active=false`, which takes effect on the next request because the profile is checked every time;
   - bans the user in Supabase Auth and revokes their sessions.
7. **Public sign-up is turned off in Supabase Auth.** Only admins create accounts, through the backend, which uses the service-role key server side only.

The alternative is to log in with `supabase-js` in the browser and send a Bearer token to the backend. It's simpler, but it keeps tokens in `localStorage`, so I don't recommend it.

### 4.4 Storage

- **Buckets (all private):**
  - `project-photos` (JPEG/PNG/WebP, 10 MB)
  - `inspection-photos` (same limits)
  - `report-attachments` (PDF/JPEG/PNG, 20 MB)
- **No `storage.objects` policies for `anon` or `authenticated`,** so only the backend (service role) can read or write.
- **Paths:**
  - `projects/{projectId}/photos/{yyyy-mm-dd}/{uuid}.{ext}`
  - `projects/{projectId}/inspections/{inspectionId}/{uuid}.{ext}`
  - `projects/{projectId}/reports/{reportId}/{uuid}.{ext}`
- **Upload flow:**
  1. The admin sends a multipart request to the backend.
  2. The backend validates each file.
  3. It uploads to Storage.
  4. It inserts the metadata row. If the insert fails, it deletes the uploaded object.
  5. It returns a result per file, so failed files can be retried.
- **Viewing:** the backend checks project access, then signs URLs in one batch call (`/storage/v1/object/sign/{bucket}`) with a **10-minute expiry**. A signed URL works for anyone holding it until it expires; that's the accepted trade-off for direct image loading, so the expiry is kept short.

---

## 5. API design

The spec's endpoints are kept, with the additions marked ➕. Every endpoint goes through authentication, then a role check, then a project access check.

**Auth:** `POST /api/auth/login`, `POST /api/auth/logout`, ➕`POST /api/auth/refresh`, `GET /api/auth/me`, ➕`PUT /api/auth/password` (asks for the current password again).

**Customer-readable** (CUSTOMER sees only their own projects; ADMIN sees all):

- `GET /api/projects` (the caller's projects) · `GET /api/projects/{id}`
- ➕`GET /api/projects/{id}/summary` (everything the Home screen needs, in one call)
- ➕`GET /api/projects/{id}/stages`
- `GET /api/projects/{id}/photos?date=&stageId=` · ➕`GET /api/projects/{id}/photo-dates`
- `GET /api/projects/{id}/reports` (list of dates) · `GET /api/projects/{id}/reports/{date}`
- `GET /api/projects/{id}/inspections` (checklist, remarks and signed photo URLs included)
- `GET /api/projects/{id}/cameras` · `GET /api/projects/{id}/cameras/{cameraId}/status` · `GET /api/projects/{id}/cameras/{cameraId}/stream` (returns a short-lived stream token and playback URLs, or 403 `OUTSIDE_VIEWING_HOURS`)

**Admin only** (`/api/admin/**`):

- **Dashboard:** `GET /dashboard`
- **Customers:** `GET`, `POST /customers`, `PUT /customers/{id}`, `PATCH /customers/{id}/status`
- **Projects:** `POST /projects`, `PUT /projects/{id}`, ➕`PUT /projects/{id}/viewing-hours`
- **Stages:** ➕`GET`, `POST /projects/{id}/stages`, ➕`PUT /stages/{id}`
- **Photos:** `POST /projects/{id}/photos` (multipart, many files), ➕`PUT /photos/{id}` (caption, stage, date), `DELETE /photos/{id}`
- **Reports:**
  - `POST /projects/{id}/reports` (returns 409 if a report already exists for that date)
  - `PUT /reports/{id}`
  - ➕`POST /reports/{id}/attachments`
  - ➕`DELETE /report-attachments/{id}`
- **Inspections:**
  - `GET /projects/{id}/inspections`, `PUT /inspections/{id}`
  - `POST /projects/{id}/inspections`: inspections are created automatically for all six stages when a project is created, so this endpoint is only used to re-create a missing one
  - ➕Checklist: `POST /inspections/{id}/checklist`, `PUT /checklist/{id}`, `DELETE /checklist/{id}`
  - ➕Photos: `POST /inspections/{id}/photos`, `DELETE /inspection-photos/{id}`
- **Cameras:** ➕`GET`, `POST /projects/{id}/cameras`, ➕`PUT /cameras/{id}` (the RTSP URL can be written but is never returned), ➕`DELETE /cameras/{id}`
- **Activity and settings:** ➕`GET /audit-logs?projectId=` (project activity) · ➕`GET`, `PUT /settings` (company phone and address)

**Internal** (not routed through the public proxy): ➕`POST /internal/gateway/auth`, the gateway's authorization webhook (§6.2).

**Ops:** `GET /actuator/health`.

**API documentation:** springdoc-openapi generates `/v3/api-docs` and Swagger UI, enabled in dev only. A static copy is exported to `docs/api/` for the deliverable.

---

## 6. CCTV design

### 6.1 Gateway

**MediaMTX** (open-source, single binary or Docker image) turns RTSP from the cameras into browser formats: **WebRTC (WHEP)**, which plays with under a second of delay, and **LL-HLS** as a fallback.

- `sourceOnDemand: yes`. The gateway pulls a camera only while someone is watching, which saves the site's 4G data.
- Camera RTSP URLs, which contain credentials, are **encrypted in the database** (AES-256-GCM, with the key in a backend environment variable). The backend pushes them to MediaMTX through its control API on the internal Docker network. They never appear in any API response, log or frontend code.
- Each camera's gateway path is a random 32-character slug, so stream URLs can't be guessed.
- **Browsers can't play RTSP directly.** The gateway is required.

### 6.2 Authorization of streams

1. The customer opens Live. The frontend calls `GET /api/projects/{id}/cameras/{cid}/stream`.
2. The backend checks the session, project ownership, that the camera is active, and that the current time (in the project's time zone) is inside viewing hours. If all pass, it returns a **5-minute stream token** bound to `{user, cameraPath}` plus the WHEP and HLS URLs.
3. MediaMTX is set to `authMethod: http`. For every read request it calls the backend at `/internal/gateway/auth`. The backend validates the token, the path and the viewing hours again, and returns 200 or 401.
4. The player asks for a new token every ~4 minutes. Outside viewing hours that request is refused. At the end of the window, the backend also calls MediaMTX's API to close open sessions.
5. The gateway's API and the internal auth route are reachable only on the internal Docker network.

*To be verified during the Phase 6 spike:* that HLS segment requests are re-authorized with the token on the MediaMTX version we deploy. If not, HLS is restricted to the token's lifetime and WebRTC becomes the default.

### 6.3 Real-world dependencies (need your input)

- **Camera codec:** browsers play **H.264** reliably over WebRTC. Many Indian CCTV models (Hikvision, Dahua, CP Plus) default to H.265, so each camera's **sub-stream must be set to H.264**. Otherwise we would need server-side transcoding with ffmpeg, which costs a lot of CPU.
- **Connectivity:** site cameras usually sit behind a 4G router with no public IP. Options, best first:
  1. A WireGuard or Tailscale VPN from a small on-site device (router or Raspberry Pi) to the gateway server.
  2. A static public IP with port forwarding restricted to the gateway's IP.
  3. The camera pushing RTMP/SRT to the gateway (only if the camera supports it).
- **Bandwidth:** about 1 Mbps per camera sub-stream at 720p, only while someone is watching.

### 6.4 Camera status and the LIVE indicator

- The status API asks MediaMTX `/v3/paths/get/{path}` for source readiness and the last error.
- **LIVE shows only when** the `<video>` element has fired `playing` and frames keep advancing (a watchdog catches stalls).
- **Other states:** Loading · Offline (camera or source unreachable) · Error (stream failed; Retry button) · **Outside Viewing Hours** · Not configured.
- **Without hardware:** the gateway runs a clearly labelled *test pattern* path, so the whole chain (token → gateway → player → LIVE) is tested honestly. The admin screen and the Live screen show "Test stream" on it. Real CCTV isn't claimed until real cameras are connected.

---

## 7. Database

### 7.1 Inspect the existing Supabase project first (read-only)

I can't reach your Supabase project yet. Run this in the Supabase dashboard → SQL Editor and send me the output, or put a database URL in a local, git-ignored `.env` and I'll run it myself. It only reads.

```sql
-- 1. Existing tables (excluding system schemas)
select table_schema, table_name
from information_schema.tables
where table_schema not in ('pg_catalog','information_schema')
  and table_schema not like 'pg\_%'
  and table_schema not in ('auth','storage','realtime','supabase_functions','extensions','graphql','graphql_public','vault','net','pgsodium','pgsodium_masks','cron')
order by 1, 2;

-- 2. RLS status and policies on app schemas
select schemaname, tablename, rowsecurity from pg_tables where schemaname in ('public','liveview') order by 1,2;
select schemaname, tablename, policyname, cmd, roles from pg_policies where schemaname in ('public','liveview','storage') order by 1,2,3;

-- 3. Custom enum types
select n.nspname as schema, t.typname as type, string_agg(e.enumlabel, ', ' order by e.enumsortorder) as values
from pg_type t join pg_enum e on e.enumtypid = t.oid join pg_namespace n on n.oid = t.typnamespace
where n.nspname in ('public','liveview') group by 1,2;

-- 4. Storage buckets
select id, public, file_size_limit, allowed_mime_types from storage.buckets;

-- 5. Auth users count and installed extensions
select count(*) as auth_users from auth.users;
select extname, extversion from pg_extension order by 1;
```

Please also tell me which auth settings your project uses: JWT signing keys (new asymmetric keys or legacy JWT secret), whether email sign-ups are enabled, and whether custom SMTP is set up.

### 7.2 Proposed schema (not applied — for review)

Key decisions:

- **Own schema `liveview`.** It avoids clashing with anything already in `public`, and Supabase's auto-generated REST API doesn't expose it.
- **RLS enabled on every table as a second line of defence.** `anon` and `authenticated` get **no** policies and no grants, so even a leaked anon key reads nothing. The backend connects as a dedicated least-privilege role `liveview_app` (not `postgres`), with policies that allow only that role.
- **Changes from the spec's suggested entities, and why:**
  - **Manpower and materials** are child tables, not single text columns. The approved UI shows them as structured tiles and a table, and child tables let us validate counts and quantities.
  - **Work completed and next-day plan** are `text[]` lists. The UI shows them as check lists.
  - **`current_stage`** is derived from `project_stages` (the one `IN_PROGRESS` row) instead of stored, so it can't drift out of sync.
  - **Viewing hours** are per project (spec §6), not per camera.
  - **Inspection stage** is a fixed enum of the six stages, with **one inspection per stage per project** (matches the approved design). See decision D5.
  - **Report "No."** is computed, not stored.

```sql
-- ============ PROPOSAL ONLY — DO NOT RUN BEFORE APPROVAL ============
create schema if not exists liveview;
create extension if not exists citext;            -- gen_random_uuid() is built in on PG 13+

create type liveview.app_role         as enum ('ADMIN','CUSTOMER');
create type liveview.project_status   as enum ('PLANNED','ACTIVE','ON_HOLD','COMPLETED');
create type liveview.progress_status  as enum ('UPCOMING','IN_PROGRESS','COMPLETED');
create type liveview.inspection_stage as enum ('FOUNDATION','REINFORCEMENT','CONCRETE_WORK','MASONRY','PLUMBING','ELECTRICAL');

-- ---------- people ----------
create table liveview.profiles (
  id                   uuid primary key references auth.users(id) on delete cascade,
  full_name            text not null check (char_length(full_name) between 1 and 120),
  email                citext not null unique,
  phone                text check (phone ~ '^[0-9+ ]{6,20}$'),
  role                 liveview.app_role not null default 'CUSTOMER',
  is_active            boolean not null default true,
  must_change_password boolean not null default true,
  created_at           timestamptz not null default now(),
  updated_at           timestamptz not null default now()
);

-- ---------- projects ----------
create table liveview.projects (
  id                       uuid primary key default gen_random_uuid(),
  customer_id              uuid not null references liveview.profiles(id) on delete restrict,
  project_name             text not null check (char_length(project_name) between 1 and 150),
  project_location         text not null check (char_length(project_location) between 1 and 200),
  project_type             text check (char_length(project_type) <= 80),
  built_up_area_sqft       integer check (built_up_area_sqft > 0),
  start_date               date,
  expected_completion_date date,
  progress_percentage      smallint not null default 0 check (progress_percentage between 0 and 100),
  status                   liveview.project_status not null default 'ACTIVE',
  viewing_start_time       time not null default '09:00',
  viewing_end_time         time not null default '17:00',
  timezone                 text not null default 'Asia/Kolkata',
  created_by               uuid references liveview.profiles(id),
  created_at               timestamptz not null default now(),
  updated_at               timestamptz not null default now(),
  constraint projects_dates_ck check (expected_completion_date is null or start_date is null or expected_completion_date >= start_date),
  constraint projects_hours_ck check (viewing_end_time > viewing_start_time)
);
create index projects_customer_idx on liveview.projects (customer_id);
create index projects_status_idx   on liveview.projects (status);

create table liveview.project_stages (
  id           uuid primary key default gen_random_uuid(),
  project_id   uuid not null references liveview.projects(id) on delete cascade,
  name         text not null check (char_length(name) between 1 and 80),
  position     smallint not null check (position between 1 and 50),
  status       liveview.progress_status not null default 'UPCOMING',
  started_on   date,
  completed_on date,
  unique (project_id, position),
  unique (project_id, name)
);
create unique index project_stages_one_active_uq on liveview.project_stages (project_id) where status = 'IN_PROGRESS';

-- ---------- photos ----------
create table liveview.project_photos (
  id           uuid primary key default gen_random_uuid(),
  project_id   uuid not null references liveview.projects(id) on delete cascade,
  stage_id     uuid references liveview.project_stages(id) on delete set null,
  storage_path text not null unique,
  caption      text not null check (char_length(caption) between 1 and 200),
  photo_date   date not null,
  taken_at     time,
  content_type text not null check (content_type in ('image/jpeg','image/png','image/webp')),
  size_bytes   integer not null check (size_bytes between 1 and 10485760),
  uploaded_by  uuid references liveview.profiles(id),
  created_at   timestamptz not null default now(),
  updated_at   timestamptz not null default now()
);
create index project_photos_project_date_idx  on liveview.project_photos (project_id, photo_date desc);
create index project_photos_project_stage_idx on liveview.project_photos (project_id, stage_id);

-- ---------- daily reports ----------
create table liveview.daily_reports (
  id                    uuid primary key default gen_random_uuid(),
  project_id            uuid not null references liveview.projects(id) on delete cascade,
  report_date           date not null,
  work_completed        text[] not null check (cardinality(work_completed) between 1 and 30),
  site_progress_summary text check (char_length(site_progress_summary) <= 1000),
  progress_percentage   smallint not null check (progress_percentage between 0 and 100),
  next_day_plan         text[] not null default '{}' check (cardinality(next_day_plan) <= 30),
  remarks               text check (char_length(remarks) <= 2000),
  created_by            uuid references liveview.profiles(id),
  updated_by            uuid references liveview.profiles(id),
  created_at            timestamptz not null default now(),
  updated_at            timestamptz not null default now(),
  constraint daily_reports_one_per_day_uq unique (project_id, report_date)
);

create table liveview.daily_report_manpower (
  id        uuid primary key default gen_random_uuid(),
  report_id uuid not null references liveview.daily_reports(id) on delete cascade,
  role      text not null check (char_length(role) between 1 and 60),
  headcount smallint not null check (headcount between 0 and 500),
  position  smallint not null default 1,
  unique (report_id, role)
);

create table liveview.daily_report_materials (
  id        uuid primary key default gen_random_uuid(),
  report_id uuid not null references liveview.daily_reports(id) on delete cascade,
  material  text not null check (char_length(material) between 1 and 100),
  quantity  numeric(12,2) not null check (quantity >= 0),
  unit      text not null check (char_length(unit) between 1 and 20),
  position  smallint not null default 1
);

create table liveview.daily_report_attachments (
  id           uuid primary key default gen_random_uuid(),
  report_id    uuid not null references liveview.daily_reports(id) on delete cascade,
  storage_path text not null unique,
  file_name    text not null check (char_length(file_name) between 1 and 200),
  content_type text not null check (content_type in ('application/pdf','image/jpeg','image/png')),
  size_bytes   integer not null check (size_bytes between 1 and 20971520),
  created_by   uuid references liveview.profiles(id),
  created_at   timestamptz not null default now()
);

-- ---------- inspections ----------
create table liveview.inspections (
  id              uuid primary key default gen_random_uuid(),
  project_id      uuid not null references liveview.projects(id) on delete cascade,
  stage           liveview.inspection_stage not null,
  status          liveview.progress_status not null default 'UPCOMING',
  inspection_date date,
  inspected_by    text check (char_length(inspected_by) <= 120),
  remarks         text check (char_length(remarks) <= 2000),
  created_by      uuid references liveview.profiles(id),
  updated_by      uuid references liveview.profiles(id),
  created_at      timestamptz not null default now(),
  updated_at      timestamptz not null default now(),
  unique (project_id, stage),
  constraint inspections_completed_date_ck check (status <> 'COMPLETED' or inspection_date is not null)
);

create table liveview.inspection_checklist (
  id            uuid primary key default gen_random_uuid(),
  inspection_id uuid not null references liveview.inspections(id) on delete cascade,
  item          text not null check (char_length(item) between 1 and 200),
  is_completed  boolean not null default false,
  remarks       text check (char_length(remarks) <= 500),
  position      smallint not null default 1
);
create index inspection_checklist_insp_idx on liveview.inspection_checklist (inspection_id, position);

create table liveview.inspection_photos (
  id            uuid primary key default gen_random_uuid(),
  inspection_id uuid not null references liveview.inspections(id) on delete cascade,
  storage_path  text not null unique,
  caption       text check (char_length(caption) <= 200),
  content_type  text not null check (content_type in ('image/jpeg','image/png','image/webp')),
  size_bytes    integer not null check (size_bytes between 1 and 10485760),
  created_by    uuid references liveview.profiles(id),
  created_at    timestamptz not null default now()
);
create index inspection_photos_insp_idx on liveview.inspection_photos (inspection_id);

-- ---------- cameras ----------
create table liveview.cameras (
  id                uuid primary key default gen_random_uuid(),
  project_id        uuid not null references liveview.projects(id) on delete cascade,
  camera_name       text not null check (char_length(camera_name) between 1 and 60),
  camera_identifier text not null check (char_length(camera_identifier) between 1 and 20),  -- e.g. 'CAM 01'
  position          smallint not null default 1,
  gateway_path      text not null unique check (gateway_path ~ '^[a-z0-9]{32}$'),         -- random, unguessable
  is_test_source    boolean not null default false,                                       -- labelled test pattern
  is_active         boolean not null default true,
  created_at        timestamptz not null default now(),
  updated_at        timestamptz not null default now(),
  unique (project_id, position),
  unique (project_id, camera_identifier)
);

-- Encrypted RTSP source (AES-256-GCM in the backend; key only in backend env). Never returned by any API.
create table liveview.camera_sources (
  camera_id         uuid primary key references liveview.cameras(id) on delete cascade,
  rtsp_ciphertext   bytea not null,
  rtsp_nonce        bytea not null,
  key_version       smallint not null default 1,
  updated_by        uuid references liveview.profiles(id),
  updated_at        timestamptz not null default now()
);

-- ---------- settings & audit ----------
create table liveview.app_settings (
  key        text primary key check (key ~ '^[a-z_]{2,50}$'),
  value      jsonb not null,
  updated_by uuid references liveview.profiles(id),
  updated_at timestamptz not null default now()
);

create table liveview.audit_logs (
  id          bigint generated always as identity primary key,
  actor_id    uuid,
  actor_role  liveview.app_role,
  action      text not null,              -- e.g. PHOTO_UPLOADED, CUSTOMER_DEACTIVATED, LOGIN_FAILED
  entity_type text not null,
  entity_id   text,
  project_id  uuid,
  details     jsonb not null default '{}',
  ip_address  inet,
  created_at  timestamptz not null default now()
);
create index audit_logs_project_idx on liveview.audit_logs (project_id, created_at desc);
create index audit_logs_actor_idx   on liveview.audit_logs (actor_id, created_at desc);

-- audit log is append-only
create function liveview.forbid_change() returns trigger language plpgsql as
$$ begin raise exception 'audit_logs is append-only'; end $$;
create trigger audit_logs_no_update before update or delete on liveview.audit_logs
  for each row execute function liveview.forbid_change();

-- updated_at maintenance (one trigger per table that has updated_at)
create function liveview.touch_updated_at() returns trigger language plpgsql as
$$ begin new.updated_at = now(); return new; end $$;
-- create trigger ... before update on liveview.<table> for each row execute function liveview.touch_updated_at();

-- ---------- access control ----------
revoke all on schema liveview from public, anon, authenticated;

-- backend role (password set out-of-band, stored only in Coolify secrets)
-- create role liveview_app login password '<set separately>' noinherit;
grant usage on schema liveview to liveview_app;
grant select, insert, update, delete on all tables in schema liveview to liveview_app;
grant usage on all sequences in schema liveview to liveview_app;
revoke update, delete on liveview.audit_logs from liveview_app;

-- RLS on every table; only the backend role has a policy
do $$ declare t text; begin
  for t in select tablename from pg_tables where schemaname = 'liveview' loop
    execute format('alter table liveview.%I enable row level security', t);
    execute format('create policy %I on liveview.%I for all to liveview_app using (true) with check (true)', t || '_backend', t);
  end loop;
end $$;

-- ---------- storage (private buckets, no client policies) ----------
insert into storage.buckets (id, name, public, file_size_limit, allowed_mime_types) values
  ('project-photos',     'project-photos',     false, 10485760, array['image/jpeg','image/png','image/webp']),
  ('inspection-photos',  'inspection-photos',  false, 10485760, array['image/jpeg','image/png','image/webp']),
  ('report-attachments', 'report-attachments', false, 20971520, array['application/pdf','image/jpeg','image/png']);
```

**Created by the backend in the same transaction as a new project:**

- **5 construction stages** from the Phase 1 pamphlet: Foundation, Plinth & floor base, Super structure, RCC frame, Plastering. All editable by the admin.
- **6 inspections**, all `UPCOMING`.

**Migrations** will live in `supabase/migrations/` as numbered SQL files and are applied only after your approval. The Supabase connection pooler accepting a custom role like `liveview_app` is to be confirmed against your project in Phase 3. If it doesn't, the fallback is a direct connection.

---

## 8. Security controls (spec §12) and where each lives

| Control | Implementation |
|---|---|
| Backend authentication | JWT signature + issuer + audience + expiry check on every request (Spring resource server) |
| Role-based access | Role read from `liveview.profiles` per request; `/api/admin/**` requires ADMIN |
| Project-level authorization / isolation | `ProjectAccessService`; child resources resolved through their project; 404 on foreign IDs |
| Inactive customers | `is_active` checked per request + Supabase ban + session revoke |
| Database | Own schema, RLS on, no anon/authenticated grants, least-privilege backend role |
| Storage | Private buckets, no client policies, signed URLs (10 min) after an ownership check |
| Uploads | Magic-byte type check, size limits (Spring + bucket), random file names, per-file results |
| Camera credentials | Encrypted at rest, pushed only to the internal gateway API, never in responses or logs |
| Streams | Short-lived scoped tokens + gateway auth webhook + server-side viewing hours |
| Rate limiting | Bucket4j: login, password change, uploads, stream tokens |
| CORS | Explicit origin allow-list from env |
| Errors | Safe envelope; details only in server logs (with a request ID) |
| Secrets | Env variables only (Coolify secrets); `.env*` git-ignored; `.env.example` with placeholders |
| Audit | `audit_logs`, append-only via trigger |
| Sessions | httpOnly + Secure + SameSite=Strict cookies, refresh rotation, CSRF token |
| XSS | React escaping; `dangerouslySetInnerHTML` banned by lint rule; strict Content-Security-Policy from nginx |

---

## 9. Testing plan and local tooling gaps

| Layer | Tools | Covers |
|---|---|---|
| Backend unit/slice | JUnit 5, Mockito, Spring MockMvc | Validation, services, viewing-hours logic (time-zone edges), error envelope |
| Backend integration and security | Spring Boot Test + **embedded PostgreSQL (zonky)** with the real migrations, forged/expired/foreign-signed JWTs | Auth, admin/customer authorization, **Customer A → Customer B denied**, inactive customer denied, admin APIs denied to customers, duplicate report (409), progress 0–100, upload type/size rejection, stream token denied outside hours, internal gateway auth rejects bad tokens |
| Storage | WireMock stub of the Supabase Storage API; plus a manual check against your real project | Signed URLs issued only after an ownership check; anonymous bucket access denied |
| Frontend | Vitest + React Testing Library | Login/logout, navigation, Home, photo filtering, report date selection, inspection accordion, admin forms |
| End-to-end | Playwright (desktop 1280 px, phone 390 px) | Full flows, no horizontal overflow, bottom nav on phones, visual comparison with the approved HTML screens |

**Tooling gaps and how they're handled:**

- **Maven:** the Maven Wrapper (`mvnw`) is committed. It downloads Maven on first run, so nothing needs installing.
- **Docker:** not installed. Docker isn't needed for the database tests, because embedded PostgreSQL replaces Testcontainers. **Without Docker Desktop I can write the Dockerfiles but can't build or verify them on this machine.** Either install Docker Desktop, or the first verified image build happens on Coolify.
- **psql / Supabase CLI:** not needed if you run the §7.1 SQL in the dashboard. The CLI can be run with `npx supabase` if you prefer.

Test results will be reported exactly as executed, with command output. Nothing is reported as passed without a run.

---

## 10. Repository layout and phase plan

```
opalzora/
├─ opalzora-live-view-app.html     (kept unchanged — approved design reference)
├─ images/                         (kept; brand assets copied into frontend/public)
├─ docs/                           (this plan, API docs, setup, CCTV, deployment, test report)
├─ frontend/                       (React + Vite + TS)
├─ backend/                        (Spring Boot, Maven Wrapper)
├─ supabase/migrations/            (numbered SQL, applied only after approval)
├─ gateway/                        (MediaMTX config template, no secrets)
├─ docker-compose.yml              (local dev: backend + frontend + gateway)
├─ .env.example                    (placeholders only)
└─ .gitignore                      (node_modules, target, dist, .env*, *.log)
```

| Phase | Work | "Done" means |
|---|---|---|
| **1** (this document) | RCA, UI analysis, architecture, schema proposal | You approve or adjust §11 |
| 2 | Add `.gitignore`; scaffold `frontend/`; move the CSS over unchanged; rebuild all five screens as components fed by a **typed local fixture** (dev only, clearly labelled, removed in Phase 4); login and change-password screens | `npm run build` passes; Playwright screenshots at 1280 / 390 px match the approved HTML; no horizontal overflow |
| 3 | Scaffold `backend/`; Supabase connection; JWT validation; login/logout/refresh/me/password; roles from `profiles`; error envelope; health | Auth and role tests pass; `mvnw verify` green |
| 4 | Apply approved migrations (after a final review); customers and projects APIs; `ProjectAccessService`; audit log; frontend wired to real data; fixture removed | Isolation tests pass (A vs B, inactive, admin-only) |
| 5 | Photos (upload with progress, edit, delete, signed URLs, stage filter); reports (create/edit, 409 on duplicates, attachments); inspections (status, checklist, photos, remarks) | Module tests + end-to-end flows pass |
| 6 | MediaMTX gateway, encrypted sources, stream tokens, auth webhook, status, player with honest states; test-pattern camera | Token/hours/denial tests pass; real-camera test **once hardware details arrive** |
| 7 | Admin dashboard (stats, customers, projects, photos, reports, inspections, CCTV, settings, activity); full end-to-end and security suites; Dockerfiles, compose, Coolify guide, `.env.example`, API docs, test report | All suites run and reported; production builds succeed |

After each phase: the app builds, tests run, and I list every file added or changed and why. Nothing is deployed and no migration is applied without your explicit go-ahead.

---

## 11. Decisions needed from you

| # | Decision | Recommendation |
|---|---|---|
| D1 | **Supabase access** for inspecting the existing project: run §7.1 yourself, or give me credentials via a local git-ignored `.env` | Either works. Never paste the service-role key into a commit or a shared chat. |
| D2 | How customers get their first password | **Admin sets a temporary password; customer must change it at first login** (no email dependency). Email invites need custom SMTP in Supabase. |
| D3 | Login through the backend with httpOnly cookies (§4.3), or `supabase-js` in the browser | **Backend + httpOnly cookies** |
| D4 | One project per customer, or several | **Allow several in the database; the UI shows a project switcher only when a customer has more than one** |
| D5 | Inspections: one per stage per project, or several per stage (e.g. reinforcement for footing, plinth beam, roof slab) | **One per stage for v1** (matches the approved design). Easy to extend later. |
| D6 | Does a daily report's progress % update the project's overall progress automatically? | **Yes:** saving the latest-dated report updates `projects.progress_percentage`; the admin can still override it. |
| D7 | Camera details: make/model, can the sub-stream be H.264, how the site reaches the internet, where the gateway runs | Needed before Phase 6's real-camera step |
| D8 | Install Docker Desktop locally? | Recommended, so Docker images are verified before Coolify |
| D9 | TypeScript or JavaScript for the frontend | **TypeScript** |
| D10 | Self-host the Lato font instead of Google Fonts | **Yes** (same look, no third-party request) |
| D11 | App tables in their own `liveview` schema | **Yes** |
| D12 | Domains for production (e.g. `liveview.<domain>`, `api.<domain>`, `stream.<domain>`) | Needed in Phase 7 |

---

## 12. Files changed in Phase 1

| File | Change | Why |
|---|---|---|
| `docs/phase-1-rca-and-plan.md` | Added | This RCA and plan. No other file was created, changed or deleted. |
