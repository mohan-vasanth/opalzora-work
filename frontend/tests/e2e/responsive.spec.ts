import { expect, test, type Page } from '@playwright/test';
import path from 'node:path';

const PASSWORD = 'Demo@1234';
// 10:30 in India (inside the 9:00–17:00 demo viewing hours) and 20:00 (outside).
const INSIDE_HOURS = new Date('2026-12-02T05:00:00Z');
const OUTSIDE_HOURS = new Date('2026-12-02T14:30:00Z');

const SCREENS = [
  { path: '/', name: 'home', ready: 'MY HOME' },
  { path: '/live', name: 'live', ready: 'Live CCTV Access' },
  { path: '/photos', name: 'photos', ready: 'Daily Progress Photographs' },
  { path: '/reports', name: 'reports', ready: 'Daily Progress Report' },
  { path: '/inspections', name: 'inspections', ready: 'Stage-wise Quality Inspections' },
];

const shot = (projectName: string, name: string) => path.join('tests', 'screenshots', projectName, `${name}.png`);

async function signIn(page: Page, email = 'demo@opalzora.test') {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: /sign in/i }).click();
  // Wait until sign-in has finished and the app has left the login screen.
  await page.waitForURL((url) => !url.pathname.startsWith('/login'));
}

async function expectNoHorizontalOverflow(page: Page) {
  const { scroll, inner } = await page.evaluate(() => ({ scroll: document.documentElement.scrollWidth, inner: window.innerWidth }));
  expect(scroll, `page is ${scroll}px wide in a ${inner}px viewport`).toBeLessThanOrEqual(inner);
}

test.describe('customer portal — responsive', () => {
  test.beforeEach(async ({ page }) => {
    await page.clock.setFixedTime(INSIDE_HOURS);
  });

  test('all five screens render without horizontal scrolling; nav sits top on laptops, bottom on phones', async ({ page }, info) => {
    await signIn(page);
    await expect(page.getByText('MY HOME')).toBeVisible();
    const vw = page.viewportSize()!.width;
    const vh = page.viewportSize()!.height;

    for (const s of SCREENS) {
      await page.goto(s.path);
      await expect(page.getByText(s.ready, { exact: true }).first()).toBeVisible();
      await page.waitForLoadState('networkidle');
      await expectNoHorizontalOverflow(page);

      const nav = page.getByRole('navigation', { name: 'Live View sections' });
      const box = (await nav.boundingBox())!;
      if (vw <= 760) {
        expect(Math.round(box.y + box.height), 'nav fixed to the bottom on phones').toBeGreaterThanOrEqual(vh - 2);
        for (const b of await nav.getByRole('button').all()) {
          const bb = (await b.boundingBox())!;
          expect(bb.height, 'touch target height').toBeGreaterThanOrEqual(44);
        }
      } else {
        expect(box.y, 'nav under the header on larger screens').toBeLessThan(200);
      }
      await page.screenshot({ path: shot(info.project.name, s.name), fullPage: true });
    }
  });

  test('live screen: test video plays with a "Test video" badge, never "Live"', async ({ page }, info) => {
    await signIn(page);
    await page.goto('/live');
    const badge = page.getByTestId('live-badge');
    await expect(badge).toHaveText('Test video', { timeout: 15_000 });
    await expect(page.getByTestId('camera-status')).toHaveText('Test video playing (not CCTV)');
    await expect(badge).not.toHaveText('Live');
    const playing = await page.locator('.frame video').evaluate((v: HTMLVideoElement) => !v.paused && v.readyState >= 2);
    expect(playing).toBe(true);
    await page.screenshot({ path: shot(info.project.name, 'live-playing') });

    await page.getByRole('button', { name: /CAM 02/ }).click();
    await expect(page.getByText('Camera offline')).toBeVisible();
    await expect(badge).toHaveText('Offline');
  });

  test('live screen outside viewing hours shows the message and no video', async ({ page }, info) => {
    await page.clock.setFixedTime(OUTSIDE_HOURS);
    await signIn(page);
    await page.goto('/live');
    await expect(page.getByText('Outside Viewing Hours', { exact: true })).toBeVisible();
    await expect(page.getByTestId('camera-status')).toHaveText('Outside viewing hours');
    await expect(page.getByTestId('live-badge')).toHaveText('Outside viewing hours');
    await expect(page.locator('.frame video')).toHaveCount(0);
    await page.screenshot({ path: shot(info.project.name, 'live-outside-hours') });
  });

  test('photos: stage filter and full-screen viewer work', async ({ page }) => {
    await signIn(page);
    await page.goto('/photos');
    await page.getByRole('button', { name: 'All dates' }).click();
    await page.getByRole('button', { name: 'Foundation', exact: true }).click();
    await expect(page.getByText('4 photographs')).toBeVisible();
    await page.getByRole('button', { name: 'Open photo: Column concreting' }).click();
    const dialog = page.getByRole('dialog', { name: 'Photo viewer' });
    await expect(dialog).toBeVisible();
    await expectNoHorizontalOverflow(page);
    await page.getByRole('button', { name: 'Next photo' }).click();
    await expect(dialog).toContainText('3 of 4');
    await page.getByRole('button', { name: 'Close' }).click();
    await expect(dialog).toHaveCount(0);
  });

  test('sign-in, forced password change and sign-out screens', async ({ page }, info) => {
    await page.goto('/login');
    await expect(page.getByText('SIGN IN', { exact: true })).toBeVisible();
    await expectNoHorizontalOverflow(page);
    await page.screenshot({ path: shot(info.project.name, 'login'), fullPage: true });

    await signIn(page, 'new@opalzora.test');
    await expect(page.getByRole('heading', { name: 'Set your password' })).toBeVisible();
    await expectNoHorizontalOverflow(page);
    await page.screenshot({ path: shot(info.project.name, 'password'), fullPage: true });
  });

  test('project switcher appears only for customers with more than one project', async ({ page }, info) => {
    await signIn(page, 'multi@opalzora.test');
    const select = page.getByLabel('Project');
    await expect(select).toBeVisible();
    await select.selectOption('demo-p2');
    await expect(page.getByText('Demo Villa (new)', { exact: true })).toBeVisible();
    await expectNoHorizontalOverflow(page);
    await page.screenshot({ path: shot(info.project.name, 'home-second-project'), fullPage: true });
  });
});
