# Live CCTV production deployment plan: architecture, sequence, secrets, smoke tests, rollback, monitoring

Status: **planning only.** Nothing here has been deployed, configured or enabled. No secret appears or is requested in this document (names only). Streaming stays **off**
(`LIVEVIEW_STREAMING_ENABLED=false`) until the gate that says otherwise has its own approval. This plan builds on `docs/cctv-phase-c.md` (design, measured behaviour,
proxy rules in its section 9, smoke test in its section 10) and `docs/supabase-deployment-readiness.md` (database side). Where those documents already state a rule, it is referenced, not repeated.

Evidence labels: **VERIFIED** = observed in this repository or in the local tests; **UNVERIFIED** = depends on the hosting platform, the real network or hardware and must be checked at the gate named.

---

## 1. What exists today and what does not

| Exists (VERIFIED) | Does **not** exist yet |
|---|---|
| Backend with streaming module, off by default; 455 backend tests, 156 frontend tests, 4 Playwright suites passing locally | **A production gateway agent.** `tools/cctv-local-test/agent.mjs` is a test stand-in; `docs/cctv-phase-c.md` section 5 calls the real agent "a later phase" |
| Documented central MediaMTX configuration (v1.22.1), measured against a real MediaMTX and FFmpeg locally | Dockerfiles, compose or Coolify definitions, nginx/proxy configuration, systemd units, coturn configuration, WireGuard configuration |
| Post-deployment smoke script `tools/cctv-smoke/smoke-unauthenticated.mjs` (validated against real MediaMTX: pass, leaky proxy, fail-open) | Production edge-MediaMTX configuration (the test file allows any local reader and API) |
| Start-up checks: HTTPS stream origins, webhook secret length, gateway CIDRs required, trusted-proxy addresses must be exact | Monitoring, alerting, log shipping, backup and restore procedures, runbooks, on-call |
| Rollback switches in the product: disable camera, revoke gateway, `LIVEVIEW_STREAMING_ENABLED=false` | A Supabase project prepared per `docs/supabase-deployment-readiness.md` |

These gaps are blockers B1, B2, B5, B6 in section 10.

## 2. Decisions needed before building (owner: project owner)

| # | Decision | Recommendation |
|---|---|---|
| I1 | One host for everything in the pilot, or two (app host + media host) | **One host for the pilot**, two when cameras or viewers grow: fewer moving parts for the first real-camera test. Containers and firewall rules keep the media plane away from backend secrets. Variant B (two hosts) is described in 3.3. |
| I2 | Provider, region, public IPv4, private networking availability | Region near the sites and customers (India); a fixed public IPv4 is mandatory (WebRTC candidate address, TURN `external-ip`, WireGuard endpoint). |
| I3 | Domains (D12): app origin, two stream origins (WHEP and HLS), TURN name | `app.<domain>` (serves `/` and `/api`, same origin, CORS stays empty), `whep.<domain>`, `hls.<domain>`, `turn.<domain>` |
| I4 | Reverse-proxy topology | Coolify's proxy (Traefik) in front, then an **nginx container with a fixed address** as the single hop the backend trusts (3.2). |
| I5 | Number of sites, cameras, concurrent viewers (capacity, section 3.6) | needed to size the media host and the 4G data plans |
| I6 | Camera facts (D7): make/model, H.264 sub-stream possible, read-only account possible, how each site reaches the internet | needed before gate G7 |
| I7 | Monitoring and alerting tooling and who is on call | section 9 lists what must be watched; the tool is a decision |
| I8 | Backup and key custody (camera encryption key, WireGuard keys) | two named custodians, offline sealed copy of `LIVEVIEW_CAMERA_KEY_V1` |

---

## 3. Production architecture

### 3.1 Diagram (single-host pilot; names are placeholders)

```
                              Internet
   customers (browser)                         site gateways (4G/broadband, no public IP)
        │  HTTPS 443                              │  WireGuard UDP 51820  (outbound from the site)
        │  UDP 8189 (WebRTC media)                │
        │  UDP/TCP 3478, TLS 5349 + relay range   │
┌───────▼─────────────────────────────────────────▼───────────────────────────────────────────┐
│ HOST (public IPv4)                          firewall: only the ports above + SSH from admin IPs │
│                                                                                               │
│  Coolify proxy (Traefik)  :443  TLS for app.<d>, whep.<d>, hls.<d>        wg0  10.100.0.1/16  │
│     │   overwrites X-Forwarded-For                                           (WireGuard hub) │
│     ├─ app.<d> ───────────────▶ nginx (frontend static + /api proxy)  fixed IP, the ONLY hop  │
│     │                              │  blocks /internal/** /actuator/** /api/gateway/**        │
│     │                              │  overwrites X-Forwarded-For                              │
│     │                              ▼                                                          │
│     │                          backend :8080  (exactly ONE replica)  ──JDBC TLS──▶ Supabase   │
│     │                              ▲  ▲   ▲                                      (Postgres,   │
│     │            webhook (private) │  │   │ gateway API only via 10.100.0.1:8080  Auth,      │
│     │                              │  │   └──────────────── wg0 ◀── gateways      Storage)   │
│     ├─ whep.<d> ─▶ MediaMTX :8889 ─┘  │ Control API :9997 (internal network only)             │
│     └─ hls.<d>  ─▶ MediaMTX :8888     │                                                       │
│                    central MediaMTX v1.22.1, authMethod http ─▶ webhook secret in its address  │
│                    UDP 8189 published; RTSP pulls ─────────────▶ wg0 ─▶ edge :8554 per site   │
│  coturn (host network): 3478, 5349, relay range; use-auth-secret; denies private peers         │
└───────────────────────────────────────────────────────────────────────────────────────────────┘

 Site:  CCTV camera ──RTSP, LAN only──▶ gateway mini-PC: agent + edge MediaMTX (RTSP on the tunnel IP only)
                                         agent ──HTTPS-over-tunnel──▶ backend /api/gateway/config, /heartbeat
```

### 3.2 Reverse proxy and trusted proxy IPs
1. Public TLS ends at Coolify's proxy (Traefik). Traefik must **not** trust a client-supplied `X-Forwarded-For` (leave trusted forwarded-header sources empty so it replaces the header with the real client address). UNVERIFIED in the Coolify version used: check at G3.
2. Behind it, one **nginx container with a fixed address** on the internal Docker network (an address fixed by the network definition, so it does not change on redeploy). nginx: takes the client address from Traefik only (`set_real_ip_from` Traefik's network, `real_ip_header X-Forwarded-For`, `real_ip_recursive off`), then **overwrites** the header towards the backend (`proxy_set_header X-Forwarded-For $remote_addr;`, `X-Real-IP $remote_addr`, `Forwarded ""`), serves the static frontend with SPA fallback for non-API paths **only**, and answers **404** for `/internal/`, `/actuator/`, **and `/api/gateway/`** (gateways reach the backend through the tunnel, never the public origin; this last rule is an addition to section 9 of `docs/cctv-phase-c.md`, to be folded in when this plan is approved).
3. Backend setting: `LIVEVIEW_TRUSTED_PROXY_IPS` = the nginx container's exact fixed address, dots escaped (start-up refuses anything but exact addresses). Documented default is loopback only; with the wrong value every customer would appear to come from the proxy and the per-IP rate limits would be shared.
4. A SPA fallback `index.html` must never answer for `/internal/**`, `/actuator/**` or `/api/**` (a 200 there is what MediaMTX would read as "allowed"). The smoke test checks this.
5. Stream origins: `whep.<d>` forwards only WHEP paths to MediaMTX `:8889`; `hls.<d>` only HLS paths to `:8888`; both answer 404 for everything else. MediaMTX allows only the app origin (`webrtcAllowOrigins`, `hlsAllowOrigins`).
6. Response headers on the app origin: HSTS, and the API's existing CSP and `no-store` pass through unchanged.

### 3.3 Variant B: two hosts
App host: Coolify, nginx, backend. Media host: central MediaMTX, coturn, WireGuard hub. Between them a private network or a second WireGuard interface (different subnet). Additional requirements: MediaMTX Control API bound to the media host's private address only and firewalled to the app host; the webhook address points at the app host's private address and `LIVEVIEW_MEDIA_WEBHOOK_ALLOWED_IPS` names the media host as the backend sees it; gateways must still reach `/api/gateway/*`, which now crosses the media host (route and firewall exactly that one port) and may hide the tunnel source address behind NAT, in which case `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` can only name the media host. This is why variant A is recommended for the pilot.

### 3.4 Central MediaMTX v1.22.1
- **Pinned** to v1.22.1 (release asset or image tag `1.22.1`, never `latest`); configuration exactly as `docs/cctv-phase-c.md` section 4 (`authMethod: http`, `authHTTPExclude: []`, no RTSP/RTMP/SRT/MoQ/playback/metrics/pprof, `hlsMuxerCloseAfter: 10s`, origins restricted, `webrtcAdditionalHosts` = the public address, `webrtcIPsFromInterfaces: no`).
- `authHTTPAddress` points **directly** at the backend on the internal network (never through nginx/Traefik): `http://backend:8080/internal/mediamtx/auth?secret=<from the secret store>`.
- `LIVEVIEW_MEDIA_API_URL` = MediaMTX's internal address; the Control API is not published to the host; `LIVEVIEW_MEDIA_WEBHOOK_ALLOWED_IPS` = MediaMTX's fixed internal address.
- Published to the host: **UDP 8189** (and, if chosen for restrictive networks, TCP 8189). WHEP/HLS ports are not published; the proxy reaches them on the internal network.
- Runs as a non-root user, read-only filesystem, no privileges, restart policy `unless-stopped`, resource limits sized by section 3.6, log level `info`.
- A change of MediaMTX version requires repeating `docs/cctv-phase-c.md` section 7 measurements and the section 10 smoke test first.

### 3.5 coturn and UDP 8189
- coturn on the host network (it needs many ports) with the **same public address** as MediaMTX; `use-auth-secret` with `static-auth-secret` equal to `LIVEVIEW_ICE_TURN_SECRET`; `realm`, `external-ip`, `fingerprint`, `no-cli`; TLS on 5349 with its own certificate for `turn.<d>`; modern TLS only.
- **Must deny relaying to private and internal addresses** (`denied-peer-ip` for 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, 127.0.0.0/8, 169.254.0.0/16, the WireGuard subnet 10.100.0.0/16 and the cloud metadata address): otherwise a viewer could use TURN to reach the tunnel and the internal network. Quotas (`user-quota`, `total-quota`, `bps-capacity`) set from section 3.6. Relay port range limited (for example a few hundred ports) and opened in the firewall.
- `LIVEVIEW_ICE_STUN_URLS` / `LIVEVIEW_ICE_TURN_URLS` name `turn.<d>` (UDP 3478 and TLS 5349). Without TURN some customer networks cannot view (known limit); the real-network validation (G7) must include at least one such network.
- Firewall for media: UDP 8189 from anywhere; 3478 UDP/TCP, 5349 TCP, the relay range; WireGuard UDP 51820; HTTPS 443/80; SSH only from named admin addresses. **Everything else closed**, including 8080, 8888, 8889, 9997, 8554.

### 3.6 WireGuard hub, site gateway and edge MediaMTX
**Hub** (on the host): `wg0` 10.100.0.1/16; one `[Peer]` per gateway with `AllowedIPs = <gateway tunnel IP>/32` (the database stores each gateway's tunnel IP as a /32); no peer can reach another peer (forwarding between peers dropped in the firewall); the only traffic allowed from `wg0` to the host is TCP to the backend gateway port; the only traffic allowed from the MediaMTX container to `wg0` is TCP 8554 towards tunnel addresses. Preshared keys per peer. Backend gateway endpoints are published **only** on the hub address (`10.100.0.1:8080`), with `LIVEVIEW_GATEWAY_ALLOWED_CIDRS=10.100.0.0/16`. UNVERIFIED: that the backend sees the gateway's tunnel address (not a Docker gateway address) as the source; the network path is recorded at G5 (packet capture or counters at the hub) and confirmed with the real agent at G6, and the CIDR value follows what is observed.

**Gateway mini-PC** (per site): WireGuard client with `AllowedIPs = 10.100.0.1/32` only (never a default route), `PersistentKeepalive` for 4G NAT, MTU lowered for 4G; a **production agent** (blocker B1) that calls `GET /api/gateway/config` and `POST /api/gateway/heartbeat` every 5–10 s with its own agent token (limits: 12 config and 20 heartbeat requests per minute per gateway); an **edge MediaMTX** configured for production (blocker B5): RTSP bound to the tunnel address only, readable only from the hub's tunnel IP, API on loopback only, no HLS/WebRTC/RTMP/SRT, `rtspTransport: tcp`, cameras added as on-demand paths by the agent. The agent token and WireGuard private key live on the device (file mode 0600, owner only); camera addresses exist only in memory. Time synchronised (NTP), automatic restart, remote-update path, no inbound ports open on the site router.

**Capacity** (formula, to be filled with decision I5): site uplink ≈ sub-stream bitrate (about 1 Mbps at 720p, Phase 1 estimate; main streams are opt-in and larger) × cameras watched at that moment (the central server pulls each path once, however many viewers it has); media-host egress ≈ bitrate × concurrent viewers (caps: 4 sessions per customer, 10 per camera); TURN relays carry the same again for viewers that need them. 4G data: bitrate × viewing hours × cameras per site per day. Size CPU and bandwidth with headroom and set coturn quotas to match.

### 3.7 Exactly one backend replica
- One backend container, restart policy `unless-stopped`; `LIVEVIEW_DB_POOL_SIZE` (default 5) well under the role's connection limit.
- Why: the in-memory rate limiter, token cache and sweeper assume one instance (`backend/README.md`).
- Coolify's default rolling deployment starts the new container before stopping the old one, so two instances overlap for seconds (UNVERIFIED for the version used). Either configure stop-before-start for the backend resource, or accept and document seconds of doubled limits and two sweepers (both idempotent). Checked at G3 and after every deploy: **exactly one** backend container is running; an alert fires if two are seen for more than a few minutes.
- No autoscaling, no second replica "for safety". Multi-replica needs separate work (shared limiter), not planned.

---

## 4. Deployment sequence (gates; each gate needs its approval and leaves evidence)

| Gate | Purpose | Entry | Actions | Evidence / exit | Rollback |
|---|---|---|---|---|---|
| **G0** | Decisions and approvals | section 2 decided; `docs/supabase-deployment-readiness.md` section 6 steps 1–3 done | none on any system | decision records signed | none needed |
| **G1** | Staging rehearsal of the database | dedicated staging Supabase project; D1 done on it; R6 implemented and re-verified | create role, apply migrations 1→2→3 one at a time with checks, first admin, run the **local** backend against staging (not production), R7 limit and sign-out checks, rollback drill from README | outputs of every check; list of UNVERIFIED items now settled | drop schema/role on staging |
| **G2** | Production database | G1 passed; per-file approval with hashes; the Phase 3 items that plan marks "before production" are decided and done or consciously deferred in writing: **R7** (Auth limits, needs a settings change and a small backend change), **R9** (rate limiter robustness), **R10** (sign-out failure message, needs UI approval), **R12** (`sslmode=verify-full`, documentation corrections); R11 is optional. At this commit **R6, R7, R9, R10, R11 and R12 are all still open** (R1–R5 are done) | D1 on production; create role; apply 1, check, 2, check, 3, check; first admin; Auth settings (sign-ups off, key type, limits) | operations record entry | README rollback (valid only before real data) |
| **G3** | Application plane, streaming **off** | G2 passed; domains and DNS; secrets in the store (section 5, backend list without media values) | host hardening; Coolify, Traefik, nginx (fixed address), backend (one replica) and frontend deployed; `LIVEVIEW_TRUSTED_PROXY_IPS` set; monitoring baseline and backups started | smoke S1–S9 (section 7) pass with streaming off; one replica confirmed | redeploy previous image tag; DNS back |
| **G4** | Media plane, backend still **off** | G3 passed; firewall rules written | deploy central MediaMTX v1.22.1 pinned, coturn, TLS for stream origins; firewall; add to MediaMTX's configuration one **source-less path named `smoke-probe`** (nobody can read it; it exists so a read without credentials is judged by authentication, not refused earlier for an unknown path: measured, an unknown path answers 400/404 before authentication is consulted); **backend still answers 404 on the webhook, so MediaMTX refuses everything** | section 10 smoke script passes from the media host and from outside with `STREAM_PATH=smoke-probe`; open-port scan equals the allowed list | stop the MediaMTX and coturn containers; close the ports |
| **G5** | Tunnel and first gateway, **network level only** (lab camera or test pattern). While streaming is off the backend's gateway endpoints are inert (they refuse every agent token), so the agent itself cannot be tested here | G4 passed; gateway hardware; **production agent exists (B1)** for the device software checks | WireGuard hub, one peer, gateway device with WireGuard and edge MediaMTX; agent token issued by the admin screen (shown once) and stored on the device but **not yet accepted by the backend** | handshake and keepalive; central MediaMTX container reaches the edge's RTSP port over the tunnel (manual pull of a test path); the gateway can reach the backend's gateway port on the hub address and **the source address the backend would see is recorded** (packet capture or firewall counters at the hub; the backend does not log it); `AllowedIPs` and firewall rules match section 3.6; no inbound port open on the site router | revoke nothing in the backend (nothing was accepted yet): remove the peer, stop the device |
| **G6** | **Enable streaming** (separate approval); first moment the agent, heartbeat and gateway endpoints are exercised | G5 passed; all section 5 media secrets set; camera encryption key custody done (decision I8) | set the streaming variables (including `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` chosen from the recorded source address, `LIVEVIEW_TRUSTED_PROXY_IPS`); restart the single backend; start-up checks pass; run section 10 smoke again with streaming on; admin creates site, gateway, camera (camera disabled); the agent fetches its config and sends heartbeats; the source address seen by the backend is confirmed (S11) | smoke pass; gateway ONLINE and camera READY in the admin screen; agent heartbeat fields present; camera enabled only for an internal test customer | `LIVEVIEW_STREAMING_ENABLED=false` and restart (kill-switch level 3 in section 8) |
| **G7** | Real camera validation at the real uplink | G6 passed; camera facts (I6) | the matrix in section 6 | measured values recorded; failures fixed or accepted in writing | disable camera; revoke gateway |
| **G8** | Pilot customers | G7 passed; monitoring alerts tested; on-call named; rollback drill done in production | enable cameras for pilot customers | daily review for a defined period; go/no-go record | kill switches, section 8 |

No gate starts before the previous one is signed. No gate is combined with another.

---

## 5. Secret-store checklist (names only; values are never written down here, in chat, in git or in tickets)

Backend environment (from `backend/.env.example`):

| Name | Kind | Generated / obtained how (method) | Rotation note |
|---|---|---|---|
| `LIVEVIEW_DB_PASSWORD` | secret | password manager, at least 32 random characters, set on the role | rotate by `alter role` then restart |
| `LIVEVIEW_DB_URL`, `LIVEVIEW_DB_USER`, `LIVEVIEW_DB_POOL_SIZE` | configuration | host, `sslmode=verify-full`, role name | — |
| `SUPABASE_URL` | configuration | project settings | — |
| `SUPABASE_PUBLISHABLE_KEY` | key (server only) | project API keys page | rotate when the project key is rolled |
| `SUPABASE_SECRET_KEY` | **high-value secret** | project API keys page (secret key, not the legacy service role if avoidable) | rotate on suspicion; restart; verify login |
| `SUPABASE_JWT_VERIFICATION`, `SUPABASE_LEGACY_JWT_SECRET` | configuration / secret only if legacy mode | `JWKS` recommended | — |
| `LIVEVIEW_CORS_ALLOWED_ORIGINS`, `LIVEVIEW_SESSION_MAX_AGE`, `PORT` | configuration | empty / `7d` / `8080` | — |
| `LIVEVIEW_STREAMING_ENABLED` | switch | stays `false` until G6 | the kill switch |
| `LIVEVIEW_CAMERA_KEY_V1` (later `…_V2`), `LIVEVIEW_CAMERA_KEY_ACTIVE_VERSION` | **critical secret** | 32 random bytes, base64 (`openssl rand -base64 32` on a trusted machine) | **losing it makes every stored camera address unrecoverable**; sealed offline copy with two custodians; add a new version to rotate, never delete an old one still in use |
| `LIVEVIEW_MEDIA_API_URL`, `LIVEVIEW_MEDIA_WHEP_BASE_URL`, `LIVEVIEW_MEDIA_HLS_BASE_URL` | configuration | internal address; the two HTTPS stream origins | — |
| `LIVEVIEW_MEDIA_API_USER`, `LIVEVIEW_MEDIA_API_PASSWORD` | secret | password manager; exists **only** in the backend (MediaMTX forwards what it receives to the webhook) | rotate with a restart |
| `LIVEVIEW_MEDIA_WEBHOOK_SECRET` | secret, **also inside MediaMTX's webhook address** | `openssl rand -hex 24` (48 characters; letters/digits only) | appears in a URL, so treat any log leak as exposure (`docs/cctv-phase-c.md` section 4 rule 6); rotate in both places and restart both |
| `LIVEVIEW_MEDIA_WEBHOOK_ALLOWED_IPS` | configuration | MediaMTX's fixed internal address | — |
| `LIVEVIEW_GATEWAY_ALLOWED_CIDRS` | configuration, **required** | the WireGuard subnet | — |
| `LIVEVIEW_TRUSTED_PROXY_IPS` | configuration, **exact address** | the nginx container's fixed address, dots escaped | — |
| `LIVEVIEW_ICE_STUN_URLS`, `LIVEVIEW_ICE_TURN_URLS` | configuration | `turn.<d>` URLs | — |
| `LIVEVIEW_ICE_TURN_SECRET` | secret, **same value as coturn's `static-auth-secret`** | password manager, long random | rotate in both, restart both |
| `LIVEVIEW_STREAMING_MEDIA_TOKEN_TTL`, `…_SESSION_MAX`, `…_EDGE_SOURCE_TEMPLATE` | optional configuration | defaults 5 min, 30 min, `rtsp://{tunnelIp}:8554/{path}` | — |

Outside the backend (proposed names; pick them when the artifacts are written):

| Name | Where | Purpose |
|---|---|---|
| `MTX_AUTHHTTPADDRESS` | central MediaMTX environment | the webhook address with the secret above |
| `MTX_WEBRTCADDITIONALHOSTS`, `MTX_WEBRTCALLOWORIGINS`, `MTX_HLSALLOWORIGINS` | central MediaMTX | public address and the app origin (configuration) |
| `COTURN_STATIC_AUTH_SECRET`, TURN certificate key | coturn | equals `LIVEVIEW_ICE_TURN_SECRET`; TLS private key for `turn.<d>` |
| TLS private keys | Traefik / certificate store | issued and renewed automatically; access restricted |
| `WG_HUB_PRIVATE_KEY`, `WG_PEER_<SITE>_PSK` | hub | tunnel keys; one preshared key per site |
| `WG_PRIVATE_KEY` (per gateway) | the gateway device only | never leaves the device; the hub only needs the public key |
| `LVGW_AGENT_TOKEN` (per gateway) | the gateway device only | issued by the admin screen (shown once, stored as a hash); replaced by issuing a new one; revoked with the gateway |
| per-camera read-only account | entered by an admin in the admin screen | stored encrypted in the database, never shown again; one account per camera, not the camera's admin account |
| `COOLIFY_API_TOKEN`, registry credentials | CI / operator | deploy access only |
| `BACKUP_ENCRYPTION_KEY` (if backups are exported) | operators | decryptable only by named custodians |
| SMTP credential (if custom SMTP is chosen, D2) | Supabase Auth settings | outbound mail |
| Supabase organisation and project access | people, not variables | two-factor required; named members only |

Rules: values are generated on a trusted machine or by the platform; delivered only into the secret store; never typed into chat, tickets, shell history or git; the repository's `.env*` stay git-ignored (VERIFIED: `.gitignore`); every secret has an owner, a rotation procedure above and a last-rotated date in the operations record; secrets that appear in a URL (the webhook secret) are the first to rotate after any log exposure.

---

## 6. Real CCTV camera validation (gate G7)

Prerequisites: camera facts (I6) known; a **read-only** camera account; the sub-stream set to **H.264** (H.265-only cameras are not playable without transcoding); keyframe interval about 1–2 s; RTSP over TCP; camera clock set; the camera reachable only from the gateway's LAN.

| # | Check | Pass (proposed target) |
|---|---|---|
| V1 | Gateway reports the camera READY; probe reports codec, size, fps, bitrate | READY within 2 heartbeats; codec H.264 |
| V2 | First picture, WebRTC, from a normal broadband customer network | median ≤ 3 s, worst ≤ 6 s (local test: 0.5–1.4 s) |
| V3 | First picture, HLS fallback (WebRTC blocked) | ≤ 6 s (local test 1.2–1.7 s) |
| V4 | A customer network that needs TURN (mobile data or restrictive Wi-Fi) | picture starts; relay used; no relay to private addresses possible |
| V5 | Renewal across the 30-minute session cap, over a 2-hour soak | picture continues; each renewal interrupts ≤ 2 s |
| V6 | Uplink at the real site speed, one and two simultaneous cameras | no sustained stalls; measured uplink recorded; 4G data per viewing hour recorded |
| V7 | Nobody watching | nothing pulled from the camera or sent over the uplink after the close-after timers (central about 60 s, edge about 70 s) |
| V8 | Disable the camera while viewed | viewer cut off within 5 s; new sessions refused |
| V9 | Revoke the gateway while viewed | cut off within 5 s; camera and paths removed |
| V10 | Customer signs out, or changes password, while viewing | live view ends; old token refused |
| V11 | Outside viewing hours | refused; running session ends at the window end |
| V12 | Gateway reboot; uplink loss for 2 minutes; WireGuard handshake loss | status goes OFFLINE within 90 s; recovers by itself; no stale READY |
| V13 | Viewer caps (4 per customer, 10 per camera) and reload/close cleanup | slots free again after leaving |
| V14 | Devices: current Chrome/Android, Safari on iOS 17.1 or later, desktop | works; iOS earlier than 17.1 documented as unsupported |
| V15 | Secrets: scan gateway, edge, central, coturn, proxy and backend logs and the customer-facing bundle | no camera address, password, token, secret in any of them |
| V16 | Camera credentials never leave the gateway except in `/api/gateway/config` over the tunnel | confirmed by capture on the public interface |

Record every value (as the local `measured.json` does) and keep it with the deployment record. Targets above are proposals for approval, not measured facts.

---

## 7. Post-deployment security smoke tests

Run at G3 (streaming off, S1–S9), G4 and G6 (all, from both vantage points), after every deployment that touches the proxy, MediaMTX, the backend image, secrets or the firewall, and monthly.

| # | Test | Expected |
|---|---|---|
| S1 | `tools/cctv-smoke/smoke-unauthenticated.mjs` on the media host (Control API, webhook as MediaMTX reaches it) and from outside (WHEP, HLS, public origins) with the variables in `docs/cctv-phase-c.md` section 10 | every line PASS; exit code 0 |
| S2 | Open-port scan from outside | only 80/443, UDP 8189 (and TCP 8189 if enabled), 3478, 5349, the relay range, UDP 51820, SSH only from allowed addresses |
| S3 | `/internal/**`, `/actuator/**`, `/api/gateway/**` on every public origin (the script probes the first two; `/api/gateway/config` and `/api/gateway/heartbeat` are checked with `curl` until the script is extended, which is a small tooling change needing approval) | 404 from the proxy (never the backend's 401) |
| S4 | Unauthenticated `/api/**`; a state-changing request without the CSRF header | 401; 403 |
| S5 | Cookies after login | `lv_at`, `lv_rt`: Secure, HttpOnly, SameSite=Strict; `XSRF-TOKEN`: Secure, SameSite=Strict, readable by the app |
| S6 | Customer A against customer B's project, camera and session ids | 404 |
| S7 | Forged `X-Forwarded-For` from outside (for example `10.100.0.5`, `127.0.0.1`) | ignored: the audit row and rate-limit identity show the real address |
| S8 | Supabase Data API with the publishable key against the `liveview` schema | refused; no rows |
| S9 | Time on every host | synchronised (NTP) within one second; JWT checks allow 30 s, viewing hours and token windows depend on it |
| S10 | Streaming default: before G6 the customer status/stream endpoints answer 404 and the webhook 404 | confirmed |
| S11 | After G6: gateway endpoints from the public internet refused; from the tunnel accepted; source address in the audit equals the tunnel address | confirmed |
| S12 | One backend replica; MediaMTX version string equals 1.22.1; coturn denies a relay to a private address | confirmed |
| S13 | Log and bundle scan for secrets (camera, tokens, `lvgw_`, webhook secret, TURN secret, keys) | none; webhook secret not in proxy or backend access logs |
| S14 | Backup restore test into a scratch project | restore works; documented time |

Any FAIL is a rollback trigger for the gate in progress (section 8).

---

## 8. Rollback plan

**Triggers:** any smoke FAIL; an unexpected 2xx from the webhook; any cross-customer data or stream access; secrets found in a log or bundle; more than one backend replica running and not explained; unrecoverable camera key problems; sustained auth failures after a change; a customer-visible outage not fixed within the agreed window.

**Kill switches, mildest first** (each is quick and independent):
1. **Camera** — admin disables it: its sessions are revoked and disconnected (measured about 0.1 s).
2. **Gateway** — admin revokes it: token dead, all its cameras disabled and cut off.
3. **Streaming** — `LIVEVIEW_STREAMING_ENABLED=false` and restart the single backend: customer endpoints and the webhook answer 404, MediaMTX therefore refuses every new connection, gateway endpoints do nothing. Connections already playing continue until their end time (30 minutes at most) unless level 4 is also used.
4. **Media plane** — stop central MediaMTX (or close the stream origins in the proxy and UDP 8189 in the firewall): everything stops at once.
5. **Application** — redeploy the previous backend image tag (tags kept for at least the last three releases); nginx/frontend likewise. The database changes are additive, and `supabase/README.md` states that the earlier backend keeps working after migration 3 (stated, not covered by an automated test: rehearse it at G1).
6. **Database** — migrations are rolled back only **before any real data exists** (README rollback). After that: restore from backup or point-in-time recovery into a scratch project first, compare, then decide; never restore over production unattended.
7. **Secrets** — after any suspected exposure rotate in this order: webhook secret (backend and MediaMTX, restart both), gateway tokens (issue new, revoke old), Control API password, TURN secret (backend and coturn), `SUPABASE_SECRET_KEY`, database password; the camera encryption key is rotated only by adding a new version (never delete one in use). Customers may need to sign in again after Supabase key changes.

**Per gate:** the "Rollback" column in section 4. A rollback drill (levels 1–4 and a backend image rollback) is performed once on staging and once in production before G8, and timed.

**After a rollback:** record cause and times; fix; repeat the failed gate from its entry; no skipping.

---

## 9. Monitoring and operational requirements

Today only the health endpoint is exposed (`/actuator/health`, internal only) and MediaMTX metrics are disabled by design; so most of the following needs an external monitor, log search and SQL queries (blocker B6, decision I7).

| # | What to watch | Source | Alert when (proposed) |
|---|---|---|---|
| M1 | App origin and stream origins over HTTPS (synthetic check from outside) | external uptime monitor | down 2 minutes |
| M2 | Backend health (internal) and **number of backend containers** | probe on the host / Coolify | not healthy 1 minute; more than 1 for 5 minutes |
| M3 | TLS certificate expiry (app, stream, TURN) | external check | fewer than 21 days |
| M4 | Gateway silent: gateway `last_seen_at` older than 90 s; camera not READY while enabled | database query / admin screen | any enabled camera not READY for 5 minutes |
| M5 | WireGuard handshake age and uplink latency per site | heartbeat fields (`wgHandshakeAgeSeconds`, `uplinkLatencyMs`) | handshake older than 3 minutes |
| M6 | Grants refused (`STREAM_DENIED` rate), grant success rate, start-up time and outcome per session | `audit_logs`, `stream_sessions` (`startup_ms`, `outcome`, `protocol`) | refusals spike; FAILED share above an agreed percentage |
| M7 | Sign-in failures and rate-limit hits | `audit_logs` (`LOGIN_FAILED`), logs | spike over baseline |
| M8 | Backend log errors that mean a security or media problem | log search | any of: "Live-view sessions of user … could not be revoked", "Disconnecting a revoked viewer failed" repeated, "Media path reconcile failed", "A stored camera address could not be recovered", "Unhandled error" |
| M9 | Central MediaMTX and coturn: process up, CPU, memory, network egress, active sessions | host metrics; MediaMTX Control API from the backend host only | CPU or bandwidth above 80% for 10 minutes |
| M10 | Host: disk, memory, CPU, clock offset, container restarts, firewall changes | host agent | thresholds per host |
| M11 | Supabase: database connections, errors, Auth rate-limit responses, storage use, backup status | Supabase dashboard / logs | connections near limit; any Auth 429 |
| M12 | Webhook answers against grants: count of 2xx on `/internal/mediamtx/auth` compared with `STREAM_GRANTED` rows and Control API calls in the same period | log search and `audit_logs` | 2xx answers clearly exceed what grants and API calls explain (valid allows are 2xx, so only the mismatch is an alarm) |
| M13 | Daily smoke S1 from outside | scheduled job | any FAIL |

Operational requirements: logs at INFO (never DEBUG in production; DEBUG prints the webhook secret from request URLs), shipped to a store with limited access and a retention period; the webhook secret masked in any access log; audit-log export to external storage and a retention decision for IP addresses, user agents and typed e-mails (R6-11, R12); access to Coolify, Supabase, the host and the secret store limited to named people with two-factor; time synchronisation on all hosts and gateways; patching schedule for the host, Docker, MediaMTX (pinned: updated deliberately), coturn and the gateway devices; documented restore test (S14) and rollback drill; on-call contact for outages and a customer message template.

---

## 10. Required approvals, dependencies, remaining risks and blockers

**Approvals still required (each separate, in this order):** decisions I1–I8 → R8 and D1 (database document) → R6 edits → per-file migration approval with hashes → role creation → R7, R9, R10, R12 (and optionally R11) before production → each deployment gate G1–G8 → **enable streaming (G6)** → pilot customers (G8). A request to build the missing artifacts (section 1, right column) and the production gateway agent is also a separate approval; **Phase D is not started and is not implied.** The scope proposed for it is `docs/phase-d-gateway-agent-scope.md`; the decisions and information the owner must supply are in `docs/cctv-owner-decisions.md`, which also lists which gates each open item blocks.

**Blockers**

| ID | Blocker | Needs |
|---|---|---|
| B1 | No production gateway agent (only the test stand-in) | scope and approval to build and test it (this is new development) |
| B2 | No deployment artifacts: Dockerfiles, compose/Coolify definitions, nginx, coturn, WireGuard, systemd, firewall rules | approval to author them (documents and configuration, then rehearsal at G1–G5) |
| B3 | Supabase prerequisites: D1, R8, R6, role, rehearsal | `docs/supabase-deployment-readiness.md` section 6 |
| B4 | Decisions I1–I8, domains, hosting account, public IPv4 | project owner |
| B5 | Production edge-MediaMTX configuration and gateway hardware image | part of B1/B2 |
| B6 | Monitoring, alerting, log storage and backups undefined | decision I7; setup before G3 |
| B7 | Camera facts and a real camera and site for G7 | project owner |
| B8 | R7: Supabase Auth limits shared by all customers behind one backend address; R9, R10, R12 also marked "before production" | staging project; separate approvals (code and UI changes) |
| B9 | Docker is not installed on the development machine (decision D8 of the Phase 1 plan, still open), so container images cannot be built and verified locally before Coolify | install Docker, or build and verify images on a build host |

**Risks (accepted only if recorded)**
1. Coolify behaviours are UNVERIFIED until G3: rolling-deploy overlap, proxy forwarded-header handling, fixed container addresses, source-address preservation for the tunnel and webhook.
2. The tunnel's source address as seen by the backend (S11) decides the shape of `LIVEVIEW_GATEWAY_ALLOWED_CIDRS`.
3. WebRTC reachability depends on customer networks; TURN is mandatory in practice and carries bandwidth cost.
4. H.265-only cameras cannot be played without transcoding; iOS earlier than 17.1 unsupported.
5. Physical access to a site gateway exposes its agent token and WireGuard key (not the camera password at rest); mitigated by revocation and per-camera read-only accounts.
6. The webhook secret is in a URL; log hygiene (INFO only, masked access logs) is a standing duty.
7. Open Phase C items remain as documented in `docs/cctv-phase-c.md` section 11 (revoke-then-kick race, `AfterCommit` behaviour, no retention, and so on).
8. Single backend replica means a short outage at each restart and no redundancy (accepted in `backend/README.md`).
