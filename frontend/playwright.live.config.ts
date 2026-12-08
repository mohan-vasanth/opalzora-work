import { defineConfig } from '@playwright/test';

const API_PORT = 8082;
const WEB_PORT = 5176;

/**
 * Live-viewing tests against the real backend with streaming switched ON (local harness only: throwaway PostgreSQL,
 * local Supabase Auth stand-in, and a FAKE media server, so no video can play). Kept apart from the integration config
 * so the default suites keep running with streaming OFF, exactly as it is shipped.
 */
export default defineConfig({
  testDir: 'tests/live',
  timeout: 90_000,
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
  projects: [{ name: 'live-1280' }],
  webServer: [
    {
      command: `${process.platform === 'win32' ? '..\\backend\\mvnw.cmd' : '../backend/mvnw'} -f ../backend/pom.xml -B -ntp -q spring-boot:test-run -Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication "-Dspring-boot.run.jvmArguments=-Dserver.port=${API_PORT} -Dliveview.test.streaming=true"`,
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
