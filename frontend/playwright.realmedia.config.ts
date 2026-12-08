import { defineConfig } from '@playwright/test';

const API_PORT = 8083;
const WEB_PORT = 5177;

/** Shared with the spec, which starts the media processes and sits between MediaMTX and the backend's webhook. */
export const REALMEDIA = {
  apiPort: API_PORT,
  webPort: WEB_PORT,
  webhookSecret: 'local-real-media-secret-0123456789-abcdefghij',
  mediaApiUser: 'local-media-service',
  mediaApiPassword: 'local-media-api-password-Xy7',
  tokenTtl: '30s',
  sessionMax: '90s',
};

const props = [
  `-Dserver.port=${API_PORT}`,
  '-Dliveview.test.streaming=true',
  '-Dliveview.test.real-media=true',
  `-Dliveview.streaming.media.api-url=http://127.0.0.1:19998`,
  `-Dliveview.streaming.media.api-user=${REALMEDIA.mediaApiUser}`,
  `-Dliveview.streaming.media.api-password=${REALMEDIA.mediaApiPassword}`,
  `-Dliveview.streaming.media.whep-base-url=http://127.0.0.1:18889`,
  `-Dliveview.streaming.media.hls-base-url=http://127.0.0.1:18888`,
  `-Dliveview.streaming.media.webhook-secret=${REALMEDIA.webhookSecret}`,
  `-Dliveview.streaming.media.edge-source-template=rtsp://127.0.0.1:18555/{path}`,
  `-Dliveview.streaming.media.token-ttl=${REALMEDIA.tokenTtl}`,
  `-Dliveview.streaming.media.session-max=${REALMEDIA.sessionMax}`,
].join(' ');

/**
 * Real media, local only: the backend (throwaway PostgreSQL + Supabase stand-in, streaming ON) talks to a REAL MediaMTX
 * on 127.0.0.1. The spec starts the camera simulator, the edge relay, the central server and FFmpeg itself, from the
 * binaries in CCTV_TEST_BIN (see tools/cctv-local-test/README.md). Nothing here can reach a network outside this machine.
 */
export default defineConfig({
  testDir: 'tests/realmedia',
  timeout: 300_000,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: `http://localhost:${WEB_PORT}`,
    channel: 'chrome',
    headless: true,
    timezoneId: 'Asia/Kolkata',
    locale: 'en-IN',
    viewport: { width: 1280, height: 800 },
  },
  projects: [{ name: 'realmedia-1280' }],
  webServer: [
    {
      command: `${process.platform === 'win32' ? '..\\backend\\mvnw.cmd' : '../backend/mvnw'} -f ../backend/pom.xml -B -ntp -q spring-boot:test-run -Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication "-Dspring-boot.run.jvmArguments=${props}"`,
      url: `http://localhost:${API_PORT}/actuator/health`,
      reuseExistingServer: false,
      timeout: 240_000,
    },
    {
      command: `npx vite --port ${WEB_PORT} --strictPort`,
      url: `http://localhost:${WEB_PORT}`,
      env: { BACKEND_URL: `http://localhost:${API_PORT}` },
      reuseExistingServer: false,
      timeout: 60_000,
    },
  ],
});
