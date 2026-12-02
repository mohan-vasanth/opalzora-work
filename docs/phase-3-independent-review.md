# Phase 3 — Independent Code and Security Review

Status: **review complete. No application code, SQL, configuration, database or Supabase object was changed.** This file and `docs/phase-3-remediation-plan.md` are the only files written. Nothing was committed, pushed or deployed. Phase 4 has not been started.

Review date: 2 December 2026.

Evidence labels used throughout:
- **VERIFIED:** confirmed by reading the code and/or reproducing the behaviour.
- **PARTIALLY VERIFIED:** the code facts are confirmed; the impact depends on something outside the code.
- **NEEDS MORE INVESTIGATION:** depends on information not available yet (D1 results, Supabase platform behaviour).
- **FALSE POSITIVE:** claimed, but disproved.
- **UNVERIFIED:** not checked, or could not be checked safely.

---

## 1. Executive summary

**Verified strengths:**
- No CRITICAL or HIGH vulnerability was found.
- Authentication, CSRF, database-backed roles and customer isolation hold up under code review, the test suites and direct runtime probing (16 route-bypass attempts all refused).

**Problems found:**
- **One MEDIUM issue is confirmed at runtime (F-01):** signing out after the access cookie has expired leaves the Supabase session usable.
- **Three more MEDIUM risks (F-02, F-03, F-04)** concern how the backend and migrations will interact with your real Supabase project. They can't be settled without the D1 inspection results, which have **still not been received**.
- **Eleven LOW issues** are verified or partly verified.
- **One reviewer claim (JWKS timeouts) is a false positive.**

**Provisional decision: CONDITIONALLY APPROVED.** The conditions are in §16; the final decision follows the approved remediation.

## 2. Project state at review start

| Item | Value |
|---|---|
| Branch | `login/design` |
| Latest commit | `09618ad` "first commit" (README only), equal to `origin/main` |
| Tracked files modified | none |
| Uncommitted work | all of Phases 1–3: `backend/`, `frontend/`, `supabase/`, `docs/`, `images/`, brochure files, `.gitignore` (all untracked) |
| Ignored outputs present | `backend/target/`, `frontend/{node_modules,dist,dist-demo,test-results,tests/screenshots}` |
| Pre-existing user changes | none found; nothing was overwritten |

## 3. Files inspected

| File / area | Present |
|---|---|
| `docs/phase-1-rca-and-plan.md`, `docs/phase-2-report.md`, `docs/phase-3-report.md` | yes |
| `supabase/README.md`, `supabase/migrations/20261202120000_liveview_schema.sql`, `…120100_liveview_security.sql` | yes |
| `backend/README.md`, `backend/pom.xml`, `backend/src/main/resources/application.yml`, `backend/.env.example` | yes |
| `backend/src/main/java/**`: 36 classes in config, security, auth, auth/idp, project, profile, audit, settings, common | yes |
| `backend/src/test/**`: 9 test classes, 5 support/harness classes, 2 SQL resources | yes |
| `frontend/src/api/httpApi.ts`, `errors.ts`, `app/AuthContext.tsx`, `layout/Layouts.tsx`, tests | yes |

No file named in the brief was missing.

**Method:**
1. My own reading of the code.
2. An unanchored reviewer agent given only the code, with no conclusions, read-only.
3. Runtime probes against the local disposable harness.
4. Bytecode inspection of Spring Security 7.1.3 for one library-behaviour claim.
5. Configuration keys checked against Spring Boot 4.1.3 metadata.

## 4. Architecture review (VERIFIED)

- **Requests:** React calls same-origin `/api`. Spring Boot's filter chain runs `RequestIdFilter` → CORS → **CSRF** → `CookieJwtAuthenticationFilter` (token only from the HttpOnly cookie) → authorization (`/api/admin/**` needs ADMIN, `/api/**` needs a signed-in user, everything else is denied) → `PasswordChangeRequiredFilter` → controllers.
- **Sign-in and passwords** are handled by Supabase Auth through `SupabaseIdentityProvider`, server-side only.
- **Data access** uses Spring JDBC as the least-privilege role `liveview_app`.
- **Project access** goes through a single gate, `ProjectAccessService.requireReadable`.
- **Errors** use one envelope via `GlobalExceptionHandler` and `SecurityErrorWriter`.
- **Configuration:** every security-relevant key in `application.yml` exists in Boot 4.1.3 metadata, so none is silently ignored.
- **No default password:** Boot's "generated security password" never appears in the logs.

## 5. Authentication review

| Requirement | Finding | Evidence |
|---|---|---|
| Credential validation | Done by Supabase password grant; the returned JWT is re-verified before use | `AuthService.login`, tests |
| HttpOnly / Secure / SameSite | `lv_at` (Path=/api) and `lv_rt` (Path=/api/auth): HttpOnly, Secure, SameSite=Strict | `AuthCookies.add`; backend tests; browser test with `document.cookie` |
| Session expiry and refresh | Access cookie Max-Age equals the token lifetime; refresh rotates tokens; refresh tokens are single-use | tests |
| Sign-out | **Normal case works. Gap: F-01 (expired or missing access cookie).** | runtime probe |
| Password change | Works, with gaps on partial failure (F-07) | code |
| Forced first-login change | Enforced on the server from the database flag | `PasswordChangeRequiredFilter`, tests |
| Inactive users | Refused at login (generic message) and on the next request | tests |
| Generic login errors | Same body for wrong password, unknown email, inactive account and no profile. Timing differs slightly (F-13). | tests, code |
| Token validation | Signature (ES256/RS256 via JWKS), issuer, audience, `role=authenticated`, `sub`, exp/nbf with 30 s skew, on every request | `SecurityConfig.jwtDecoder`, tests |
| Roles from the database | Yes. Forged claims (`user_role`, `app_metadata.role`, etc.) are ignored, and a database role change applies on the next request. | `ProfileJwtConverter`, test |

## 6. Authorization review (VERIFIED)

- **Exactly two roles:** `ADMIN` and `CUSTOMER` (Java enum `Role`, DB enum `liveview.app_role`). The only role rule is `hasRole("ADMIN")` on `/api/admin/**`.
- **Admin endpoints:** the only one is `GET /api/admin/audit-logs`. Customers get 403.
- **Customer endpoints** (`/api/projects/**`) allow both roles by design: customers see their own projects, admins see all. No customer-only endpoint exists. *INFO: intentional; if admins should not use the customer portal, that is a product decision.*
- **Runtime probes (customer A, all refused):**
  - `/api/%61dmin/…` → 403
  - trailing slash → 403
  - `//api/admin…` → 400
  - `;params` → 400
  - `/./` → 403
  - `../` → 403
  - `/API/…` → 401 (denied, not routed)
  - HEAD → 403

## 7. Customer data isolation (VERIFIED)

- **SQL-level filtering:** customer queries filter on `customer_id` in the SQL (`ProjectRepository.findForCustomer`, `listForCustomer`). Stage and summary queries run only after the gate passes.
- **Foreign or missing projects:** return 404 with the same message as a non-existent id, and record `PROJECT_ACCESS_DENIED`.
- **Probes against B's project (all 404, or 400 from the firewall):** upper-case UUID, trailing slash, `/summary`, `;x/stages`, and `%7B…%7D`.
- **Multiple projects per customer:** listed correctly. Reassigning a project moves access immediately.

## 8. CSRF and CORS review (VERIFIED)

**CSRF set-up:**
- Spring `CookieCsrfTokenRepository` (readable `XSRF-TOKEN`, Secure, SameSite=Strict, Path=/) with the SPA request handler.
- There is no `ignoringRequestMatchers`, and `oauth2ResourceServer()` is not used. That component used to exempt cookie-token requests from CSRF; it was removed in Phase 3. The cookie authentication filter runs **after** `CsrfFilter`.

**State-changing routes:**

| Route | Auth | CSRF | Evidence |
|---|---|---|---|
| `POST /api/auth/login` | public | required | test `loginRequiresCsrfToken`, integration |
| `POST /api/auth/refresh` | refresh cookie | required | all non-GET methods are covered by the CSRF filter; frontend sends the header |
| `POST /api/auth/logout` | public | required | test `stateChangingRequestsNeedTheMatchingCsrfHeader`, integration |
| `PUT /api/auth/password` | signed in | required | tests; runtime probe: POST, PUT, PATCH and DELETE without the header → 403 `CSRF_INVALID` |

**No other state-changing routes exist** (actuator exposes `health` only, GET). Future admin routes are automatically covered: the regression test `signedInRequestsAreNeverExemptFromCsrf` sends POST, PUT, PATCH and DELETE to authenticated paths without the header and expects 403.

**CORS and headers:**
- CORS is closed by default; only listed origins may send credentials (tested both ways).
- *INFO:* if `*` were configured together with credentials, Spring would fail at request time rather than at start-up.
- Security headers present: CSP `default-src 'none'; frame-ancestors 'none'`, `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`, `X-Request-Id`. HSTS is added only on HTTPS requests, so it must be verified behind the production proxy (UNVERIFIED).

## 9. Rate limiting review (VERIFIED code; platform part NEEDS MORE INVESTIGATION)

| Question | Answer |
|---|---|
| Storage | **Application memory** (`RateLimiter`, `ConcurrentHashMap`, fixed windows) |
| Restart | Limits reset on restart |
| Multiple instances | Each instance counts separately, so the effective limit is N × the configured limit. Not acceptable as the only control for multi-instance production. |
| Applied to | Sign-in (per IP 30 / 15 min and per email 8 / 15 min), refresh (per IP 120 / 15 min), password change (per user 5 / 15 min) |
| Bypass with many IPs | Per-IP limits can be avoided; each IPv6 address counts separately (F-11). The per-email limit still applies. |
| Bypass with many sessions | Password change is per user, not per session, so no bypass |
| Targeted lockout | **Yes (F-08):** anyone can block a chosen email for 15 min with 8 failed attempts. The existing test `repeatedFailuresForOneEmailAreRateLimited` shows the correct password being refused afterwards. |
| Shared Supabase budget | **F-02:** all Supabase Auth calls come from the backend's single IP, so Supabase's per-IP limits apply to all customers together |

**Assessment:** acceptable for a single-instance deployment once F-08 is fixed and the Supabase limits are confirmed (F-02). For a multi-instance production deployment it needs a shared store, which would require separate approval because it adds a dependency.

## 10. Audit log review

| Question | Answer | Evidence |
|---|---|---|
| Can the app (customers or admins) update or delete rows? | **No.** No API exists, and `liveview_app` has UPDATE, DELETE and TRUNCATE revoked. A `BEFORE UPDATE OR DELETE` trigger raises an error for every role. | migration lines 49 and 249; `DatabaseSecurityTest` |
| Can admin users modify it? | Not through the application. ADMIN is an app role, not a database role. | code |
| Is it truly immutable? | **No (F-10).** The table owner (`postgres`, used by the Supabase dashboard) can TRUNCATE (row triggers don't fire), disable the trigger or drop the table. `liveview_app` can insert rows with any `created_at`. | migration; the test helper itself truncates as superuser |
| Sensitive values | No passwords, tokens or keys in details. Verified by test and a log scan of the full test run (0 hits for tokens, test passwords, keys). `LOGIN_FAILED` stores the typed email and IP (personal data; no retention period). | tests |
| Events recorded | `LOGIN_SUCCEEDED`, `LOGIN_FAILED`, `LOGOUT`, `SESSION_REFRESH_FAILED`, `PASSWORD_CHANGED`, `PASSWORD_CHANGE_FAILED`, `PROJECT_ACCESS_DENIED`, `AUDIT_LOG_VIEWED` | `AuditAction` |
| Write failures | Logged but swallowed: the request still succeeds without an audit row | `AuditService.record` |

The Phase 3 report's phrase "append-only (grant + trigger)" is true for the application role only; this review corrects it.

## 11. Supabase migration review (not executed)

| Area | Finding |
|---|---|
| Scope | Only the `liveview` schema, the `liveview_app` grants and three `storage.buckets` rows. No `public`-schema objects, no changes to existing data. |
| Failure behaviour | Each file runs in `begin … commit`. Most `create` statements fail on conflict, which rolls everything back (safe). |
| **Re-use of existing objects (F-03)** | `create schema if not exists liveview` (line 21) builds inside an existing schema. Buckets use `on conflict (id) do nothing` (line 67), so an existing **public** bucket with the same id stays public. |
| Storage policies (F-03) | No protection against permissive `storage.objects` policies that may already exist |
| Supabase Auth link | `profiles.id → auth.users(id) on delete cascade`. But `projects.customer_id` is `on delete restrict` and the `*_by` columns are NO ACTION, so deleting such a user in the dashboard fails (INFO, protects data). |
| RLS | Enabled on all 16 tables, with one policy each allowing only `liveview_app` |
| Grants | All revoked from public, anon and authenticated. Least privilege for `liveview_app`. No default privileges, so future tables need explicit grants (INFO, deliberate). |
| PUBLIC privileges | `liveview_app` still inherits whatever the existing database grants to PUBLIC (F-14; needs D1) |
| Functions and triggers | `search_path=''` set; touch triggers are missing on `camera_sources` and `app_settings` even though the header says every `updated_at` table has one (INFO) |
| Existing data | No existing rows are modified. Safe in principle, but **must be re-checked against D1** before applying. |

## 12. Phase 2 regression review (VERIFIED)

- **UI untouched:** no component, page, layout, style or app file changed after 16:22 (Phase 2). Phase 3 changed only `src/api/httpApi.ts`, `errors.ts` and `httpApi.test.ts`.
- **Regression suite:** 30/30 passed (newly executed), covering:
  - login, project switcher, Home;
  - photos stage filter and viewer;
  - password screen, sign-out screen;
  - all five screens at 1280 / 1024 / 768 / 390 / 360 px with no horizontal overflow, bottom navigation on phones and 44 px touch targets;
  - test-video badge, never "Live".
- **Demo separation:** the production bundle (17 files) contains no demo strings, demo images, keys, Supabase URL or test passwords.

## 13. Actual test results

| Suite | Status | Result | Source |
|---|---|---|---|
| Backend (`mvnw clean verify`) | Executed in this review | **60 / 60 pass**, 0 failures, 0 errors, 0 skipped; jar built | surefire XML (9 files) + `review-backend-test.log` |
| Backend log scan | Executed | 0 occurrences of tokens (`eyJ`), test passwords, keys or the generated-password line | same log |
| Frontend unit (`vitest`) | Executed | **43 / 43 pass** (5 files) | `review-vitest.json` |
| Frontend production build | Executed | Pass (JS 317.71 kB) | `review-build.log` |
| Browser integration (real backend, disposable harness) | Executed | **17 pass, 0 fail, 1 skipped**. Skipped: phone run of "first login forces a password change"; it changes the account password, so it runs once per run (desktop). | `review-pw-integration.json` |
| Phase 2 regression (demo mode) | Executed | **30 / 30 pass** | `review-pw-demo.json` |
| Runtime probes | Executed | 16 route and CSRF probes behaved as expected; **1 finding reproduced (F-01)** | probe script in scratchpad |
| Real Supabase | **Not executed** | No credentials or D1; forbidden by the brief | — |

Safety: before running, I confirmed the only password-changing test uses an embedded PostgreSQL created per run and an in-memory Auth stand-in, so it touches no persistent account. Report files are in the session scratchpad, not the repo.

## 14. Security findings

Severity counts: CRITICAL 0, HIGH 0, MEDIUM 4, LOW 11, plus INFO items and 1 false positive.

### F-01 — MEDIUM — VERIFIED (reproduced): sign-out with an expired or missing access cookie leaves the session alive

- **Where:**
  - `backend/.../auth/AuthController.java` `logout` reads only `lv_at` (line 71).
  - `backend/.../auth/AuthService.java` `logout` returns early when the token is null (line 126) and silently ignores an expired token (line 138).
- **Root cause:**
  1. The browser deletes `lv_at` when its Max-Age ends, which equals the token lifetime (`AuthCookies.write`).
  2. Sign-out is `permitAll` and in the frontend's `NO_REFRESH` set, so no refresh happens first.
  3. With no usable access token, the backend never calls Supabase `/logout` and never writes `revoked_sessions`.
  4. The `lv_rt` refresh cookie **is** sent to `/api/auth/logout` (its path is `/api/auth`) but is ignored.
- **Observed:** after an idle hour, the user signs out. A refresh token captured before the sign-out still returns 200 from `/api/auth/refresh`. After a normal sign-out, the same replay gets 401.
- **Impact:** only the current session is affected; other sessions are unaffected by design. An attacker who had already stolen the refresh token (HttpOnly, so this needs malware, a copied browser profile or similar) keeps access indefinitely. Supabase refresh tokens do not expire unless session time-boxing is configured (UNVERIFIED for your project). The user believes they are signed out.
- **Related (part of F-09):** Supabase sign-out failures are swallowed, and revocation rows are purged one day after the *access* token's expiry, not the session's.
- **RCA and fix:** remediation plan R1.

### F-02 — MEDIUM — PARTIALLY VERIFIED: one server IP shares Supabase's per-IP Auth limits for all customers

- **Verified:** every Supabase Auth call (sign-in, refresh, logout, two sign-ins per password change) comes from the backend. The app allows 30 sign-ins and 120 refreshes per IP per 15 min.
- **Unverified:** Supabase's per-IP limits for your project (defaults are believed to be about 30 sign-ins and 150 refreshes per 5 min), and whether Supabase honours a forwarded client IP for server calls.
- **Risk:** one attacker IP using up the shared budget (failed logins or junk refreshes) would make sign-in and refresh fail for every customer. A failed refresh signs everyone out of the UI. The `RateLimiter` comment calling Supabase "a second layer" is wrong.
- **Plan:** R7.

### F-03 — MEDIUM — VERIFIED (code); impact depends on D1: migrations reuse existing objects and don't protect storage

- **Where:** `supabase/migrations/20261202120000_liveview_schema.sql:21` (`create schema if not exists`); `…120100_liveview_security.sql:61–67` (bucket insert `on conflict do nothing`). No `storage.objects` safeguard.
- **Risk:**
  - An existing `liveview` schema, or another owner, would be reused silently.
  - An existing public `project-photos` bucket stays public.
  - An existing permissive `storage.objects` policy, such as `to authenticated using (true)`, would let any Supabase user read project photos with the publishable key.
- **Plan:** R6 (needs separate migration approval).

### F-04 — MEDIUM — NEEDS MORE INVESTIGATION: trust boundary if the Supabase project is shared with another application

- **Facts:**
  - A customer's `lv_at` is a normal `authenticated` Supabase token, project-wide. The customer can see it in their own browser developer tools.
  - Deactivating a customer (`is_active=false`) is enforced only by this backend. Nothing tells Supabase.
  - Auth settings (sign-ups, token lifetime) are project-wide.
- **Risk:** if the project also hosts other data with `authenticated` policies, or other users, these become cross-application issues. The password-change `signOut(OTHERS)` would also sign people out of the other app. Whether this applies depends on D1.
- **Plan:** R8 (decision).

### LOW findings

**F-05 — LOW — VERIFIED (code; not reproduced, needs fault injection): sign-out doesn't clear cookies if revocation throws**
- **Where:** `AuthController.logout`. `cookies.clear(res)` runs only if `auth.logout` returns. A database error in `RevokedSessionRepository.revoke` gives 500 with the cookies kept.
- **Plan:** R2.

**F-06 — LOW — VERIFIED (code): Supabase configuration errors look like wrong passwords**
- **Where:** `SupabaseIdentityProvider.failure` maps 400, 401, 403, 404 and 422 to `INVALID_CREDENTIALS` or `INVALID_SESSION`.
- **Impact:** a rotated or invalid API key, or a wrong URL, then shows "incorrect password" to everyone, fills the audit log with `LOGIN_FAILED`, uses up per-email limits, and on refresh clears every user's cookies. The local stand-in returns 401 for a wrong apikey, which is exactly this path.
- **Plan:** R3.

**F-07 — LOW — VERIFIED (code): password change is not atomic**
- **Where:** `AuthService.changePassword`. If the new-password sign-in (line 178) fails after `setPassword` (line 166) succeeded, these are skipped: `completePasswordChange`, revoking the current session, and `signOut(OTHERS)`. Old tokens stay valid and `must_change_password` stays true.
- **Also:**
  - The refresh-path check (line 111) tests freshly minted tokens, so it never fires.
  - `sub` of the re-auth and new tokens is not compared with the user id.
- **Plan:** R4.

**F-08 — LOW — VERIFIED (existing test shows it): targeted account lockout**
- **Where:** `AuthService.login`, per-email key, checked before Supabase.
- **Plan:** R5.

**F-09 — LOW — VERIFIED (code): revocation retention and best-effort sign-out**
- **Where:** `RevokedSessionRepository.revoke` purges at access-token expiry + 1 day; `SupabaseIdentityProvider.signOut` swallows failures.
- **Plan:** R1.

**F-10 — LOW — VERIFIED: audit log is not immutable at database level**
- **Details:** TRUNCATE and owner changes are possible; `created_at` is caller-settable; write failures are swallowed; no retention for IPs and emails. See §10.
- **Plan:** R6 / R12.

**F-11 — LOW — VERIFIED (code): rate limiter weaknesses**
- **Details:** in-memory only; IPv6 not grouped by /64; O(n) cleanup above 50 000 keys.
- **Plan:** R9.

**F-12 — LOW — VERIFIED (code): frontend reports sign-out as successful even when the request failed**
- **Where:** `frontend/src/app/AuthContext.tsx` `logout` (lines 47–56) sets the signed-out state in `finally`, so a failed request leaves the HttpOnly cookies valid on a shared computer.
- **Plan:** R10 (touches UI text, so needs approval).

**F-13 — LOW — VERIFIED (code): timing difference**
- **Details:** inactive or no-profile accounts with a correct password take one extra Supabase call before the same generic 401.
- **Plan:** R11 (optional).

**F-14 — LOW — NEEDS D1: inherited PUBLIC privileges**
- **Details:** `liveview_app` inherits PUBLIC privileges in the existing database (USAGE on `public`, EXECUTE on functions). This matters only if the database credential leaks.
- **Plan:** R8 / R6.

**F-15 — LOW — VERIFIED: database TLS doesn't verify the server**
- **Where:** `backend/.env.example` uses `sslmode=require`, not `verify-full`.
- **Plan:** R12.

### INFO

- `updated_at` triggers are missing on `camera_sources` and `app_settings`, and the migration header comment is inaccurate.
- Foreign keys block deleting Supabase users who own projects or created rows.
- No default privileges in `liveview` (intentional).
- `LIVEVIEW_SESSION_MAX_AGE` limits the cookie only; there is no absolute session lifetime.
- Reactivating an account revives its unexpired sessions.
- Tokens without a `session_id` claim can't be revoked. Supabase is believed to always include one (UNVERIFIED).
- Documentation overstatements: "append-only", "every failure returns INVALID_CREDENTIALS" (429 and 503 also occur), and the `RateLimiter` comment.

### FALSE POSITIVE

- **L7 "JWKS fetch has no timeouts."** Bytecode of `spring-security-oauth2-jose-7.1.3` shows `JwkSetUriJwtDecoderBuilder` defaults to `NimbusJwtDecoder$RestTemplateWithDefaultTimeouts`.

### Test gaps (VERIFIED)

- The fake Supabase `/logout` checks the signature but **not expiry**, unlike real Supabase (UNVERIFIED), so the fake is more lenient than the real service.
- No test signs out without an access cookie (F-01).
- `DatabaseSecurityTest` runs on an empty stub: no existing schema, buckets, `storage.objects` policies or PUBLIC grants, so F-03 and F-14 can't show. TRUNCATE by the owner isn't tested.
- The "same generic answer" test checks bodies, not timing.
- `malformedIdsAreTreatedAsNotFound` accepts 400 or 404.
- Nothing models Supabase's shared per-IP limits.

## 15. Issues requiring fixes

| Priority | Findings | Plan |
|---|---|---|
| Before Phase 4 starts | F-01 + F-09, F-05, F-06, F-07, F-08 | R1–R5 (backend only; no UI, no schema) |
| Before any migration is applied | F-03, F-10 (DB part), INFO trigger/comment, F-14 | R6 (needs separate migration approval) + D1 |
| Before production | F-02, F-04, F-11, F-12, F-13, F-15 | R7–R12 |

## 16. Production readiness and Phase 4 prerequisites

**Production readiness: NOT READY.** Reasons:
- F-01 is unfixed.
- D1 has not been received, so F-03, F-04 and F-14 are unresolved.
- The real Supabase connection is unverified: JWKS, `sb_secret_` admin calls, per-IP limits and pooler support for the custom role.
- The rate limiter is single-instance only.
- Docker and deployment are not done yet (Phase 7).

**Provisional Phase 3 decision: CONDITIONALLY APPROVED.** Conditions, all required before Phase 4 starts:
1. R1–R5 are approved, implemented and verified, including regression tests that fail before the fix and pass after it.
2. The D1 inspection output is provided, and migrations stay unapplied until R6 is approved and re-reviewed against it.
3. R8 is decided: dedicated Supabase project, or shared project with an audit.

**Not required before Phase 4 development**, but required before production: R6–R12, a real Supabase verification run, and multi-instance rate limiting if more than one instance will run.

The final decision will be issued after the approved remediation is verified (`docs/phase-3-final-verification.md`).
