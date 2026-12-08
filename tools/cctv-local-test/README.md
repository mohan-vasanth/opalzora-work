# Local real-media test (CCTV live streaming)

A throw-away harness that proves the live-streaming path with **real** software, entirely on this machine: nothing is deployed,
nothing leaves `127.0.0.1`, no production secret is involved. Every user name, password and key in here is made up for the test.

```
FFmpeg (synthetic 640x360 H.264 picture)
   │ RTSP publish
   ▼
camera simulator  (MediaMTX, password-protected, 127.0.0.1:18554)     ← stands in for the CCTV camera on a site LAN
   ▲ RTSP pull, on demand
edge relay        (MediaMTX, 127.0.0.1:18555, API 19997)              ← stands in for the relay on the site gateway
   ▲ RTSP pull, on demand                                              ▲ the stand-in agent (agent.mjs) adds the paths
central server    (MediaMTX, WebRTC 18889, HLS 18888, API 19998)      │  after GET /api/gateway/config, and reports
   ▲ WHEP / HLS with Authorization: Bearer <token>                    │  probe results to POST /api/gateway/heartbeat
real Chrome (headless) running the real customer Live page ── backend (throwaway PostgreSQL, streaming ON)
                                  every viewer and API call is authenticated by the backend's webhook
```

## What it checks (`frontend/tests/realmedia/realmedia.spec.ts`)

1. Setup through the real admin API; the agent fetches its config; the camera becomes READY from a real RTSP probe.
2. The real player plays the real picture over **WebRTC**, then renews its session past the cap.
3. With WebRTC unavailable, it falls back to **HLS** with the `Authorization` header (cookie / CORS behaviour recorded).
4. Nothing is pulled from the camera while nobody watches; the pull stops after the last viewer leaves.
5. Start deadline, path binding, missing and garbage tokens; WebRTC and HLS cut off at the session end.
6. Disabling a camera cuts off a WebRTC viewer and an HLS viewer (kick after commit).
7. The Control API and the webhook refuse callers without credentials; MediaMTX's *fail-open* on an unparsable webhook
   answer is reproduced against a stub, and shown to be impossible from this backend.
8. What MediaMTX actually sends to the webhook, and a scan of every process log for secrets.

Measured values are printed as `MEASURED …` lines and written to `frontend/tests/screenshots/realmedia/logs/measured.json`.

## Running it

1. Download **MediaMTX v1.22.1** (`mediamtx_v1.22.1_windows_amd64.zip` from the official GitHub release; sha256
   `6e089bab90e6bc95ac1493665935c27c6f0c317df085785f14ed704c366b80a2`) and an **FFmpeg** build with libx264.
   Check the hashes. Put them into a folder that is **not** in the repository:

   ```
   <bin>/mediamtx/mediamtx.exe        (plus LICENSE)
   <bin>/ffmpeg.exe                   (or <bin>/ffmpeg/ffmpeg.exe)
   ```
2. From `frontend/`:

   ```
   set CCTV_TEST_BIN=<bin>
   npx playwright test -c playwright.realmedia.config.ts
   ```

   (Chrome must be installed; the config starts the backend on port 8083 and Vite on 5177, and the spec starts the media
   processes and stops them again.) It takes about nine minutes: the session cap is 90 s and the test waits for it.

Files here: `mediamtx-camera.yml`, `mediamtx-edge.yml`, `mediamtx-central.yml` (configs), `agent.mjs` (stand-in gateway agent,
also usable on its own), `processes.mjs` (starts and stops the processes). The backend refuses loopback camera addresses, so
the stored address is a made-up private one (`192.168.50.10:554`) that the stand-in agent maps to the simulator.
