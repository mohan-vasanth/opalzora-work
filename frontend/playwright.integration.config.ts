import { defineConfig } from '@playwright/test';

const API_PORT = 8081;
const WEB_PORT = 5175;

/**
 * Frontend ↔ backend integration tests.
 * Starts the real Spring Boot backend (local harness: throwaway PostgreSQL with the real migrations and
 * the local Supabase Auth stand-in — nothing touches Supabase) and the React app in normal API mode
 * (not demo mode), then drives it in the locally installed Google Chrome.
 */
export default defineConfig({
  testDir: 'tests/integration',
  timeout: 60_000,
  workers: 1,
  reporter: [['list']],
  use: {
    baseURL: `http://localhost:${WEB_PORT}`,
    channel: 'chrome',
    headless: true,
    timezoneId: 'Asia/Kolkata',
    locale: 'en-IN',
  },
  projects: [
    // Customer-portal integration tests (Phases 3, 4). The admin specs run in their own projects, after these,
    // because they create projects and customers that the customer-portal tests do not expect to see.
    { name: 'desktop-1280', testIgnore: /admin.*\.integration\.spec/, use: { viewport: { width: 1280, height: 800 } } },
    { name: 'phone-390', testIgnore: /admin.*\.integration\.spec/, use: { viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true } },
    // Admin dashboard (Phase 4G)
    { name: 'admin-1280', testMatch: /admin\.integration\.spec/, use: { viewport: { width: 1280, height: 800 } } },
    { name: 'admin-390', testMatch: /admin-mobile\.integration\.spec/, use: { viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true } },
  ],
  webServer: [
    {
      command: `${process.platform === 'win32' ? '..\\backend\\mvnw.cmd' : '../backend/mvnw'} -f ../backend/pom.xml -B -ntp -q spring-boot:test-run -Dspring-boot.run.main-class=com.opalzora.liveview.TestLiveViewApplication -Dspring-boot.run.jvmArguments=-Dserver.port=${API_PORT}`,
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
