# Phase 2 report — React + Vite + TypeScript frontend

Status: **complete, awaiting your review.** Phase 3 (backend) has not been started. No database, storage or deployment was touched.

## What was built

- **Approved design carried over unchanged.** The CSS (21 KB) and the 22-icon sprite were extracted from `opalzora-live-view-app.html` by script, not retyped. The only change in `opalzora.css` is the path of the closing-banner image.
- **All five screens** (Home, Live CCTV, Photos, Reports, Inspections) rebuilt as React components with the original class names. They read data through a typed API layer (`src/api/types.ts`) that matches the Phase 1 API design.
- **Additions requested, built from existing components:**
  - **Home:** project name, start date, expected completion, overall progress bar (with current stage), and stage tracker for any number of stages.
  - **Photos:** construction-stage filter chips and an "All dates" chip; viewer shows date, time and stage.
  - **Reports:** overall progress (D6), remarks and attachments sections.
  - **Inspections:** three-state status (Completed / In progress / Upcoming); checklist items not yet done shown as open circles.
  - **Sign-in:** generic error messages, password field cleared on failure.
  - **Change password:** forced on first login (D2), live rule checklist.
  - **Header:** account menu (change password, sign out).
  - **Project switcher:** shown only when a customer has more than one project (D4).
  - **Every screen:** loading, empty and error states.
- **No fake LIVE.**
  - The LIVE badge appears only after the video element is actually playing a real (non-test) source.
  - A watchdog switches to "Reconnecting" if the picture stops moving.
  - Test sources say **"Test video"**.
  - Outside viewing hours, no stream is requested.
  - The Home camera card shows the latest site **photo**, labelled "LATEST PHOTO · date", with an honest camera-status pill.
- **No demo data as customer data.**
  - Demo data runs only with `--mode demo`, behind a "DEMO MODE" banner, with names like "Demo Customer".
  - The production build is scanned after each build: it contains no demo data, demo text or demo images.
- **Self-hosted Lato** (D10). The production build makes no requests to Google Fonts.
- **Security groundwork:**
  - Session via httpOnly cookies (no tokens in JavaScript).
  - CSRF header on state-changing requests.
  - IDs URL-encoded in API paths.
  - Unknown server error codes are never shown to users.
  - Lint rule bans `dangerouslySetInnerHTML` and `innerHTML`.
- **Real-API mode** (`npm run dev` / production build) calls `/api/...`. It will show the sign-in screen with a "unable to reach" message until the Phase 3 backend exists. That is expected.

## Test results (executed 2 Dec 2026)

| Check | Command | Result |
|---|---|---|
| Typecheck | `npx tsc -b` | Pass (0 errors) |
| Lint | `npx eslint .` | Pass (0 problems) |
| Unit and component tests | `npx vitest run` | **39 / 39 passed** (5 files) |
| Responsive end-to-end | `npx playwright test` (Chrome; 1280, 1024, 768, 390, 360 px) | **30 / 30 passed** |
| Production build | `npm run build` | Pass: JS 316.7 KB (98.2 KB gzip), CSS 50.0 KB |
| Demo build | `npm run build:demo` | Pass |
| Production bundle scan | node script | No demo data, no demo images, no Google Fonts calls |

**Unit tests cover:**
- Time-zone-safe dates.
- Viewing-hour edges at 08:59, 09:00, 16:59 and 17:00 IST.
- HTTP client: CSRF header, 401 handling, error mapping, ID encoding, network errors.
- LIVE indicator rules:
  - outside hours, no stream requested;
  - offline;
  - LIVE only after the video plays;
  - test source never shows LIVE;
  - backend refusal;
  - error and retry;
  - error after playing.
- Sign-in: validation, wrong password, success, sign-out.
- Forced password change; password rules.
- Navigation between all five screens.
- Project switcher hidden for one project, shown for two.
- Home data, photo filters and viewer, report date switching, inspections accordion.

**End-to-end tests, at each of the 5 sizes:**
- All five screens: no horizontal scrolling; nav at the top on laptops and fixed to the bottom on phones; nav touch targets at least 44 px.
- Test video plays in real Chrome with the "Test video" badge, never "Live".
- Outside hours shows the message and no video element.
- Photo filter and viewer work.
- Sign-in and forced-password screens render correctly.
- Project switcher works.

Screenshots for review are saved in `frontend/tests/screenshots/<viewport>/` (git-ignored).

**Issues found and fixed during testing:**
- Demo-only text reached the production bundle (fixed by build-time gating).
- `<ol>` markup was invalid in the stage tracker.
- A nested progress bar on the Reports screen.
- The end-to-end test config was missing DOM types.

## Known limitations (for later phases)

- No backend yet: real sign-in and data arrive in Phase 3/4.
- The HLS player path is unit-tested with a mocked stream. Real HLS/WebRTC playback is verified in Phase 6 with the gateway's test stream.
- `hls.js` is a 578 KB lazy chunk, downloaded only when an HLS stream plays. Phase 6 can switch to its lighter build.
- Admin dashboard is Phase 7.

## Files created or modified

Outside `frontend/`:

| File | Change | Why |
|---|---|---|
| `.gitignore` | Created | Keep `node_modules`, builds, test output and all `.env*` files (except `.env.example`) out of git |
| `docs/phase-2-report.md` | Created | This report |

Nothing else outside `frontend/` changed. `opalzora-live-view-app.html`, the brochure files and `images/` are untouched.

Inside `frontend/` (all new):

| File | Purpose |
|---|---|
| `package.json`, `package-lock.json` | Pinned dependencies and scripts |
| `tsconfig.json`, `tsconfig.app.json`, `tsconfig.node.json` | TypeScript (strict) |
| `vite.config.ts` | Vite, `/api` dev proxy, Vitest config |
| `eslint.config.js` | Lint rules incl. the XSS ban |
| `playwright.config.ts` | Responsive tests on installed Chrome, 5 viewports |
| `index.html`, `public/favicon.png` | App entry, favicon from the logo |
| `README.md` | How to run and test |
| `src/main.tsx`, `src/App.tsx` | Bootstrap, fonts, routes, legacy `#hash` redirects |
| `src/config.ts` | Public company contact (sign-in help) |
| `src/styles/opalzora.css` | **Approved CSS, verbatim** (one image path changed) |
| `src/styles/additions.css` | New states and screens using the approved tokens |
| `src/assets/brand/opalzora-logo.png`, `finished-home.jpg` | Brand assets (copied from `images/`) |
| `src/api/types.ts`, `errors.ts`, `httpApi.ts`, `index.ts` | API contract, errors, real client, source selection |
| `src/app/ApiContext.tsx`, `AuthContext.tsx`, `ProjectContext.tsx` | Data source, session, project selection |
| `src/layout/Layouts.tsx` | Auth guard, forced password change, customer shell, project switcher |
| `src/components/IconSprite.tsx` | 22 approved icons (extracted) |
| `src/components/ui.tsx`, `Header.tsx`, `NavBar.tsx`, `Brand.tsx`, `Photos.tsx`, `DayChips.tsx` | Shared components |
| `src/live/LivePlayer.tsx`, `testPattern.ts` | Camera player with honest states; demo-only test pattern |
| `src/lib/time.ts`, `useAsync.ts` | Time-zone-safe formatting, data loading |
| `src/pages/HomePage.tsx`, `LivePage.tsx`, `PhotosPage.tsx`, `ReportsPage.tsx`, `InspectionsPage.tsx`, `LoginPage.tsx`, `ChangePasswordPage.tsx` | Screens |
| `src/demo/demoApi.ts`, `src/demo/images/*.jpg` (13) | Labelled demo data (demo mode only) |
| `src/test/setup.ts`, `render.tsx` | Test setup and helpers |
| `src/lib/time.test.ts`, `src/api/httpApi.test.ts`, `src/live/LivePlayer.test.tsx`, `src/pages/auth.test.tsx`, `src/pages/screens.test.tsx` | Unit and component tests |
| `tests/e2e/responsive.spec.ts` | Responsive end-to-end tests |
