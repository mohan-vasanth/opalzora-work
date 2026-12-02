# Phase 3 report — Spring Boot backend and authentication

Status: **complete, awaiting your review.** Phase 4 has not been started.

- **Nothing applied to Supabase:** no database object was created or changed.
- **No deployment.**
- **No commits.**
- **No CCTV work.**

## 1. Pre-implementation review

| Input | Finding |
|---|---|
| Phase 1 plan, Phase 2 report | Followed: cookie sessions, roles from the database, 404 for foreign projects, `liveview` schema, private buckets |
| React frontend | The contract was taken from `frontend/src/api/types.ts` and `httpApi.ts`. The client needed three additions: CSRF token bootstrap, refresh-and-retry, and new error codes. No UI changes were needed. |
| **D1 Supabase inspection results** | **Not received.** They were not in the Phase 3 message or anywhere earlier. The existing Supabase objects therefore **could not be reviewed**, and the migrations remain **unapplied** files. Before they are applied, the D1 output must be compared with them (`supabase/README.md`, "Before applying"). |

**Plan followed:**
- Spring Boot 4.1.3 on Java 17.
- Supabase Auth behind an `IdentityProvider` interface.
- JWT verification: JWKS signature, issuer, audience, expiry, role and subject.
- Profile reloaded on every request.
- Server-side session revocation.
- One project-authorization gate.
- Tests run the real migration SQL on a local PostgreSQL 17, together with a local Supabase Auth stand-in that exercises the production HTTP and JWT code unchanged.

## 2. What was built

### Endpoints

| Endpoint | Access | Notes |
|---|---|---|
| `GET /api/auth/csrf` | public | Issues the `XSRF-TOKEN` cookie |
| `POST /api/auth/login` | public + CSRF | Generic `INVALID_CREDENTIALS` for wrong password, unknown email, deactivated account or missing profile. Rate-limited per IP and per email. |
| `POST /api/auth/refresh` | refresh cookie + CSRF | Rotates tokens; single-use refresh tokens |
| `POST /api/auth/logout` | CSRF | Revokes the session immediately; clears cookies; harmless without a session |
| `GET /api/auth/me` | signed in | User from the database |
| `PUT /api/auth/password` | signed in + CSRF | Re-checks the current password; server-side rules; ends every other session |
| `GET /api/projects` | signed in | Customer: own projects. Admin: all projects. |
| `GET /api/projects/{id}`, `/stages`, `/summary` | signed in + project access | Foreign or missing project → **404** (indistinguishable) and an audit entry |
| `GET /api/admin/audit-logs` | ADMIN (from the database) | Recent audit entries, filterable by project or actor |
| `GET /actuator/health` | public | `UP` / `DOWN` only, no details |

### Security controls

- **Cookies:**
  - `lv_at` (path `/api`) and `lv_rt` (path `/api/auth`).
  - Both HttpOnly, Secure and SameSite=Strict.
  - Tokens never appear in response bodies, JavaScript or logs.
- **Role and status from `liveview.profiles` on every request.** Token claims such as `user_role` or `app_metadata.role` are ignored (tested with a forged token). Deactivation or a role change applies on the very next request.
- **Immediate revocation:**
  - Sign-out records the session id.
  - A password change records the new session's own issue time and session id. Every older token (any device) is rejected, and Supabase is asked to end the other sessions.
  - Because the cut-off uses Supabase's own token times, no clock comparison between servers is involved.
- **First-login rule:** enforced in the backend (`403 PASSWORD_CHANGE_REQUIRED`), not only in the UI.
- **CSRF** on every state-changing request; **CORS** closed unless origins are listed.
- **Security headers** on every response:
  - `Content-Security-Policy: default-src 'none'`
  - `X-Frame-Options: DENY`
  - `nosniff`
  - `no-referrer`
  - `Cache-Control: no-store`
  - `X-Request-Id`
- **Error handling:** every error uses the envelope with a safe message and a request id. Stack traces, SQL and upstream messages never reach the client.
- **Database (migration 2):**
  - `anon` and `authenticated` have no access to `liveview`.
  - The backend connects as the least-privilege `liveview_app`.
  - RLS is on for all 16 tables.
  - The audit log is append-only (grant + trigger).
  - Buckets are private.
- **Secrets only from environment variables.** The app refuses to start with insecure cookies outside local/test, or with a non-https Supabase URL.

### Audit events

`LOGIN_SUCCEEDED`, `LOGIN_FAILED` (with reason; never the password), `LOGOUT`, `SESSION_REFRESH_FAILED`, `PASSWORD_CHANGED`, `PASSWORD_CHANGE_FAILED`, `PROJECT_ACCESS_DENIED`, `AUDIT_LOG_VIEWED`. Admin data actions (create customer, upload photo and so on) are added with those features in Phases 4–5.

## 3. Problems found by the tests and fixed

1. **CSRF was silently disabled for signed-in requests (serious).**
   - **Cause:** Spring Security's resource-server support exempts any request carrying a recognised bearer token from CSRF. That is safe for `Authorization` headers, but our token is in a cookie, which browsers send automatically.
   - **Effect:** every signed-in state-changing request (password change and all future admin actions) would have had no CSRF protection.
   - **Fix:** a dedicated `CookieJwtAuthenticationFilter`. Token verification is identical, and CSRF stays fully on.
   - **Regression test:** POST, PUT, PATCH and DELETE on every authenticated route without the header must return 403.
2. **A session opened in the same second as a password change survived it.** Token issue times have one-second precision. Fixed with the session-aware cut-off described above.
3. **An over-limit query parameter returned 500 instead of 400.** Fixed with a handler for that validation exception.
4. **An email with surrounding spaces (autofill) failed validation.** It is now trimmed before validation; passwords are never altered.

## 4. Test results (executed 2 Dec 2026)

### Backend — `mvnw clean verify`: **60 / 60 passed**, production jar built

| Class | Tests | Covers |
|---|---|---|
| `AuthFlowTest` | 15 | Customer and admin sign-in; cookie flags; email case/spaces; identical generic error for wrong password, unknown, inactive and no-profile accounts; validation; CSRF on login; per-email rate limit; `/me` reflects the database; sign-out revokes the session and replayed cookies fail; expired token → 401 then refresh; single-use refresh tokens; stale cookie never blocks sign-in; identity-provider outage → generic 503 |
| `FirstLoginPasswordTest` | 6 | Temporary password limited to me/password/logout; wrong current password; weak or unchanged password; successful change rotates the session, revokes the old token, signs out other devices, updates Supabase Auth; CSRF and sign-in required |
| `AuthorizationTest` | 9 | 401 on every protected endpoint; customer → admin API 403; admin reads the audit log; forged role claims ignored and a database role change applies immediately; deactivation signs out at once; foreign-key, wrong-issuer, wrong-audience, `alg:none` and garbage tokens rejected; no-profile token rejected; `Authorization` header ignored (cookie only); non-API paths closed |
| `ProjectIsolationTest` | 7 | Each customer lists only their own projects; A → B's project, summary or stages → 404 identical to a missing id; malformed ids safe; own summary fields correct; empty project; admin sees all; reassignment moves access at once |
| `CsrfCorsHeadersTest` | 6 | CSRF cookie attributes; missing or forged token refused; **no signed-in route exempt from CSRF**; unlisted origin refused; listed origin allowed with credentials; security headers |
| `ErrorHandlingTest` | 7 | Malformed JSON; wrong content type; unknown route; wrong method; invalid parameter; public health without details; request id echo (unsafe ids replaced) |
| `DatabaseSecurityTest` | 7 | anon/authenticated denied; RLS on every table; backend role cannot update, delete or truncate the audit log; trigger blocks even privileged changes; backend role cannot create or drop tables or read `auth`; buckets private; constraints (0–100 %, one report per day, lower-case email) |
| `PasswordPolicyTest`, `RateLimiterTest` | 3 | Password rules; rate-limit windows |

The production jar was checked: it contains no test classes, test data or embedded database.

### Frontend

| Check | Result |
|---|---|
| Typecheck, lint | Pass |
| Unit tests (`vitest`) | **43 / 43** (4 new: CSRF bootstrap, stale-CSRF retry, refresh-and-retry, no refresh after failed sign-in) |
| **Integration** (`npm run test:integration`): real backend + React in API mode, Chrome, 1280 px and 390 px | **17 passed, 1 skipped by design.** The forced-password test changes the account and runs once per run, on desktop. |
| Phase 2 regression (`npm run test:e2e`, demo mode, 5 sizes) | **30 / 30** |
| Production build + scan | Pass: no demo data, keys or test passwords in the bundle |

**Integration tests cover:**
- Customer sign-in shows only their own projects, from the database.
- Cookies are HttpOnly, Secure and SameSite=Strict, and invisible to `document.cookie`.
- Same generic message for a wrong password and a deactivated account.
- Admin sees all projects.
- Browser `fetch` of another customer's project → 404, and of the admin API → 403.
- A request without the CSRF header is refused.
- An expired access cookie is renewed silently; with no refresh cookie, the user goes back to sign-in.
- Sign-out ends the session.
- Full first-login password change; the old password then fails and the new one works.

## 5. Known limitations and next steps

- **D1 results are still needed** before any migration is applied. Real Supabase behaviour still has to be confirmed at first connection to your project: JWKS keys, `sb_secret_` admin calls, and pooler support for the custom role. The local stand-in follows Supabase's documented API but is not Supabase.
- **Rate limiting is in-memory.** It is correct for one backend instance; several instances would need a shared store.
- **Photos, reports, inspections and cameras APIs are not built yet** (Phases 4–6). In real-API mode those tabs show the designed error state; demo mode is unchanged.
- **The first admin is created by SQL** (`supabase/README.md`, step 4). Customer creation with temporary passwords comes in Phase 4.
- **Docker** is approved (D8) but not installed on this machine yet. Nothing in Phase 3 needed it.

## 6. Files created or modified

**Modified (frontend API client only; no UI components touched):**

| File | Why |
|---|---|
| `frontend/src/api/httpApi.ts` | CSRF token bootstrap; refresh-and-retry once on expiry; stale-CSRF retry; new error codes |
| `frontend/src/api/errors.ts` | New codes `PASSWORD_CHANGE_REQUIRED`, `CSRF_INVALID`, `SERVICE_UNAVAILABLE`, `METHOD_NOT_ALLOWED`, with safe messages |
| `frontend/src/api/httpApi.test.ts` | Tests for the above |
| `frontend/package.json` | `test:integration` script |
| `frontend/README.md` | Integration-test command |

**Created:**

| File | Purpose |
|---|---|
| `frontend/playwright.integration.config.ts` | Starts the backend harness and the React app (API mode) |
| `frontend/tests/integration/auth.integration.spec.ts` | Frontend ↔ backend integration tests |
| `supabase/migrations/20261202120000_liveview_schema.sql` | Schema (**for review, not applied**) |
| `supabase/migrations/20261202120100_liveview_security.sql` | Grants, RLS, private buckets (**for review, not applied**) |
| `supabase/README.md` | Review and apply guide, Auth settings, first admin, verification, rollback |
| `backend/pom.xml`, `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties` | Maven build and wrapper |
| `backend/.env.example` | Environment variables (placeholders only) |
| `backend/README.md` | How to run, how auth works, layout |
| `backend/src/main/resources/application.yml` | Configuration from environment variables |
| `backend/src/main/java/com/opalzora/liveview/LiveViewApplication.java` | Entry point |
| `…/config/AppProperties.java`, `SecurityConfig.java`, `StartupSafetyCheck.java`, `ClockConfig.java` | Settings, security chain, JWT verification, CORS, start-up guards |
| `…/common/ApiResponse.java`, `ApiException.java`, `ErrorCode.java`, `GlobalExceptionHandler.java`, `RequestIdFilter.java` | Envelope and errors |
| `…/security/CookieJwtAuthenticationFilter.java`, `CookieBearerTokenResolver.java`, `ProfileJwtConverter.java`, `LiveViewPrincipal.java`, `LiveViewAuthentication.java`, `AuthCookies.java`, `PasswordChangeRequiredFilter.java`, `SecurityErrorWriter.java`, `RateLimiter.java`, `RevokedSessionRepository.java` | Authentication, session and first-login enforcement |
| `…/auth/AuthController.java`, `AuthService.java`, `AuthDtos.java`, `PasswordPolicy.java` | Auth endpoints |
| `…/auth/idp/IdentityProvider.java`, `SupabaseIdentityProvider.java`, `IdpException.java` | Supabase Auth client |
| `…/profile/Profile.java`, `ProfileRepository.java`, `Role.java` | Profiles |
| `…/project/ProjectController.java`, `ProjectAccessService.java`, `ProjectRepository.java`, `ProjectDtos.java` | Project reads and the authorization gate |
| `…/audit/AuditService.java`, `AuditAction.java`, `AdminAuditController.java` | Audit log |
| `…/settings/SettingsService.java` | Company contact from `app_settings` |
| `backend/src/test/java/…/support/LocalDatabase.java`, `FakeSupabaseAuth.java`, `TestHttp.java`, `IntegrationTestBase.java` | Test infrastructure (test-only) |
| `backend/src/test/java/…/TestLiveViewApplication.java` | Local harness launcher (test-only) |
| `backend/src/test/java/…` 9 test classes | Tests listed in section 4 |
| `backend/src/test/resources/db/supabase-stub.sql`, `seed-test.sql` | Test-only database stub and labelled test data |
| `docs/phase-3-report.md` | This report |
