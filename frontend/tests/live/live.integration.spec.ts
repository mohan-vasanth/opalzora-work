import { expect, test, type APIRequestContext, type Page } from '@playwright/test';
import path from 'node:path';

// Live viewing against the REAL backend with streaming ON and a FAKE media server (see playwright.live.config.ts).
// No video can play here on purpose: what is checked is that every state is honest and that no secret reaches the browser.
const PASSWORD = 'Test-Passw0rd-2026';
const A1 = '10000000-0000-4000-8000-00000000000a';
const RUN = Date.now().toString().slice(-5);
const CAMERA_PASSWORD = `Zq7-Distinct-${RUN}`;
const ADDRESS = `rtsp://viewer:${CAMERA_PASSWORD}@192.168.1.64:554/Streaming/Channels/102`;
const shot = (name: string) => path.join('tests', 'screenshots', 'live', `${name}.png`);

const state = { siteId: '', gatewayId: '', cameraId: '', demoCameraId: '', agentToken: '' };

async function signIn(page: Page, email: string) {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: /sign in/i }).click();
  await expect(page.getByText('MY HOME').or(page.getByRole('heading', { name: 'Dashboard' })).first()).toBeVisible();
}

/** A call from inside the signed-in page, with the CSRF header the app would send. */
async function api<T = unknown>(page: Page, method: string, url: string, body?: unknown): Promise<{ status: number; data: T }> {
  return page.evaluate(
    async ({ method, url, body }) => {
      const cookie = (n: string) => document.cookie.split('; ').find((c) => c.startsWith(n + '='))?.split('=')[1];
      // One attempt, no retry: the backend keeps the CSRF token stable for the browser session, so a CSRF_INVALID here is a
      // real defect (it used to be hidden by a silent retry) and fails the test through expectStatus with the server's answer.
      if (method !== 'GET') await fetch('/api/auth/csrf', { credentials: 'same-origin' });
      const r = await fetch(url, {
        method,
        credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(cookie('XSRF-TOKEN') ?? '') },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
      const json = await r.json().catch(() => null);
      return { status: r.status, data: json?.data ?? json };
    },
    { method, url, body },
  );
}

interface ProjectData {
  customerId: string; projectName: string; projectLocation: string; projectType: string | null; builtUpAreaSqft: number | null;
  startDate: string | null; expectedCompletionDate: string | null; status: string; progressPercentage: number;
}

/** Asserts the status and, if it is wrong, shows what the server actually answered. */
function expectStatus(res: { status: number; data: unknown }, expected: number) {
  expect(res.status, JSON.stringify(res.data)).toBe(expected);
}

async function setViewingHours(page: Page, open: boolean) {
  const project = (await api<ProjectData>(page, 'GET', `/api/admin/projects/${A1}`)).data;
  const istHour = Number(new Date().toLocaleString('en-GB', { timeZone: 'Asia/Kolkata', hour: '2-digit', hour12: false }));
  const [start, end] = open ? ['00:00', '23:59'] : istHour < 12 ? ['20:00', '21:00'] : ['02:00', '03:00'];
  const res = await api(page, 'PUT', `/api/admin/projects/${A1}`, {
    customerId: project.customerId, projectName: project.projectName, projectLocation: project.projectLocation,
    projectType: project.projectType, builtUpAreaSqft: project.builtUpAreaSqft, startDate: project.startDate,
    expectedCompletionDate: project.expectedCompletionDate, status: project.status, progressPercentage: project.progressPercentage,
    viewingStart: start, viewingEnd: end, timezone: 'Asia/Kolkata',
  });
  expectStatus(res, 200);
}

async function gatewayReports(request: APIRequestContext, state_: string) {
  const res = await request.post('/api/gateway/heartbeat', {
    headers: { Authorization: `Bearer ${state.agentToken}` },
    data: { agentVersion: 'test', cpuPercent: 10, cameras: [{ cameraId: state.cameraId, state: state_ }] },
  });
  expect(res.status()).toBe(204);
}

test.describe.configure({ mode: 'serial' });

test.describe('live viewing — streaming on, no video server', () => {
  test('an admin prepares a camera, a gateway token is shown once, and the admin page no longer warns that streaming is off', async ({ page }) => {
    await signIn(page, 'admin@opalzora.test');
    const tag = `${RUN}`;
    state.siteId = (await api<{ id: string }>(page, 'POST', '/api/admin/camera-sites', { name: `Live site ${tag}`, connectionType: 'BROADBAND' })).data.id;
    state.gatewayId = (await api<{ id: string }>(page, 'POST', `/api/admin/camera-sites/${state.siteId}/gateways`, { name: `Live gateway ${tag}`, tunnelIp: '10.8.7.11' })).data.id;
    state.cameraId = (await api<{ id: string }>(page, 'POST', `/api/admin/projects/${A1}/cameras`,
      { name: `Front gate ${tag}`, identifier: `LV ${tag}`, siteId: state.siteId, gatewayId: state.gatewayId })).data.id;
    expectStatus(await api(page, 'PUT', `/api/admin/cameras/${state.cameraId}/credentials/SUB`, { rtspUrl: ADDRESS }), 200);
    expectStatus(await api(page, 'PATCH', `/api/admin/cameras/${state.cameraId}/status`, { active: true }), 200);
    await setViewingHours(page, true);

    await page.goto('/admin/cameras?tab=sites');
    await expect(page.getByText('Live streaming is not switched on yet.')).toHaveCount(0);
    await page.getByRole('button', { name: `Agent token for Live gateway ${tag}` }).click();
    await page.getByRole('dialog').getByRole('button', { name: 'Generate token' }).click();
    const token = page.getByTestId('agent-token');
    await expect(token).toBeVisible();
    state.agentToken = ((await token.textContent()) ?? '').trim();
    expect(state.agentToken).toMatch(/^lvgw_[A-Za-z0-9_-]{43}$/);
    await page.getByRole('button', { name: 'I have saved it' }).click();
    await expect(page.getByTestId('agent-token')).toHaveCount(0);
    expect(await page.content()).not.toContain(state.agentToken);
    const kept = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + document.cookie);
    expect(kept).not.toContain(state.agentToken);
    await page.screenshot({ path: shot('admin-agent-token'), fullPage: true });
  });

  test('before the gateway has reported, the customer sees "Camera offline" with a retry, not an endless spinner', async ({ page }) => {
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    await expect(page.getByText('Camera offline', { exact: true })).toBeVisible();
    await expect(page.getByText('Checking camera…')).toHaveCount(0);
    await expect(page.getByTestId('camera-status')).toHaveText('Offline');
    await expect(page.getByRole('button', { name: 'Try again' })).toBeVisible();
    await page.screenshot({ path: shot('customer-offline'), fullPage: true });
    await page.goto('/');
    await expect(page.getByText('Camera is offline right now').first()).toBeVisible();
  });

  test('once the gateway reports, a session is issued, and with no video server the viewer gets a clear error, never LIVE', async ({ page, request }) => {
    await gatewayReports(request, 'READY');
    const posts: number[] = [];
    let issuedToken = '';
    page.on('response', async (r) => {
      if (r.request().method() === 'POST' && /\/stream-sessions$/.test(r.url())) {
        posts.push(r.status());
        const body = await r.json().catch(() => null);
        issuedToken = body?.data?.token ?? issuedToken;
      }
    });
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    await expect(page.getByText('Unable to play the video')).toBeVisible({ timeout: 40_000 });
    await expect(page.getByTestId('live-badge')).toContainText('Stream error');
    await expect(page.getByTestId('live-badge').getByText('Live', { exact: true })).toHaveCount(0);
    expect(posts[0]).toBe(201);
    expect(issuedToken).toMatch(/^[A-Za-z0-9_-]{43}$/);
    // no secret anywhere in the page or the browser
    const html = await page.content();
    expect(html).not.toContain(issuedToken);
    expect(html).not.toContain(CAMERA_PASSWORD);
    expect(html.toLowerCase()).not.toContain('rtsp://');
    const kept = await page.evaluate(() => JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage }) + document.cookie);
    expect(kept).not.toContain(issuedToken);
    await page.screenshot({ path: shot('customer-stream-error'), fullPage: true });

    // retrying asks for a new session; leaving the page ends it
    await page.getByRole('button', { name: 'Try again' }).click();
    await expect.poll(() => posts.length, { timeout: 20_000 }).toBeGreaterThanOrEqual(2);
    const ended = page.waitForRequest((r) => r.method() === 'DELETE' && /\/stream-sessions\//.test(r.url()), { timeout: 20_000 });
    await page.getByRole('button', { name: /Photos/ }).first().click();
    await ended;
  });

  // The sessions of every page the viewer left must be gone from the server. The cap is 4 sessions per viewer; a page that leaves
  // without ending its session (what used to happen) keeps one slot until it expires, so after a few visits the cap is full.
  // Measured at the end by asking the server for slots: exactly 4 must be free (a 5th request must be refused for the cap, not for
  // any other reason). A page that goes away within milliseconds of the grant never learns its session id; such unstarted grants
  // are freed by the server after the token's start window and are covered by the backend tests, not here.
  // Playwright's page.close() tears the renderer down without dispatching `pagehide` (a real tab close does fire it), so a page is
  // left the way a user leaves it: by reloading it and by navigating away.
  test('reloading and leaving the Live page leaves no session behind: the whole viewer cap is free again afterwards', async ({ page, request }) => {
    test.setTimeout(240_000);
    await page.waitForTimeout(61_000); // the grant rate limit is 30 a minute; the earlier tests used some of it
    await gatewayReports(request, 'READY');
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    // in development builds React starts every session twice and the fake media server makes the player reconnect quickly,
    // so one page load takes several grants: stay well below the rate limit with a few loads
    const LOADS = 4;
    for (let i = 0; i < LOADS; i++) {
      await gatewayReports(request, 'READY');
      await expect(page.getByText('Unable to play the video')).toBeVisible({ timeout: 40_000 }); // this page has its session id
      if (i < LOADS - 1) await page.reload();
    }
    await page.goto('about:blank'); // the last visit: pagehide, then the viewer-left call
    await page.waitForTimeout(1_000);

    await page.goto('/'); // still signed in; only the API is used from here
    await gatewayReports(request, 'READY');
    const freed: string[] = [];
    let refusal = '';
    for (let i = 0; i < 6; i++) {
      const g = await api<{ sessionId: string }>(page, 'POST', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions`, { quality: 'SUB' });
      if (g.status === 201) freed.push(g.data.sessionId);
      else { refusal = JSON.stringify(g.data); break; }
    }
    for (const id of freed) await api(page, 'DELETE', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions/${id}`);
    console.log(`viewer slots free after ${LOADS} page visits: ${freed.length} of 4; refusal: ${refusal.slice(0, 120)}`);
    expect(refusal).toContain('live views are open');
    expect(freed.length, `slots free after ${LOADS} visits (4 expected, fewer means a session was left behind)`).toBe(4);
  });

  test('outside the viewing hours the customer is told so and no session is requested', async ({ page, browser }) => {
    const admin = await (await browser.newContext()).newPage();
    await admin.goto('/login');
    await signIn(admin, 'admin@opalzora.test');
    await setViewingHours(admin, false);
    const posts: string[] = [];
    page.on('request', (r) => {
      if (r.method() === 'POST' && /\/stream-sessions$/.test(r.url())) posts.push(r.url());
    });
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    await expect(page.getByText('Outside Viewing Hours', { exact: true })).toBeVisible();
    await expect(page.getByTestId('camera-status')).toHaveText('Outside viewing hours');
    expect(posts).toEqual([]);
    // the server refuses too, whatever the browser does
    const direct = await api(page, 'POST', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions`, { quality: 'SUB' });
    expect(direct.status).toBe(403);
    await page.screenshot({ path: shot('customer-outside-hours'), fullPage: true });
    await setViewingHours(admin, true);
    await admin.context().close();
  });

  test('a camera without a gateway is shown as not set up yet', async ({ page, browser }) => {
    const admin = await (await browser.newContext()).newPage();
    await signIn(admin, 'admin@opalzora.test');
    const created = await api<{ id: string }>(admin, 'POST', `/api/admin/projects/${A1}/cameras`, { name: `Demo ${RUN}`, identifier: `DM ${RUN}`, testSource: true });
    expect(created.status, JSON.stringify(created.data)).toBe(201);
    state.demoCameraId = created.data.id;
    expectStatus(await api(admin, 'PATCH', `/api/admin/cameras/${state.demoCameraId}/status`, { active: true }), 200);
    await admin.context().close();
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    await page.getByRole('button', { name: new RegExp(`DM ${RUN}`) }).click();
    await expect(page.getByText('Camera not set up yet', { exact: true })).toBeVisible();
    await expect(page.getByTestId('live-badge')).toContainText('Not set up');
  });

  test('another customer cannot see, check or open the camera', async ({ page }) => {
    await signIn(page, 'customer.b@opalzora.test');
    const status = await api(page, 'GET', `/api/projects/${A1}/cameras/${state.cameraId}/status`);
    const grant = await api(page, 'POST', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions`, { quality: 'SUB' });
    const list = await api(page, 'GET', `/api/projects/${A1}/cameras`);
    expect([status.status, grant.status, list.status]).toEqual([404, 404, 404]);
    await page.goto('/live');
    await expect(page.getByText('No camera is connected to this project yet')).toBeVisible();
  });

  test('anonymous visitors and gateway tokens cannot reach the customer endpoints', async ({ request }) => {
    expect((await request.get(`/api/projects/${A1}/cameras/${state.cameraId}/status`)).status()).toBe(401);
    const asGateway = await request.get(`/api/projects/${A1}/cameras/${state.cameraId}/status`, { headers: { Authorization: `Bearer ${state.agentToken}` } });
    expect(asGateway.status()).toBe(401);
    expect((await request.get('/api/gateway/config')).status()).toBe(401);
    // the app's dev server does not forward /internal at all (only /api), so the webhook is only reachable on the backend port
    expect((await request.post('/internal/mediamtx/auth?secret=wrong', { data: { action: 'read' } })).status()).toBe(404);
    const webhook = await request.post('http://localhost:8082/internal/mediamtx/auth?secret=wrong', { data: { action: 'read', token: 'x'.repeat(43), path: 'p' } });
    expect(webhook.status()).toBe(401);
  });

  test('disabling the cameras returns the customer to the "no camera yet" screen', async ({ page, browser }) => {
    const admin = await (await browser.newContext()).newPage();
    await signIn(admin, 'admin@opalzora.test');
    for (const id of [state.cameraId, state.demoCameraId]) {
      expectStatus(await api(admin, 'PATCH', `/api/admin/cameras/${id}/status`, { active: false }), 200);
    }
    await admin.context().close();
    await signIn(page, 'customer.a@opalzora.test');
    await page.goto('/live');
    await expect(page.getByText('No camera is connected to this project yet')).toBeVisible();
    await page.goto('/');
    await expect(page.getByText('No camera yet')).toBeVisible();
  });
});
