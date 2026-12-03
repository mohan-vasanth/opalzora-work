import { expect, test, type Page } from '@playwright/test';
import path from 'node:path';

// Phase 4G — phone-width layout of the admin dashboard (read-only checks; runs after the desktop admin tests).
const shot = (name: string) => path.join('tests', 'screenshots', 'admin', `phone-${name}.png`);

async function asAdmin(page: Page) {
  await page.goto('/login');
  await page.getByLabel('Email').fill('admin@opalzora.test');
  await page.getByLabel('Password', { exact: true }).fill('Test-Passw0rd-2026');
  await page.getByRole('button', { name: /sign in/i }).click();
  await expect(page.getByRole('heading', { name: 'Dashboard' })).toBeVisible();
}

async function noHorizontalOverflow(page: Page, where: string) {
  const { scroll, inner } = await page.evaluate(() => ({ scroll: document.documentElement.scrollWidth, inner: window.innerWidth }));
  expect(scroll, `${where}: page is ${scroll}px wide in a ${inner}px viewport`).toBeLessThanOrEqual(inner);
}

test('every admin screen fits a phone, with a slide-in menu', async ({ page }) => {
  await asAdmin(page);
  await noHorizontalOverflow(page, 'dashboard');
  await page.screenshot({ path: shot('dashboard'), fullPage: true });

  for (const [label, heading] of [['Customers', 'Customers'], ['Projects', 'Projects'], ['Cameras', 'Cameras'], ['Photos', 'Photos'], ['Reports', 'Reports'], ['Inspections', 'Inspections']] as const) {
    await page.getByRole('button', { name: 'Open menu' }).click();
    await expect(page.getByRole('navigation', { name: 'Admin sections' })).toBeVisible();
    await page.getByRole('navigation', { name: 'Admin sections' }).getByRole('link', { name: label }).click();
    await expect(page.getByRole('heading', { name: heading, level: 1 })).toBeVisible();
    await page.waitForLoadState('networkidle');
    await expect(page.locator('.ad-side')).not.toHaveClass(/open/); // the drawer closes after navigating
    await page.waitForTimeout(350);                                  // let its 200 ms slide-out finish before the screenshot
    await noHorizontalOverflow(page, label);
    await page.screenshot({ path: shot(label.toLowerCase()), fullPage: true });
  }
});

test('lists, forms and dialogs stay inside the screen', async ({ page }) => {
  await asAdmin(page);
  await page.goto('/admin/customers');
  await expect(page.getByRole('table', { name: 'Customers' })).toBeVisible();
  await noHorizontalOverflow(page, 'customers table');            // the table scrolls inside its own wrapper
  await page.getByRole('button', { name: /New customer/ }).click();
  const dialog = page.getByRole('dialog', { name: 'New customer' });
  await expect(dialog).toBeVisible();
  const box = (await dialog.boundingBox())!;
  expect(box.x).toBeGreaterThanOrEqual(0);
  expect(box.x + box.width).toBeLessThanOrEqual(390);
  await noHorizontalOverflow(page, 'customer dialog');
  await page.screenshot({ path: shot('new-customer'), fullPage: false });
  await page.keyboard.press('Escape');
  await expect(dialog).toHaveCount(0);

  await page.goto('/admin/projects?new=1');
  const pd = page.getByRole('dialog', { name: 'New project' });
  await expect(pd).toBeVisible();
  await noHorizontalOverflow(page, 'project dialog');
});

test('menu items and buttons are touch-friendly', async ({ page }) => {
  await asAdmin(page);
  await page.getByRole('button', { name: 'Open menu' }).click();
  for (const link of await page.getByRole('navigation', { name: 'Admin sections' }).getByRole('link').all()) {
    expect((await link.boundingBox())!.height).toBeGreaterThanOrEqual(44);
  }
});
