# Opalzora Live View — backend

Java 17 · Spring Boot 4.1 · Spring Security 7 · Spring JDBC · Supabase (Postgres + Auth). No global Maven needed; use the wrapper.

## Commands

```bash
./mvnw verify          # all tests (local throwaway PostgreSQL; never touches Supabase) + production jar
./mvnw spring-boot:test-run -Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication
                       # local backend on :8081 with test data and a local Supabase Auth stand-in
java -jar target/liveview-backend-0.3.0.jar   # production (needs the variables in .env.example)
```

On Windows use `mvnw.cmd`.

Local test accounts (harness only):
- Password `Test-Passw0rd-2026`: `admin@opalzora.test`, `customer.a@opalzora.test` (2 projects), `customer.b@opalzora.test`, `inactive@opalzora.test`.
- Password `Temp-Passw0rd-2026` (must change it): `new.customer@opalzora.test`.

The frontend's `npm run test:integration` starts this harness automatically.

## How authentication works

1. `POST /api/auth/login`: the backend checks the email and password with Supabase Auth. It verifies the returned JWT (JWKS signature, issuer, audience, expiry) and loads `liveview.profiles`. It sets two HttpOnly, Secure, SameSite=Strict cookies: `lv_at` (path `/api`) and `lv_rt` (path `/api/auth`). Every failure returns the same generic `INVALID_CREDENTIALS`.
2. **Every request:** the token from `lv_at` is verified, then the profile is reloaded. **Role, active status and revocations come from the database**, never from token claims.
3. `POST /api/auth/refresh` rotates the tokens.
4. `POST /api/auth/logout` revokes the session immediately (`liveview.revoked_sessions`) and ends the user's live-view (CCTV) sessions.
5. `PUT /api/auth/password`: re-checks the current password, applies the password rules, and sets the new password with the secret key (server-side). It then rejects every older token, ends all other sessions and ends the user's live-view (CCTV) sessions.
6. **First-login rule:** while `must_change_password` is set, everything except `/api/auth/{me,password,refresh,logout,csrf}` returns `403 PASSWORD_CHANGE_REQUIRED`.
7. **CSRF:** the `XSRF-TOKEN` cookie must be echoed in the `X-XSRF-TOKEN` header on every POST, PUT, PATCH or DELETE. The token is stable for the browser session (it is not replaced on each response), so overlapping requests cannot invalidate each other.
8. **CORS:** off unless origins are listed in `LIVEVIEW_CORS_ALLOWED_ORIGINS`.
9. **Project access:** always through `ProjectAccessService`. A project the caller may not see returns **404**.

## Deployment: exactly one backend replica

**Decision for the initial production deployment: run exactly one backend instance** (one container). Do not scale out.

Why: `security/RateLimiter` keeps its counters in memory, inside each process. It protects sign-in (per IP, per email and IP, per email), token refresh (per IP), password change (per user) and the admin write endpoints (per admin). With one instance that is correct. With N instances each one counts separately, so every limit becomes N times larger (the brute-force budget grows with the replica count), and which instance answers decides whether a request is limited.

Limitations to accept while there is a single replica:
- **Counters reset when the backend restarts or is redeployed.** Someone who is rate limited can try again after a deploy.
- **A rolling deploy briefly runs two instances.** Configure the platform (Coolify) to stop the old instance before the new one takes traffic, or accept that limits are doubled for those seconds.
- **No redundancy.** There is a short outage on every restart or deploy.
- **Fixed windows.** A burst of up to twice the limit can straddle a window boundary.
- **Real client IP:** per-IP limits work only behind a reverse proxy on a private address. `server.forward-headers-strategy: native` then takes the client IP from `X-Forwarded-For`, **only when the connection comes from the proxy named in `LIVEVIEW_TRUSTED_PROXY_IPS`** (its exact address; default loopback; patterns and ranges are refused at start-up). The proxy must overwrite `X-Forwarded-For`, and must not forward `/internal/**` or `/actuator/**`; see `docs/cctv-phase-c.md` section 9. Without the proxy every request would appear to come from the proxy.
- **Supabase Auth limits are shared by all customers** because every sign-in and refresh is made from this one server.

Moving to more than one replica is **separate, future work and is not implemented**. It needs a shared limiter (proxy-level per-IP limits plus a shared per-account counter), and the earlier recommendations R7 and R9 in `docs/phase-3-remediation-plan.md`. Do not add replicas before that is done and approved.

## Live CCTV streaming (off by default)

`liveview.streaming.enabled` is `false` unless set: with it off there are no scheduled jobs, the customer camera, status and stream
endpoints answer 404, the MediaMTX webhook answers 404 and the gateway endpoints do nothing. Turning it on needs the camera
encryption key **and** the media settings (`LIVEVIEW_MEDIA_*`, see `.env.example`); the application refuses to start without them.
The in-memory pieces (rate limiter, token cache, sweeper) assume the single replica above.
With streaming on, `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` is also required (outside the `local`/`test` profiles). MediaMTX must be pinned to v1.22.1.
Design, MediaMTX configuration, environment variables, proxy requirements, the post-deployment smoke test and open items: `docs/cctv-phase-c.md`.
Local real-media test: `tools/cctv-local-test/README.md`.

## Layout

| Package | Purpose |
|---|---|
| `config` | Security filter chain, JWT verification, CORS, properties, start-up safety checks |
| `security` | Cookie authentication filter, profile-based principal, first-login filter, rate limiter, cookies, revoked sessions |
| `auth` | Sign-in, refresh, sign-out, password change; `idp/` = Supabase Auth client |
| `project` | Project list, detail, stages, Home summary; `ProjectAccessService` (single authorization gate) |
| `audit` | Append-only audit log + admin read endpoint |
| `common` | Response envelope, error codes, global exception handler, request ids |
