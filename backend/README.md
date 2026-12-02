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
4. `POST /api/auth/logout` revokes the session immediately (`liveview.revoked_sessions`).
5. `PUT /api/auth/password`: re-checks the current password, applies the password rules, and sets the new password with the secret key (server-side). It then rejects every older token and ends all other sessions.
6. **First-login rule:** while `must_change_password` is set, everything except `/api/auth/{me,password,refresh,logout,csrf}` returns `403 PASSWORD_CHANGE_REQUIRED`.
7. **CSRF:** the `XSRF-TOKEN` cookie must be echoed in the `X-XSRF-TOKEN` header on every POST, PUT, PATCH or DELETE.
8. **CORS:** off unless origins are listed in `LIVEVIEW_CORS_ALLOWED_ORIGINS`.
9. **Project access:** always through `ProjectAccessService`. A project the caller may not see returns **404**.

## Layout

| Package | Purpose |
|---|---|
| `config` | Security filter chain, JWT verification, CORS, properties, start-up safety checks |
| `security` | Cookie authentication filter, profile-based principal, first-login filter, rate limiter, cookies, revoked sessions |
| `auth` | Sign-in, refresh, sign-out, password change; `idp/` = Supabase Auth client |
| `project` | Project list, detail, stages, Home summary; `ProjectAccessService` (single authorization gate) |
| `audit` | Append-only audit log + admin read endpoint |
| `common` | Response envelope, error codes, global exception handler, request ids |
