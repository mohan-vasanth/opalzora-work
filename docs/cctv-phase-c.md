# CCTV live streaming — design, configuration and deployment prerequisites

Status: implemented and tested **locally only**. Nothing is deployed, no migration has been applied to a shared database, and live
streaming is **off by default** (`liveview.streaming.enabled=false`). This document is what an operator needs to turn it on later,
after separate approval of each step in section 8.

## 1. How a viewer gets a picture

```
Browser ──HTTPS, cookie + CSRF──▶ Backend (exactly one replica)
  1 GET  /api/projects/{p}/cameras/{c}/status                  ready / offline / error / not set up / outside viewing hours
  2 POST /api/projects/{p}/cameras/{c}/stream-sessions         ⇒ short-lived stream token (shown once), WHEP + HLS addresses, ICE servers, session end
  3 WHEP (WebRTC) or HLS to the central MediaMTX with  Authorization: Bearer <token>
        MediaMTX ──POST /internal/mediamtx/auth?secret=…──▶ Backend   200 {"expireAt": …} to allow, 401 to refuse
  4 POST …/stream-sessions/{s}/events                          startup time, protocol used, outcome
  5 DELETE …/stream-sessions/{s}                               viewer left

Central MediaMTX ──RTSP, on demand──▶ edge MediaMTX on the site gateway (WireGuard tunnel) ──RTSP, LAN only──▶ camera
Gateway agent ──Bearer agent token──▶ GET /api/gateway/config   (the ONLY place a stored camera address is decrypted)
                                      POST /api/gateway/heartbeat   (gateway metrics + per-camera probe results)
```

* **The browser never sees a camera address.** Stored addresses are AES-256-GCM sealed (Phase A). They are decrypted only inside
  `GET /api/gateway/config`, for one authenticated gateway, `Cache-Control: no-store`, and the audit row records a count, never content.
  The central server's path configuration contains only `rtsp://<gateway tunnel IP>:8554/<slug>-sub`, with no credentials.
* **Status comes from evidence.** `READY` requires a gateway heartbeat newer than 90 s *and* a camera probe newer than 150 s.
  MediaMTX path state cannot prove a camera is reachable (an on-demand path reports `online` before anyone reads it).
* **Every grant is decided on the server, in this order:** streaming enabled → project readable (404, same as "missing") → camera in that
  project and enabled (404) → quality allowed → viewing hours open (403 `OUTSIDE_VIEWING_HOURS`) → status `READY` (503
  `CAMERA_UNAVAILABLE`) → rate limit and caps (429) → token stored (SHA-256 only) → `STREAM_GRANTED` audit row. Refusals write `STREAM_DENIED`.
* **Session timing.** A token can only *start* a session, within 5 minutes of being issued (`token-ttl`). A session ends at the earlier of
  30 minutes after the grant and the end of the viewing hours; that instant is returned to MediaMTX as `expireAt`, and MediaMTX
  closes the session then. The player asks for a new session a minute before the end.
* **The token is not single-use.** It is *short-lived*, not one-time: during its 5-minute start window the same token may be
  presented to MediaMTX any number of times (a player legitimately asks more than once: WebRTC then HLS, the HLS redirect, a retry), and each
  accepted request is its own media session ending at the same `expireAt`. What bounds this: the token is 256 random bits shown only to its
  owner over HTTPS with `no-store`, it is bound to one camera path and quality, it cannot start anything after its window, and
  it dies with any revocation below. What does **not** bound it: the viewer caps (4 per customer, 10 per camera) count stream *sessions*
  (grants), not media connections, so one token can fan out several connections inside its window.
* **Viewer capacity.** A grant that never connected holds a slot only while its token can still start something (the start window);
  after that the slot is free again, so a page reloaded before it connected cannot lock a viewer out. A grant that did connect holds its slot until
  it ends. The page ends its own session when it is closed or reloaded (`pagehide`, `fetch` with `keepalive`); if that call never arrives
  (network drop, crash), the 30-second sweeper ends the session when its time is up (30 minutes at most).
* **Revocation.** Disabling or moving a camera, revoking a gateway, deactivating a customer, resetting a password, a customer changing
  their own password or signing out, and reassigning a project revoke the sessions in the database (same transaction where there is
  one) and then disconnect the viewers of the affected paths (after commit). Signing out or changing the password ends **all** of that
  user's live views, including those on their other devices. The webhook also refuses any session issued before the user's
  `tokens_valid_after` cut-off, whether or not a revoke ran. A failed disconnect is retried by the 30-second sweeper. Disconnecting is per
  path, so another viewer of the same camera reconnects. If revoking fails after a sign-out or password change, that is logged at ERROR
  and the sign-out or password change still completes; until the sessions expire (30 minutes at most) their tokens could still start a picture.
* **Viewing hours and sessions that are already running.** The viewing hours are checked when a session is granted and again every time MediaMTX asks
  to start a connection with a token, so after the window closes (or an admin moves it) no new connection starts. A connection that is
  **already playing** is not asked again: it ends at the `expireAt` it was given, which is at most 30 minutes after its grant (or the
  end of the window as it stood then). Changing a project's viewing hours or status does not cut running sessions.
* **Default off.** With streaming disabled there are no scheduler beans, the customer camera/status/stream endpoints answer 404, the
  webhook answers 404 and the gateway endpoints do nothing.

## 2. Endpoints

| Endpoint | Who | Notes |
|---|---|---|
| `GET /api/projects/{p}/cameras/{c}/status` | signed-in customer (or admin) | 404 for anything not theirs |
| `POST /api/projects/{p}/cameras/{c}/stream-sessions` `{quality: SUB\|MAIN}` | customer, CSRF | 201, `no-store`; token returned once |
| `DELETE …/stream-sessions/{s}`, `POST …/{s}/events` | the session's owner, CSRF | 200 with the usual envelope |
| `POST /internal/mediamtx/auth?secret=…` | MediaMTX only | caller IP allow-list + secret + feature switch; never expose through the public proxy |
| `GET /api/gateway/config`, `POST /api/gateway/heartbeat` | gateway agent, `Authorization: Bearer lvgw_…` | optional CIDR allow-list; token stored as a hash |
| `POST /api/admin/camera-gateways/{id}/token` | admin, CSRF | the agent token, shown once; replaces the previous one |

## 3. Environment variables (backend)

All values belong in the secret store, never in the repository. Streaming needs the camera key **and** these; start-up fails otherwise.

| Variable | Meaning |
|---|---|
| `LIVEVIEW_STREAMING_ENABLED` | `true` to turn the feature on (default `false`) |
| `LIVEVIEW_CAMERA_KEY_V1` (+ `…_ACTIVE_VERSION`) | the 32-byte camera encryption key (Phase A) |
| `LIVEVIEW_MEDIA_API_URL` | MediaMTX Control API, internal address only |
| `LIVEVIEW_MEDIA_API_USER`, `LIVEVIEW_MEDIA_API_PASSWORD` | the service credential the backend uses on that API (MediaMTX forwards it to the webhook, which compares it) |
| `LIVEVIEW_MEDIA_WHEP_BASE_URL`, `LIVEVIEW_MEDIA_HLS_BASE_URL` | public stream origins the browser connects to (HTTPS required outside local/test) |
| `LIVEVIEW_MEDIA_WEBHOOK_SECRET` | ≥ 32 characters of `[A-Za-z0-9_-]`; also in MediaMTX's `authHTTPAddress` |
| `LIVEVIEW_MEDIA_WEBHOOK_ALLOWED_IPS` | who may call the webhook (default: this machine) |
| `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` | **required** when streaming is on (start-up refuses otherwise outside the `local`/`test` profiles): the networks the gateway endpoints accept, e.g. the WireGuard subnet `10.100.0.0/16` |
| `LIVEVIEW_TRUSTED_PROXY_IPS` | the reverse proxy's **exact** address, dots escaped, several separated by `\|` (for example `10\.0\.0\.5`); `X-Forwarded-For` is believed only from these peers. Default: loopback only. Patterns and ranges (`.*`, `10\..*`) are refused at start-up. See section 9 |
| `LIVEVIEW_ICE_STUN_URLS`, `LIVEVIEW_ICE_TURN_URLS`, `LIVEVIEW_ICE_TURN_SECRET` | WebRTC connectivity; per-session coturn credentials (REST secret) |
| `LIVEVIEW_STREAMING_MEDIA_TOKEN_TTL`, `…_SESSION_MAX`, `…_EDGE_SOURCE_TEMPLATE` | optional: defaults `5m`, `30m`, `rtsp://{tunnelIp}:8554/{path}` |

## 4. Central MediaMTX configuration

**Pin MediaMTX to exactly v1.22.1** (release asset or image tag `1.22.1`; never `latest`). Everything below, including the fail-open
behaviour in rule 2 and the default `authHTTPExclude: []`, was measured on that version (the default of `authHTTPExclude` differed in older
releases, where `api`, `metrics` and `pprof` bypassed the webhook). Upgrading means repeating the measurements in section 7 and the smoke test in section 10 first.

Based on `tools/cctv-local-test/mediamtx-central.yml`, which is the configuration the real-media test ran against. In production:

```yaml
logLevel: info
metrics: no
pprof: no
rtsp: no          # nobody pulls from or publishes to the central server over RTSP
rtmp: no
srt: no
moq: no           # v1.22 enables a MoQ server by default
playback: no

api: yes
apiAddress: 127.0.0.1:9997          # internal only; the backend is the only client
hls: yes
hlsAddress: 127.0.0.1:8888          # behind the TLS proxy
hlsAlwaysRemux: no
hlsMuxerCloseAfter: 10s             # the default of 60 s keeps pulling from the camera for a minute after the last request
hlsAllowOrigins: ['https://<customer app origin>']
webrtc: yes
webrtcAddress: 127.0.0.1:8889       # behind the TLS proxy
webrtcAllowOrigins: ['https://<customer app origin>']
webrtcLocalUDPAddress: :8189
webrtcAdditionalHosts: ['<public IP or DNS name of this server>']
webrtcIPsFromInterfaces: no

authMethod: http
authHTTPAddress: http://<backend internal address>/internal/mediamtx/auth?secret=<LIVEVIEW_MEDIA_WEBHOOK_SECRET>
authHTTPExclude: []                 # API calls must be authenticated by the webhook too (the default)

paths: {}                           # the backend adds and removes <slug>-sub / <slug>-main paths through the API
```

Rules that matter:

1. **The webhook must be the only authentication.** Do not add `authInternalUsers` entries that allow `read`, `publish` or `api`.
2. **MediaMTX treats any 2xx answer from the webhook that is not a valid future `expireAt` as "allowed"** (an empty body, `{}`, `[]`,
   `null`, plain text, an HTML page, truncated JSON, a garbage `expireAt` and a 204 were all reproduced as *allowed*, for the Control API as well as for
   viewers; section 7). It refuses a non-2xx answer, a redirect, a timeout, a refused connection, an oversized body and an `expireAt` in the past. The
   backend only ever answers 2xx with valid JSON from its own controller and answers 400/401/404/415/500 otherwise, so it cannot trigger this.
   **The deployment must not either:** `authHTTPAddress` must point **directly** at the backend's internal address (plain HTTP on a private network),
   never through the public reverse proxy, a CDN, a load balancer with a custom error page, a WAF, a service mesh sidecar that
   rewrites errors, or any service that can answer 2xx for a request it cannot route (a login page, a maintenance page, an SPA fallback `index.html`).
   The smoke test in section 10 sends invalid webhook requests to exactly the address MediaMTX uses and fails if any answer is 2xx.
3. `/internal/**` must not be reachable from the internet: the stream proxy forwards only the WHEP and HLS paths.
4. The webhook receives the Control API password in its `token`/`password` fields; nothing logs request bodies, and the webhook runs on a private network.
5. Query-string credentials are not supported by MediaMTX for HLS/WebRTC: the browser sends the token only as a `Bearer` header.
6. **The webhook secret travels in a URL** (`authHTTPAddress` carries `?secret=…`; MediaMTX offers no header option), so it can end up in logs. Observed: Spring
   Security's `CsrfFilter` prints the full request URL, secret included, at DEBUG. Required redaction: run the backend at INFO or above for
   `org.springframework.security` and `org.apache.catalina` (the shipped `application.yml` does); never enable DEBUG/TRACE in production; if the backend
   or a proxy writes access logs, mask the `secret` query parameter (nginx: log `$uri` instead of `$request_uri`, or `map` the query away; Tomcat: no access log
   on the internal port); keep MediaMTX at `logLevel: info` (at debug it logs its own configuration); treat the secret as exposed and
   rotate it (set it in the backend and in MediaMTX's `authHTTPAddress`, restart both) whenever a log containing it leaves the host or an
   operator might have seen it. The secret protects only the webhook, which also needs a caller on the allow-list.

## 5. Gateway side (a later phase)

The agent runs on the site mini-PC next to an edge MediaMTX. Each cycle it calls `GET /api/gateway/config`, creates one
`sourceOnDemand` path per camera on the edge (`rtspTransport: tcp`), probes each camera, and posts the result to
`POST /api/gateway/heartbeat` every 5–10 seconds (limit: 20 per minute per gateway). `tools/cctv-local-test/agent.mjs` is a working
stand-in that shows the exact calls. Cameras must deliver **H.264**; H.265-only cameras are not playable in browsers without transcoding.

## 6. Limits to accept

* Exactly one backend replica (in-memory rate limiter, token cache and sweeper); see `backend/README.md`.
* Disconnecting a revoked viewer is per camera path: other viewers of that camera briefly reconnect.
* iOS earlier than 17.1 has neither MediaSource (needed for HLS with a header) nor guaranteed WebRTC reachability without TURN.
* TURN credentials are generated, but coturn is not deployed: some customer networks need it.
* A WebRTC viewer notices a server-side disconnect only when the browser does (seconds), although the server drops it at once.
* A page that is closed or reloaded ends its session with a `keepalive` request; browsers deliver it reliably but not with a guarantee. If it is lost, the slot
  is freed when the session expires (30 minutes at most) or, for a grant that never connected, when the token's start window is over (5 minutes).
* A page that goes away within milliseconds of the grant, before the grant response is read, does not know its session id; that unstarted grant is freed by the start-window rule.
* Headless Chromium (Playwright) does not dispatch `pagehide` on `page.close()`; the end-to-end test leaves a page by reloading it and by navigating away, which fire the same event.
* Development builds (React StrictMode) request every session twice and reconnect quickly when the media server is absent, so reloading a development page about five times a minute
  reaches the grant rate limit (30 a minute per customer). That is the rate limit, not the viewer cap, and production builds do not do it.

## 7. Measured behaviour

Measured with MediaMTX v1.22.1 and FFmpeg 9.1 (libx264) on one Windows machine, loopback only, headless Chrome, session cap 90 s and
start token 30 s (shortened so the test can wait for them). Re-created by `tools/cctv-local-test`; raw values are written to
`frontend/tests/screenshots/realmedia/logs/measured.json`.

| Behaviour | Measured |
|---|---|
| WebRTC playback of the real picture (640x360 H.264) | works; first picture 0.5–1.4 s after the grant |
| HLS fallback with `Authorization: Bearer` on every request (cross-origin, `credentials: 'omit'`) | works; first picture about 1.2–1.7 s; MediaMTX answers the first request with a 302 (`cookieCheck`) which the browser follows; **no cookie is stored or needed** |
| CORS | works with `hlsAllowOrigins` / `webrtcAllowOrigins` set to the app origin |
| Session renewal (a minute before the end) | a new session is requested and the picture reconnects; the badge leaves "Live" for about 0.5–1.4 s each time (about once per 30 minutes in production) |
| Token start deadline | a token used after its deadline is refused (401); a session that started in time carries on |
| Token bound to its path | refused (401) on another configured path; no token or a garbage token: 401; a token in the query string: 401 |
| Session end | WebRTC session removed 0.4–0.5 s after `sessionEndsAt`; HLS media playlist refused (401) 0.5 s after it |
| Disable a camera while viewed | server-side WebRTC and HLS sessions gone about 65 ms after the request started; the HLS viewer's screen stopped saying "Live" after 0.6–0.9 s, the WebRTC viewer's after about 7 s (the browser notices a dropped peer late); new sessions are refused (404) |
| Nobody watching | nothing is pulled from the camera; after the last (HLS) viewer left, the central server stopped pulling after 61–64 s and the edge after 71–74 s (the central log shows: HLS muxer closed after 10 s, the HLS session object lingers a further 30 s with no setting for it, then the 20 s on-demand close; then 10 s on the edge). A WebRTC-only viewer was not timed separately; by the same logs it releases the path at once, so expect about 20 s + 10 s |
| Control API | refused without credentials, with a wrong password, with the right password and the wrong user, and for unauthenticated path creation (401); accepted with the service credential |
| **MediaMTX fail-open (reproduced)** | with a webhook that answers 200 and a body that is not JSON, MediaMTX allowed an unauthenticated path creation and an unauthenticated HLS read. This backend answered 400/401 to every malformed or hostile body, and 401 with no or a wrong secret; through the public web origin the webhook is 404 |
| Webhook contents | `action` is `read` for WHEP and HLS and `api` for Control API calls; the HLS `id` and WebRTC `id` are session UUIDs; the bearer token arrives in `token`; for API calls the Basic password arrives in `token`/`password` |
| Secrets in process logs (debug level) | none of the camera password, session tokens, agent token or Control API password in the central, edge or camera-simulator logs |

Things found by this test and fixed: MediaMTX 1.22 starts a MoQ server on port 8892 unless `moq: no`; the HLS muxer keeps pulling for 60 s
unless `hlsMuxerCloseAfter` is lowered (10 s used); the player now sends the WHEP `DELETE` before closing the peer connection (afterwards MediaMTX
had already dropped the session and answered 404); the backend refuses loopback camera addresses, so the test stores a private address
that the stand-in agent maps to the simulator. In development builds React's StrictMode starts every session twice and ends the first
at once; production builds do not.

## 8. Before anything is turned on (each step needs its own approval)

1. Supabase migrations 1–3 (still unapplied; see `supabase/README.md` for the order and prerequisites).
2. Central MediaMTX host (**v1.22.1, pinned**), TLS reverse proxy configured as in section 9 (no `/internal/**`, no `/actuator`, `X-Forwarded-For` overwritten), coturn, firewall for UDP 8189.
3. WireGuard hub and the gateway agent with an edge MediaMTX per site.
4. Secrets in the secret store; the backend environment above (including `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` and `LIVEVIEW_TRUSTED_PROXY_IPS`); `LIVEVIEW_STREAMING_ENABLED=true`.
5. **The unauthenticated smoke test of section 10 passes with every check PASS**, from the MediaMTX host and from an outside machine.
6. A real camera on a real site, tested at the real uplink speed.

## 9. Reverse proxy and network requirements (mandatory)

These are requirements on the deployment; the application can enforce only part of them (start-up checks are noted).

1. **Two public origins, one job each.** The app origin forwards `/` and `/api/**` to the backend. The stream origin forwards **only** the WHEP and HLS
   paths of MediaMTX. Neither forwards `/internal/**` or `/actuator/**` (answer 404 in the proxy itself). Readiness probes use the backend's private address, never the public proxy.
   nginx, as an example:
   ```
   location ^~ /internal/ { return 404; }
   location ^~ /actuator/ { return 404; }
   location ^~ /api/gateway/ { return 404; }
   ```
   The third rule is for the site gateways: they reach `/api/gateway/*` only through the WireGuard tunnel (deployment plan, section 3.6), never through a public origin.
   The smoke script of section 10 probes the first two paths; `/api/gateway/config` and `/api/gateway/heartbeat` are checked with `curl` until the script is extended.
2. **The proxy overwrites `X-Forwarded-For`; it never appends to or passes on a client-supplied value.** nginx: `proxy_set_header X-Forwarded-For $remote_addr;`
   (not `$proxy_add_x_forwarded_for`), plus `proxy_set_header X-Real-IP $remote_addr;` and `proxy_set_header Forwarded "";`. The client address decides the
   rate limits, the audit trail and the allow-lists, so a header the client could set would let it choose its own address.
3. **Only the proxy is believed.** Set `LIVEVIEW_TRUSTED_PROXY_IPS` to the proxy's exact address as the backend sees it (`10\.0\.0\.5`; several with `\|`). Start-up refuses anything that
   is not a list of exact addresses (no `.*`, no ranges). Spring Boot's own default trusts every private range, which this setting replaces; the default of
   this application is loopback only. A connection from any other address cannot change the client address with `X-Forwarded-For`
   (`ForwardedHeaderUntrustedProxyTest`).
4. **The backend listens only on a private address**, reachable from the proxy, MediaMTX and the WireGuard subnet, never from the internet.
5. **The webhook does not go through the proxy** (section 4 rule 2). MediaMTX calls the backend's private address; the webhook allow-list
   (`LIVEVIEW_MEDIA_WEBHOOK_ALLOWED_IPS`) names MediaMTX's address and the secret is at least 32 characters.
6. **Gateways:** `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` is required (start-up check) and names the WireGuard subnet. The gateway endpoints also need the bearer agent token.
7. **No 2xx fallback anywhere in front of the backend or MediaMTX's webhook and API** (SPA fallback, maintenance page, WAF block page that answers 200).
8. TLS terminates at the proxy; `liveview.cookies.secure` stays true; the stream origins are HTTPS (start-up check).

## 10. Post-deployment smoke test: unauthenticated access must fail

Run **after** MediaMTX, the proxy and the backend are deployed and **before** a customer is told. It sends only unauthenticated or invalid requests (reads and
rejected writes, nothing is created) and exits non-zero if anything that must be refused is not. It prints no secret.
`tools/cctv-smoke/smoke-unauthenticated.mjs` (Node 18 or later, no dependencies).

Variables (set only those that apply; a check whose variable is missing is reported SKIPPED and a run with no check executed fails):

| Variable | What | Run from |
|---|---|---|
| `MEDIA_API_URL` | MediaMTX Control API, e.g. `http://127.0.0.1:9997` | the MediaMTX host |
| `WEBHOOK_URL` | exactly `authHTTPAddress` from MediaMTX's configuration | the MediaMTX host |
| `WHEP_BASE_URL`, `HLS_BASE_URL` | the public stream origins | an outside machine |
| `STREAM_PATH` | the path of any enabled camera (`<slug>-sub`), or, before any camera exists, a source-less path named `smoke-probe` added to MediaMTX's configuration for this purpose; either way reads are judged by authentication (measured: an unknown path is refused with 400/404 *before* authentication is consulted, which would make the check meaningless) | an outside machine |
| `PUBLIC_ORIGINS` | the app and stream origins, comma separated | an outside machine |

```
# on the MediaMTX host
MEDIA_API_URL=http://127.0.0.1:9997 WEBHOOK_URL='<authHTTPAddress>' node tools/cctv-smoke/smoke-unauthenticated.mjs
# from outside
WHEP_BASE_URL=https://stream.example.com:8889 HLS_BASE_URL=https://stream.example.com:8888 STREAM_PATH=<slug>-sub \
PUBLIC_ORIGINS=https://app.example.com,https://stream.example.com node tools/cctv-smoke/smoke-unauthenticated.mjs
```

Expected: every line `PASS`. What each check proves:

| Check | Pass means | A failure means |
|---|---|---|
| Control API without credentials (`/v3/paths/list`, `/v3/config/global/get`) | 401 | the webhook is not the only authentication, or MediaMTX is not at v1.22.1 / `authHTTPExclude` is not `[]`, or MediaMTX fell back to its internal users |
| Control API with a wrong password | 401 | the credential is not checked |
| WHEP and HLS reads of a real path without a token (and with a garbage token) | 401 | viewing needs no token: fail-open or `authMethod` is not `http` |
| Webhook invalid requests sent to `WEBHOOK_URL` (not JSON, empty body, `{}`, wrong content type, wrong secret) | never 2xx | something in front of the backend can answer 2xx for an invalid request: MediaMTX would read that as "allowed" |
| `/internal/…` and `/actuator/…` on each public origin | 404 or 403, and never the backend's own 401 JSON | the proxy forwards what it must not |

If a check fails: stop, do not enable streaming for customers, fix the cause, run the whole test again. Keep the output with the deployment record.

## 11. Open items and accepted limitations

Known and deliberately not changed in this phase (each is small or needs a decision):

1. **Revoke-then-kick race.** A viewer authorised just before a revoke commits but registered by MediaMTX after the kick is not disconnected, because the session is
   already marked ended; it runs to its `expireAt` (30 minutes at most) although its token no longer works. Not reproduced; the window is milliseconds. Possible fix: keep revoked sessions pending for one more sweep.
2. **`AfterCommit` behaviour.** The media part of a revoke runs after commit. If the database call inside `kickPending` fails there, the exception reaches the caller after the transaction committed
   (an admin sees an error for a change that was saved). A failed media call is caught and retried; a failed database call is not. Possible fix: catch and log inside the callback.
3. **Retention.** `stream_sessions` and `camera_status_events` are never purged. Needs a retention decision (and an index review) before long production use.
4. **Renewal churn.** In the last minute of the viewing hours the player renews every 5 seconds (each grant ends the previous one). Audit noise only; not reproduced.
5. **`READY` is per camera,** not per stream kind: a heartbeat reporting READY does not prove the MAIN path.
6. **Concurrent heartbeats** for one gateway can miscount `consecutive_failures`; a heartbeat in flight while a gateway is revoked can still write camera health.
7. **Preflight to non-`/api` paths** answers an empty 200 without CORS headers (Spring Security's CORS filter); nothing is granted.
8. **Test gaps:** no test for the token start deadline at exactly 5:00, a grant one second before the window closes, daylight-saving transitions, or a gateway recovering after silence.
9. **JWT clock and the session cut-off.** The cut-off compares the stream session's issue time with the identity provider's token time; a skew of more than the 30 s allowed for tokens could
   refuse a session granted in the first seconds after a password change (the player then asks again).
10. **Not verified at all in this phase:** a real camera, real uplinks, TURN, TLS termination, WireGuard, iOS before 17.1, and the proxy configuration of section 9 (it needs the real proxy).
11. **Logout/password revocation covers a customer's live views on every device** (by design); it does not distinguish the browser that signed out.
