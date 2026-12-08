import { expect, test, type Page } from '@playwright/test';

// CSRF under concurrency, against the REAL backend, with NO retry of any kind. The backend used to replace the XSRF-TOKEN cookie on
// every authenticated response, so a write that overlapped any other request sent a stale header and failed with CSRF_INVALID
// (a retry in the test helpers had been hiding it). Every first attempt is recorded and the test fails on the first failure.
const PASSWORD = 'Test-Passw0rd-2026';
const RUN = Date.now().toString().slice(-6);

async function signIn(page: Page, email: string) {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: /sign in/i }).click();
  await expect(page.getByText('MY HOME').or(page.getByRole('heading', { name: 'Dashboard' })).first()).toBeVisible();
}

interface Outcome { status: number; code?: string; header: string; cookieAtSend: string }

/** The same pattern the live helper uses (fresh token fetch, then the write), one attempt. */
async function writeOnce(page: Page, name: string): Promise<Outcome> {
  return page.evaluate(async (siteName) => {
    const cookie = () => decodeURIComponent(document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '');
    await fetch('/api/auth/csrf', { credentials: 'same-origin' });
    const header = cookie();
    const r = await fetch('/api/admin/camera-sites', {
      method: 'POST', credentials: 'same-origin',
      headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': header },
      body: JSON.stringify({ name: siteName, connectionType: 'BROADBAND' }),
    });
    const json = await r.json().catch(() => null);
    return { status: r.status, code: json?.error?.code, header: header.slice(-6), cookieAtSend: cookie().slice(-6) };
  }, name);
}

test.describe.configure({ mode: 'serial' });

test.describe('CSRF token stability (real backend, no retries)', () => {
  test('writes made while the app and a second tab keep requesting never fail on the first attempt, and the cookie is never replaced', async ({ context, page }) => {
    const replaced: string[] = [];
    const watch = (p: Page) =>
      p.on('response', async (r) => {
        const sc = (await r.allHeaders().catch(() => ({}) as Record<string, string>))['set-cookie'] ?? '';
        if (sc.includes('XSRF-TOKEN')) replaced.push(`${r.request().method()} ${r.url().replace(/^https?:\/\/[^/]+/, '')}`);
      });
    await signIn(page, 'admin@opalzora.test');
    await page.goto('/admin/cameras?tab=sites');
    await expect(page.getByRole('heading').first()).toBeVisible();
    const other = await context.newPage();
    await other.goto('/admin/cameras?tab=sites');
    await expect(other.getByRole('heading').first()).toBeVisible();
    watch(page);
    watch(other);

    const N = 20;
    // the second tab hammers authenticated reads (and token fetches) for the whole time the first tab writes
    const noise = other.evaluate(async (n) => {
      for (let i = 0; i < n; i++) {
        await fetch('/api/auth/csrf', { credentials: 'same-origin' });
        await fetch('/api/auth/me', { credentials: 'same-origin' });
        await fetch('/api/admin/camera-sites', { credentials: 'same-origin' });
      }
    }, N * 4);
    const failures: Outcome[] = [];
    for (let i = 0; i < N; i++) {
      const o = await writeOnce(page, `CSRF ${RUN} concurrent ${i}`);
      if (o.status !== 201) failures.push(o);
    }
    await noise;
    console.log(`CSRF first-attempt failures with a concurrent tab: ${failures.length} of ${N}`);
    expect(failures, JSON.stringify(failures)).toEqual([]);
    expect(replaced, 'authenticated responses that replaced the XSRF-TOKEN cookie').toEqual([]);
  });

  test('back-to-back writes from one tab never fail on the first attempt', async ({ page }) => {
    await signIn(page, 'admin@opalzora.test');
    await page.goto('/admin/cameras?tab=sites');
    await expect(page.getByRole('heading').first()).toBeVisible();
    const N = 20;
    const failures: Outcome[] = [];
    for (let i = 0; i < N; i++) {
      const o = await writeOnce(page, `CSRF ${RUN} sequential ${i}`);
      if (o.status !== 201) failures.push(o);
    }
    console.log(`CSRF first-attempt failures, sequential: ${failures.length} of ${N}`);
    expect(failures, JSON.stringify(failures)).toEqual([]);
  });

  test('the check itself is still strict: no header, a forged header and a header from another session are all refused', async ({ page, browser }) => {
    await signIn(page, 'admin@opalzora.test');
    const refused = await page.evaluate(async () => {
      const post = async (headers: Record<string, string>) =>
        (await fetch('/api/admin/camera-sites', { method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json', ...headers }, body: JSON.stringify({ name: 'never created', connectionType: 'BROADBAND' }) })).status;
      return [await post({}), await post({ 'X-XSRF-TOKEN': 'forged-token' })];
    });
    expect(refused).toEqual([403, 403]);

    const stranger = await (await browser.newContext()).newPage();
    await stranger.goto('/login');
    await stranger.evaluate(() => fetch('/api/auth/csrf', { credentials: 'same-origin' }));
    const foreign = await stranger.evaluate(() => document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.split('=')[1] ?? '');
    const status = await page.evaluate(async (token) => (await fetch('/api/admin/camera-sites', { method: 'POST', credentials: 'same-origin', headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': token }, body: JSON.stringify({ name: 'never created', connectionType: 'BROADBAND' }) })).status, foreign);
    expect(status).toBe(403);
    await stranger.context().close();
  });
});
