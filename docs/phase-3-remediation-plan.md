# Phase 3 — Minimum-Change Remediation Plan

Status: **PROPOSAL — awaiting explicit approval. No change has been made.**

Findings are described in `docs/phase-3-independent-review.md` (F-xx). Each item below is independent, so you can approve any subset.

**Ground rules for every item:**
- No Phase 2 UI or CSS changes, except R10, which needs its own approval.
- No changes to migrations or the database, except R6, which needs its own approval.
- No new dependencies.
- Nothing touches Supabase, and nothing is committed.

**Rollback:** the work is uncommitted. Before editing, each affected file will be copied to a dated backup folder in the session scratchpad. Rolling back means restoring those copies; every item lists its files.

---

## Approval checklist

| ID | Finding(s) | Severity | Scope | Needs |
|---|---|---|---|---|
| **R1** | F-01, F-09 | MEDIUM | backend auth + test stand-in + tests | your approval |
| **R2** | F-05 | LOW | backend controller + test | your approval |
| **R3** | F-06 | LOW | backend Supabase client + test | your approval |
| **R4** | F-07 | LOW | backend auth + test stand-in + tests | your approval |
| **R5** | F-08 | LOW | backend auth, one new setting + tests | your approval |
| R6 | F-03, F-10 (DB), F-14, INFO triggers | MEDIUM | **migration SQL** + DB tests | **separate migration approval + D1** |
| R7 | F-02 | MEDIUM | Supabase settings check, then small backend change | D1 / real Supabase check, then approval |
| R8 | F-04, F-14 | MEDIUM | decision only (dedicated or shared Supabase project) | your decision |
| R9 | F-11 | LOW | backend rate limiter | approval (shared store would need a dependency: separate approval) |
| R10 | F-12 | LOW | frontend auth logic + one message on the sign-in screen | **separate UI approval** |
| R11 | F-13 | LOW | backend login timing | optional |
| R12 | F-15, documentation | LOW | `.env.example`, docs, comments only | approval |

Recommended before Phase 4: **R1–R5**. Before any migration is applied: **R6** (with D1). Before production: **R7–R12**.

---

## R1 — F-01 (MEDIUM) and F-09 (LOW): sign-out must end the session even when the access cookie has expired

**Root cause** (VERIFIED, reproduced):
- `AuthController.logout` passes only the `lv_at` cookie.
- `AuthService.logout` returns when it is missing (line 126) and ignores an expired one (line 138), so it never calls Supabase `/logout` or writes `revoked_sessions`.
- The `lv_rt` refresh cookie is sent to `/api/auth/logout` but is not used.
- Supabase's `/logout` needs a valid access token. There is no supported session-id-based revocation in the API (UNVERIFIED for the current Supabase version), so the refresh token must first be exchanged for one.
- Revocation rows are purged one day after the *access* token's expiry, and Supabase sign-out failures are swallowed.

**Files:**
- `backend/src/main/java/com/opalzora/liveview/auth/AuthController.java`: pass the refresh cookie to `logout`.
- `backend/src/main/java/com/opalzora/liveview/auth/AuthService.java`: new fallback in `logout`.
- `backend/src/main/java/com/opalzora/liveview/auth/idp/IdentityProvider.java` and `SupabaseIdentityProvider.java`: `signOut` returns `boolean` instead of `void` (still never throws).
- `backend/src/main/java/com/opalzora/liveview/security/RevokedSessionRepository.java`: retention uses the session lifetime.
- Test-only: `backend/src/test/java/com/opalzora/liveview/support/FakeSupabaseAuth.java`: `/logout` rejects expired tokens, as real Supabase does.

**Change:**
1. **Access token valid:** unchanged. Revoke the session id in the app and call Supabase sign-out (LOCAL).
2. **Access token missing or expired, refresh cookie present:**
   - Call the refresh grant. This also **invalidates the old refresh token** immediately through rotation.
   - Verify the new token, revoke its session id in the app, then call Supabase sign-out (LOCAL) with it.
   - If the refresh is refused, the session is already dead, so there is nothing to revoke.
3. **Retention:** revocation rows are kept for `liveview.cookies.refresh-max-age` (7 days), not the access-token expiry. Even if Supabase sign-out failed, the app's refresh path keeps rejecting that session.
4. **Failure visibility:** if Supabase sign-out fails, log a warning and record `"providerSignOut": false` in the `LOGOUT` audit details.

**Expected behaviour:**
- After any sign-out, the captured refresh token gets 401 on `/api/auth/refresh`, and the captured access token gets 401.
- Supabase receives the sign-out where reachable.

**Regression tests** (each must fail before the fix and pass after):
- `AuthFlowTest`: sign-out with **no** access cookie → replay refresh → 401; stand-in shows `logout:local`; revocation row present.
- `AuthFlowTest`: sign-out with an **expired** access cookie → same assertions.
- `AuthFlowTest`: sign-out while Supabase is unavailable → 200, cookies cleared, `providerSignOut:false` recorded.
- Integration (`auth.integration.spec.ts`): clear `lv_at`, sign out through the UI, replay the old `lv_rt` → 401.
- Existing sign-out tests keep passing.

**Phase 2 impact:** none; the frontend is unchanged.

**Remaining limitation (documented):** if Supabase is unreachable *and* the access cookie is missing, the app can't learn the session id. Cookies are still cleared, but server-side revocation waits until Supabase is reachable.

---

## R2 — F-05 (LOW): always clear cookies on sign-out

**Root cause:** in `AuthController.logout`, `cookies.clear(res)` runs only if `auth.logout` returns normally.

**File:** `backend/src/main/java/com/opalzora/liveview/auth/AuthController.java` (same method as R1).

**Change:** wrap the call in `try { … } finally { cookies.clear(res); }`. Errors still return the safe envelope, now with the clearing `Set-Cookie` headers.

**Test:** a new test class using `@MockitoSpyBean` on `RevokedSessionRepository`, made to throw → response has `lv_at` and `lv_rt` with `Max-Age=0`.

**Phase 2 impact:** none.

---

## R3 — F-06 (LOW): don't present Supabase configuration errors as "wrong password"

**Root cause:** `SupabaseIdentityProvider.failure` maps 401, 403 and 404 (wrong key, wrong URL, disabled endpoint) to `INVALID_CREDENTIALS` or `INVALID_SESSION`.

**File:** `backend/src/main/java/com/opalzora/liveview/auth/idp/SupabaseIdentityProvider.java`.

**Change:**
- Only **400** (Supabase's invalid-credentials or invalid-refresh-token response) and **422** on the password grant map to the rejected kind.
- **401, 403 and 404** map to `UNAVAILABLE`, logged at ERROR: "Supabase Auth rejected the backend's key or URL (HTTP nnn)". No key values are logged.
- Users then see the generic "temporarily unavailable" message, not "incorrect password". No `LOGIN_FAILED` audit rows or rate-limit counts are produced, and refresh no longer clears every user's cookies.

**Test:** a unit test builds `SupabaseIdentityProvider` with a wrong publishable key against the local stand-in (which returns 401) → expect `UNAVAILABLE`. A correct key with a wrong password still gives `INVALID_CREDENTIALS`.

**Phase 2 impact:** none.

---

## R4 — F-07 (LOW): make password change safe on partial failure

**Root cause:**
- In `AuthService.changePassword`, the cut-off (`completePasswordChange`), the revocation of the current session and the sign-out of others run only after the **new** sign-in succeeds.
- `sub` is not checked.
- The cut-off check in `refresh()` tests tokens minted moments earlier, so it never fires.

**Files:**
- `backend/src/main/java/com/opalzora/liveview/auth/AuthService.java`.
- Test-only: `FakeSupabaseAuth.java` gets a switch to fail the next password grant.

**Change:**
1. Check that `sub` of the re-authentication token equals the signed-in user; on mismatch, abort with 503 and audit it.
2. **Immediately after** `setPassword` succeeds:
   - set the cut-off to the re-authentication token's issue time with no exempt session, and clear `must_change_password`;
   - revoke the current session id.

   From this point all older tokens stop working, even if the next step fails.
3. Sign in with the new password and check `sub`. Then move the cut-off to the new token's issue time and session (as today), and sign out others.
4. If the new sign-in fails, return 503 ("Your password was changed. Please sign in again with the new password."). The old sessions are already invalid.
5. If `signOut(OTHERS)` fails, log a warning and record `"othersSignedOut": false` in the `PASSWORD_CHANGED` audit details.
6. The ineffective `refresh()` check stays as harmless defence in depth. A real "session started before the password change" check would rely on Supabase's `amr` timestamp claim. That claim's presence is UNVERIFIED, so it is deferred until a real Supabase token can be inspected.

**Tests (`FirstLoginPasswordTest`):**
- New sign-in fails after `setPassword` → 503; old token → 401; new password signs in; `mustChangePassword=false`.
- Existing password tests keep passing.

**Phase 2 impact:** none. The existing change-password screen already shows the backend's message.

---

## R5 — F-08 (LOW): stop anyone locking out a chosen account

**Root cause:** `AuthService.login` checks a per-email counter of all attempts from every IP before calling Supabase. Eight requests from anywhere block the real user for 15 minutes.

**Files:**
- `backend/src/main/java/com/opalzora/liveview/auth/AuthService.java`.
- `backend/src/main/java/com/opalzora/liveview/config/AppProperties.java`: one new field.
- `backend/src/main/resources/application.yml`: one new line.

**Change:**
- Today's per-email limit (8 / 15 min) becomes per **email + IP**.
- A new, higher per-email limit across all IPs (`login-per-email-global`, default 40 / 15 min) still stops distributed guessing.
- The per-IP limit is unchanged.
- An attacker on one IP now blocks only themselves. Blocking a victim needs 40 failures from several IPs, and each IP is capped at 30.

**Tests (`AuthFlowTest`):**
- The existing lockout test keeps passing (same IP).
- New: after the limit is used up from IP X (simulated with `X-Forwarded-For`; Tomcat trusts it only from local proxies, as in production behind the reverse proxy), a sign-in from IP Y succeeds.
- New: the global per-email cap triggers across IPs.

**Phase 2 impact:** none.

---

## R6 — F-03 (MEDIUM), F-10 database part (LOW), F-14 (LOW), INFO triggers — migration hardening

**Requires separate approval to edit migration files, and must be re-checked against D1 before anything is applied.**

**Files:** `supabase/migrations/20261202120000_liveview_schema.sql`, `…120100_liveview_security.sql`, `supabase/README.md`. Test-only: `backend/src/test/resources/db/supabase-stub.sql` (adds a minimal `storage.objects`) and `DatabaseSecurityTest.java`.

**Changes:**
1. `create schema liveview;` with no `if not exists`, so it fails if the schema exists.
2. Before inserting buckets, raise an exception if any of the three ids already exists. No silent reuse.
3. Add a **restrictive** policy on `storage.objects` for `anon` and `authenticated`, excluding the three buckets. Even an existing permissive policy can't expose them. The backend uses the secret key and is unaffected.
4. Audit log:
   - add a `BEFORE TRUNCATE … FOR EACH STATEMENT` trigger that raises an error;
   - add a `BEFORE INSERT` trigger that forces `created_at = now()`;
   - document that the database owner can still change triggers. True immutability needs log export to external storage (Phase 7 operations note).
5. Add `updated_at` triggers for `camera_sources` and `app_settings`, and fix the header comment.
6. F-14: after D1, list what PUBLIC is granted in the existing database. Revoking PUBLIC grants would affect other users of the database, so the decision goes with R8.

**Tests (`DatabaseSecurityTest`):**
- TRUNCATE as owner → refused.
- Inserted `created_at` is overridden.
- Applying the migration to a database that already has a public `project-photos` bucket fails.
- The restrictive policy exists.

**Rollback:** the files are not applied anywhere; restore the backup copies.

---

## R7 — F-02 (MEDIUM): Supabase per-IP Auth limits shared by all customers

1. **Verify first** (needs D1 or real-project access, read-only): the project's Auth rate limits (Dashboard → Authentication → Rate Limits), and whether Supabase supports a trusted forwarded client IP for server-side calls.
2. **Then (approval):**
   - Raise the Supabase limits for sign-in and refresh to match the expected number of customers.
   - Add app-wide caps (`login-global`, `refresh-global`) in `AuthService` and `AppProperties`, set below Supabase's limits, so one attacker hits the app's limit first.
   - Correct the `RateLimiter` comment.

---

## R8 — F-04 (MEDIUM), F-14: dedicated or shared Supabase project (decision)

- **Recommendation:** a dedicated Supabase project for Opalzora Live View. Auth settings, tokens, PUBLIC grants and storage policies are then not shared with any other application.
- **If the project is shared:**
  - audit the other app's RLS and storage policies (after D1);
  - in Phase 4, deactivating a customer must also ban or sign them out in Supabase Auth.
- No code changes in Phase 3.

---

## R9 — F-11 (LOW): rate limiter robustness

**File:** `backend/src/main/java/com/opalzora/liveview/security/RateLimiter.java`.

**Change:**
- Group IPv6 addresses by /64.
- Replace the O(n) clean-up with a bounded map that evicts the oldest windows first.

**Tests:** `RateLimiterTest`: IPv6 grouping; bounded size.

A shared store for multiple instances is **not** included, because it needs a new dependency (separate approval if multi-instance is planned).

---

## R10 — F-12 (LOW): tell the user when sign-out failed

**Requires UI approval** (one message on an existing screen).

**Files:** `frontend/src/app/AuthContext.tsx`, `frontend/src/layout/Layouts.tsx`, `frontend/src/pages/LoginPage.tsx`.

**Change:**
- If the sign-out request fails, still show the sign-in screen.
- Display the existing red alert component: "We could not confirm sign-out with the server. Please close the browser if this is a shared computer."
- No layout or CSS changes.

**Tests:** frontend unit test with a failing logout → alert shown.

---

## R11 — F-13 (LOW, optional): even out sign-in failure timing

**File:** `AuthService.java`. Run the clean-up sign-out for inactive or no-profile accounts asynchronously, so every failed sign-in takes similar time.

**Test:** behavioural only; the generic body is already tested.

---

## R12 — F-15 (LOW) and documentation corrections

- `backend/.env.example`: `sslmode=verify-full`, plus a note on downloading Supabase's CA certificate.
- Wording fixes:
  - `docs/phase-3-report.md`: qualify "append-only" and "generic errors".
  - `backend/README.md`: sign-in also returns 429 and 503.
  - `RateLimiter` Javadoc: remove "second layer".
- Phase 7 operations note: audit retention period for IPs and emails, and export of audit logs.

---

## Verification after approved fixes

All on this machine with the disposable harness only:

1. `mvnw clean verify`: all existing tests plus the new ones; jar built.
2. Frontend: typecheck, lint, `vitest`, production build, bundle scan.
3. `npm run test:integration` and `npm run test:e2e` (Phase 2 regression).
4. Re-run the review probe script: the F-01 replay must now return 401.
5. Log scan for tokens, passwords and keys.

**Supabase-side sign-out against the real service stays UNVERIFIED** until a safe non-production Supabase project is available. Results will go into `docs/phase-3-final-verification.md`.
