import { expect, test, type Page } from '@playwright/test';

// Accounts from the backend's local test harness (backend/src/test/resources/db/seed-test.sql).
const PASSWORD = 'Test-Passw0rd-2026';
const TEMP_PASSWORD = 'Temp-Passw0rd-2026';
const NEW_PASSWORD = 'Home-Sweet-Home-2027';
const PROJECT_B1 = '10000000-0000-4000-8000-00000000000c';

async function signIn(page: Page, email: string, password = PASSWORD) {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(password);
  await page.getByRole('button', { name: /sign in/i }).click();
}

async function projectOptions(page: Page) {
  return page.getByLabel('Project').locator('option').allTextContents();
}

test.describe('frontend ↔ backend integration (real API mode)', () => {
  test('customer signs in and sees only their own projects, from the database', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await expect(page.getByText('A Residence (test)', { exact: true })).toBeVisible();
    await expect(page.getByText('Customer A (test)', { exact: true })).toBeVisible();
    await expect(page.getByRole('progressbar', { name: /Current stage: Plinth & floor base/ })).toHaveAttribute('aria-valuenow', '24');
    const options = await projectOptions(page);
    expect(options).toHaveLength(2);
    expect(options.join(' ')).not.toContain('B House');
    await expect(page.getByText('DEMO MODE')).toHaveCount(0);
  });

  test('session cookies are HttpOnly, Secure, SameSite=Strict and invisible to JavaScript', async ({ page, context }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await expect(page.getByText('MY HOME')).toBeVisible();
    const cookies = await context.cookies();
    const access = cookies.find((c) => c.name === 'lv_at');
    const refresh = cookies.find((c) => c.name === 'lv_rt');
    expect(access).toMatchObject({ httpOnly: true, secure: true, sameSite: 'Strict', path: '/api' });
    expect(refresh).toMatchObject({ httpOnly: true, secure: true, sameSite: 'Strict', path: '/api/auth' });
    const visibleToJs = await page.evaluate(() => document.cookie);
    expect(visibleToJs).not.toContain('lv_at');
    expect(visibleToJs).not.toContain('lv_rt');
    expect(visibleToJs).toContain('XSRF-TOKEN');
  });

  test('wrong password and deactivated account get the same generic message', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test', 'Not-The-Passw0rd');
    await expect(page.getByRole('alert')).toHaveText('The email, username or password is incorrect.');
    await signIn(page, 'inactive@opalzora.test');
    await expect(page.getByRole('alert')).toHaveText('The email, username or password is incorrect.');
    await expect(page.getByText('SIGN IN', { exact: true })).toBeVisible();
  });

  test('admin signs in and can see every project', async ({ page }) => {
    await signIn(page, 'admin@opalzora.test');
    await expect(page).toHaveURL(/\/admin$/); // Phase 4G: an admin now lands on the dashboard
    await page.goto('/');                      // the customer view still lists every project for an admin
    await expect(page.getByText('MY HOME')).toBeVisible();
    const options = await projectOptions(page);
    expect(options).toHaveLength(3);
    expect(options.join(' ')).toContain('B House (test)');
  });

  test('customer A cannot reach customer B or admin data from the browser', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await expect(page.getByText('MY HOME')).toBeVisible();
    const statuses = await page.evaluate(async (b1) => {
      const get = async (u: string) => (await fetch(u, { credentials: 'same-origin' })).status;
      return {
        project: await get(`/api/projects/${b1}`),
        summary: await get(`/api/projects/${b1}/summary`),
        admin: await get('/api/admin/audit-logs'),
      };
    }, PROJECT_B1);
    expect(statuses).toEqual({ project: 404, summary: 404, admin: 403 });
  });

  test('a state-changing request without the CSRF header is refused', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await expect(page.getByText('MY HOME')).toBeVisible();
    const status = await page.evaluate(async () => (await fetch('/api/auth/logout', { method: 'POST', credentials: 'same-origin' })).status);
    expect(status).toBe(403);
    await page.reload();
    await expect(page.getByText('MY HOME')).toBeVisible(); // still signed in
  });

  test('expired access cookie is renewed silently; without the refresh cookie the user must sign in', async ({ page, context }) => {
    await signIn(page, 'customer.b@opalzora.test');
    await expect(page.getByText('B House (test)', { exact: true })).toBeVisible();

    await context.clearCookies({ name: 'lv_at' }); // what the browser does when the access token's Max-Age ends
    await page.reload();
    await expect(page.getByText('B House (test)', { exact: true })).toBeVisible();
    expect((await context.cookies()).some((c) => c.name === 'lv_at')).toBe(true);

    await context.clearCookies({ name: 'lv_at' });
    await context.clearCookies({ name: 'lv_rt' });
    await page.reload();
    await expect(page.getByText('SIGN IN', { exact: true })).toBeVisible();
  });

  test('sign out ends the session', async ({ page, context }) => {
    await signIn(page, 'customer.b@opalzora.test');
    await expect(page.getByText('MY HOME')).toBeVisible();
    await page.getByRole('button', { name: 'Account menu' }).click();
    await page.getByRole('menuitem', { name: /sign out/i }).click();
    await expect(page.getByText('SIGN IN', { exact: true })).toBeVisible();
    expect((await context.cookies()).filter((c) => c.name === 'lv_at' || c.name === 'lv_rt')).toHaveLength(0);
    await page.goto('/reports');
    await expect(page.getByText('SIGN IN', { exact: true })).toBeVisible();
  });

  test('first login forces a password change before anything else', async ({ page }, info) => {
    test.skip(info.project.name !== 'desktop-1280', 'changes the account password; runs once per test run');
    await signIn(page, 'new.customer@opalzora.test', TEMP_PASSWORD);
    await expect(page.getByRole('heading', { name: 'Set your password' })).toBeVisible();
    await page.goto('/photos');
    await expect(page.getByRole('heading', { name: 'Set your password' })).toBeVisible();

    await page.getByLabel('Temporary password', { exact: true }).fill(TEMP_PASSWORD);
    await page.getByLabel('New password', { exact: true }).fill(NEW_PASSWORD);
    await page.getByLabel('Confirm new password', { exact: true }).fill(NEW_PASSWORD);
    await page.getByRole('button', { name: 'Save new password' }).click();
    await expect(page.getByText(/Password updated/)).toBeVisible();
    await expect(page.getByText('No project is linked to your account yet')).toBeVisible({ timeout: 10_000 });

    // Old temporary password no longer works; the new one signs straight in.
    await page.getByRole('button', { name: 'Account menu' }).click();
    await page.getByRole('menuitem', { name: /sign out/i }).click();
    await signIn(page, 'new.customer@opalzora.test', TEMP_PASSWORD);
    await expect(page.getByRole('alert')).toHaveText('The email, username or password is incorrect.');
    await signIn(page, 'new.customer@opalzora.test', NEW_PASSWORD);
    await expect(page.getByText('No project is linked to your account yet')).toBeVisible();
  });
});
