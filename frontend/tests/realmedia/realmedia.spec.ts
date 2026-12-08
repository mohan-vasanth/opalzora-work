import { expect, test, type Browser, type BrowserContext, type Page } from '@playwright/test';
import fs from 'node:fs';
import http from 'node:http';
import path from 'node:path';
import { REALMEDIA } from '../../playwright.realmedia.config';
// @ts-expect-error plain ES modules shared with the tools folder (no type declarations)
import { startAgent } from '../../../tools/cctv-local-test/agent.mjs';
// @ts-expect-error plain ES modules shared with the tools folder (no type declarations)
import * as P from '../../../tools/cctv-local-test/processes.mjs';

// REAL media, local only. A real MediaMTX (central), a real edge relay, a password-protected camera simulator and a real
// FFmpeg picture, all on 127.0.0.1, with the real backend and the real browser player. Results are measured, not assumed.
const PASSWORD = 'Test-Passw0rd-2026';
const A1 = '10000000-0000-4000-8000-00000000000a';
const RUN = Date.now().toString().slice(-5);
const ORIGIN = `http://localhost:${REALMEDIA.webPort}`;
const SERVICE = 'Basic ' + Buffer.from(`${REALMEDIA.mediaApiUser}:${REALMEDIA.mediaApiPassword}`).toString('base64');
const CENTRAL = `http://127.0.0.1:${P.PORTS.centralApi}`;
const EDGE = `http://127.0.0.1:${P.PORTS.edgeApi}`;
const shot = (name: string) => path.join('tests', 'screenshots', 'realmedia', `${name}.png`);
const LOGS = path.join('tests', 'screenshots', 'realmedia', 'logs');
const RESULTS: Record<string, unknown> = {};
const note = (key: string, value: unknown) => { RESULTS[key] = value; console.log(`MEASURED ${key}: ${JSON.stringify(value)}`); };

const state = { cameraId: '', slug: '', siteId: '', gatewayId: '', agentToken: '' };
const issuedTokens: string[] = [];
const procs: { stop: () => Promise<void> }[] = [];
let agent: { status: { paths: string[]; cameras: Record<string, string>; errors: string[] }; stop: () => void; tickNow: () => Promise<void> };
let admin: { context: BrowserContext; page: Page };

// ---------------------------------------------------------------------------------------------- webhook tap
// MediaMTX calls this tap, which forwards to the backend unchanged and keeps a redacted record of what MediaMTX sent.
interface TapEntry { action: string; protocol: string; id: string; path: string; hasToken: boolean; tokenLength: number; user: string; ip: string;
  queryKeys: string; status: number; response: string; at: number; }
const tap: { entries: TapEntry[]; server?: http.Server } = { entries: [] };

function startTap(): Promise<void> {
  tap.server = http.createServer((req, res) => {
    const chunks: Buffer[] = [];
    req.on('data', (c) => chunks.push(c));
    req.on('end', async () => {
      const body = Buffer.concat(chunks).toString('utf8');
      let parsed: Record<string, unknown> = {};
      try { parsed = JSON.parse(body); } catch { /* keep empty */ }
      const upstream = await fetch(`http://127.0.0.1:${REALMEDIA.apiPort}${req.url}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body });
      const text = await upstream.text();
      const token = String(parsed.token ?? '');
      tap.entries.push({
        action: String(parsed.action ?? ''), protocol: String(parsed.protocol ?? ''), id: String(parsed.id ?? ''), path: String(parsed.path ?? ''),
        hasToken: token.length > 0, tokenLength: token.length, user: parsed.user ? '<present>' : '', ip: String(parsed.ip ?? ''),
        queryKeys: String(parsed.query ?? '').split('&').map((p) => p.split('=')[0]).filter(Boolean).join(','), status: upstream.status, response: text, at: Date.now(),
      });
      res.writeHead(upstream.status, { 'Content-Type': 'application/json' });
      res.end(text);
    });
  });
  return new Promise((resolve) => tap.server!.listen(8084, '127.0.0.1', resolve));
}

// ---------------------------------------------------------------------------------------------- helpers
async function signIn(page: Page, email: string) {
  await page.goto('/login');
  await page.getByLabel('Email').fill(email);
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD);
  await page.getByRole('button', { name: /sign in/i }).click();
  await expect(page.getByText('MY HOME').or(page.getByRole('heading', { name: 'Dashboard' })).first()).toBeVisible();
}

async function api<T = unknown>(page: Page, method: string, url: string, body?: unknown): Promise<{ status: number; data: T }> {
  return page.evaluate(
    async ({ method, url, body }) => {
      const cookie = (n: string) => document.cookie.split('; ').find((c) => c.startsWith(n + '='))?.split('=')[1];
      // One attempt, no silent retry: a CSRF_INVALID is a real defect now that the backend keeps the token stable.
      if (method !== 'GET') await fetch('/api/auth/csrf', { credentials: 'same-origin' });
      const r = await fetch(url, {
        method, credentials: 'same-origin',
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': decodeURIComponent(cookie('XSRF-TOKEN') ?? '') },
        body: body === undefined ? undefined : JSON.stringify(body),
      });
      const json = await r.json().catch(() => null);
      return { status: r.status, data: json?.data ?? json };
    },
    { method, url, body },
  );
}

function expectStatus(res: { status: number; data: unknown }, expected: number) {
  expect(res.status, JSON.stringify(res.data)).toBe(expected);
}

async function customerPage(browser: Browser, init?: (ctx: BrowserContext) => Promise<void>) {
  const context = await browser.newContext({ timezoneId: 'Asia/Kolkata', locale: 'en-IN', viewport: { width: 1280, height: 800 }, baseURL: ORIGIN });
  if (init) await init(context);
  const page = await context.newPage();
  await signIn(page, 'customer.a@opalzora.test');
  return { context, page };
}

/** Everything the browser sends and receives is kept so it can be searched for secrets afterwards. */
function recordTraffic(page: Page) {
  const seen: string[] = [];
  const media: { method: string; url: string; status: number; hasAuthorization: boolean; origin: string | null; setCookie: boolean; acao: string | null }[] = [];
  page.on('request', (r) => { seen.push(`${r.method()} ${r.url()} ${JSON.stringify(r.headers())} ${r.postData() ?? ''}`); });
  page.on('response', async (r) => {
    const u = r.url();
    const isMedia = u.startsWith('http://127.0.0.1:18889') || u.startsWith('http://127.0.0.1:18888');
    if (isMedia) {
      const h = r.headers();
      const rh = r.request().headers();
      media.push({ method: r.request().method(), url: u.replace(/\?.*$/, '?…'), status: r.status(), hasAuthorization: !!rh['authorization'], origin: rh['origin'] ?? null, setCookie: !!h['set-cookie'], acao: h['access-control-allow-origin'] ?? null });
    }
    if (!isMedia && /\/api\//.test(u)) {
      const text = await r.text().catch(() => '');
      seen.push(`RESPONSE ${r.status()} ${u} ${text}`);
      const m = /"token":"([A-Za-z0-9_-]{43})"/.exec(text);
      if (m && !issuedTokens.includes(m[1])) issuedTokens.push(m[1]);
    }
  });
  return { seen, media };
}

function assertNoSecrets(seen: string[], extra: string[] = []) {
  const blob = seen.join('\n');
  for (const secret of [P.CAMERA_PASSWORD, REALMEDIA.mediaApiPassword, REALMEDIA.webhookSecret, state.agentToken, ...extra]) {
    expect(blob, 'a secret reached the browser').not.toContain(secret);
  }
  expect(blob.toLowerCase()).not.toContain('rtsp://');
  expect(blob).not.toContain(P.CAMERA_USER + ':');
}

async function centralGet(p: string, auth: string | null = SERVICE) {
  return fetch(`${CENTRAL}${p}`, { headers: auth ? { Authorization: auth } : {} });
}

async function playing(page: Page) {
  return page.evaluate(() => {
    const v = document.querySelector('video');
    return v ? { t: v.currentTime, w: v.videoWidth, h: v.videoHeight, paused: v.paused, ready: v.readyState } : null;
  });
}

async function expectAdvancing(page: Page, seconds = 4) {
  const a = await playing(page);
  await page.waitForTimeout(seconds * 1000);
  const b = await playing(page);
  expect(a, 'video element').not.toBeNull();
  expect(b!.w, 'decoded video width').toBe(640);
  expect(b!.t, 'currentTime advances').toBeGreaterThan(a!.t + 1);
}

// ---------------------------------------------------------------------------------------------- suite
test.describe.configure({ mode: 'serial' });

test.beforeAll(async ({ browser }) => {
  fs.mkdirSync(LOGS, { recursive: true });
  await startTap();
  procs.push({ stop: () => new Promise<void>((r) => tap.server!.close(() => r())) });
  const camera = P.startMediaMtx('camera', 'mediamtx-camera.yml', {}, LOGS);
  procs.push(camera);
  await P.waitForPort(P.PORTS.cameraRtsp);
  procs.push(P.startCameraPicture(LOGS));
  const edge = P.startMediaMtx('edge', 'mediamtx-edge.yml', {}, LOGS);
  procs.push(edge);
  await P.waitForPort(P.PORTS.edgeApi);
  const central = P.startMediaMtx('central', 'mediamtx-central.yml', {
    MTX_AUTHHTTPADDRESS: `http://127.0.0.1:8084/internal/mediamtx/auth?secret=${REALMEDIA.webhookSecret}`,
    MTX_WEBRTCALLOWORIGINS: ORIGIN,
    MTX_HLSALLOWORIGINS: ORIGIN,
  }, LOGS);
  procs.push(central);
  await P.waitForPort(P.PORTS.centralApi);
  await P.waitForPort(P.PORTS.hls);
  await P.waitForPort(P.PORTS.webrtc);

  const context = await browser.newContext({ timezoneId: 'Asia/Kolkata', locale: 'en-IN', viewport: { width: 1280, height: 800 }, baseURL: ORIGIN });
  admin = { context, page: await context.newPage() };
  await signIn(admin.page, 'admin@opalzora.test');
});

test.afterAll(async () => {
  agent?.stop();
  for (const p of procs.reverse()) await p.stop();
  await admin?.context.close();
  fs.writeFileSync(path.join(LOGS, 'measured.json'), JSON.stringify(RESULTS, null, 2));
});

test('setup: an admin prepares a camera, the agent fetches its config, and the camera becomes READY from real probe evidence', async ({ browser }) => {
  const a = admin.page;
  state.siteId = (await api<{ id: string }>(a, 'POST', '/api/admin/camera-sites', { name: `RM site ${RUN}`, connectionType: 'BROADBAND' })).data.id;
  state.gatewayId = (await api<{ id: string }>(a, 'POST', `/api/admin/camera-sites/${state.siteId}/gateways`, { name: `RM gateway ${RUN}`, tunnelIp: '10.8.9.11' })).data.id;
  state.cameraId = (await api<{ id: string }>(a, 'POST', `/api/admin/projects/${A1}/cameras`,
    { name: `RM camera ${RUN}`, identifier: `RM ${RUN}`, siteId: state.siteId, gatewayId: state.gatewayId })).data.id;
  expectStatus(await api(a, 'PUT', `/api/admin/cameras/${state.cameraId}/credentials/SUB`, { rtspUrl: P.cameraAddress() }), 200);
  expectStatus(await api(a, 'PATCH', `/api/admin/cameras/${state.cameraId}/status`, { active: true }), 200);
  const project = (await api<Record<string, unknown>>(a, 'GET', `/api/admin/projects/${A1}`)).data;
  expectStatus(await api(a, 'PUT', `/api/admin/projects/${A1}`, {
    customerId: project.customerId, projectName: project.projectName, projectLocation: project.projectLocation, projectType: project.projectType,
    builtUpAreaSqft: project.builtUpAreaSqft, startDate: project.startDate, expectedCompletionDate: project.expectedCompletionDate,
    status: project.status, progressPercentage: project.progressPercentage, viewingStart: '00:00', viewingEnd: '23:59', timezone: 'Asia/Kolkata',
  }), 200);
  const tok = await api<{ token: string }>(a, 'POST', `/api/admin/camera-gateways/${state.gatewayId}/token`, {});
  expectStatus(tok, 200);
  state.agentToken = tok.data.token;

  agent = startAgent({ backend: `http://127.0.0.1:${REALMEDIA.apiPort}`, token: state.agentToken, edgeApi: EDGE, intervalMs: 5000, mapAddress: P.localize, log: (m: string) => console.log(`[agent] ${m}`) });
  await expect.poll(() => agent.status.paths.length, { timeout: 30_000 }).toBeGreaterThan(0);
  state.slug = agent.status.paths[0];
  expect(state.slug).toMatch(/^[a-z0-9]{32}-sub$/);

  const c = await customerPage(browser);
  await expect.poll(async () => (await api<{ state: string }>(c.page, 'GET', `/api/projects/${A1}/cameras/${state.cameraId}/status`)).data.state, { timeout: 40_000 }).toBe('READY');
  await c.context.close();

  // the central server was given the camera's path by the backend, with NO credentials in its source
  const paths = await (await centralGet('/v3/config/paths/list')).json();
  const mine = paths.items.find((p: { name: string }) => p.name === state.slug);
  expect(mine, 'path synced to central').toBeTruthy();
  note('central path config', { name: mine.name, source: mine.source, sourceOnDemand: mine.sourceOnDemand, startTimeout: mine.sourceOnDemandStartTimeout, closeAfter: mine.sourceOnDemandCloseAfter });
  expect(JSON.stringify(mine)).not.toContain(P.CAMERA_PASSWORD);
  expect(JSON.stringify(mine)).not.toContain(P.CAMERA_USER);
  expect(mine.source).toBe(`rtsp://127.0.0.1:18555/${state.slug}`);
  expect(mine.sourceOnDemand).toBe(true);
  // READY came from the agent's probe of the camera, and nothing is being pulled yet: no viewer, no stream
  const idle = await (await centralGet('/v3/paths/list')).json();
  const idleMine = (idle.items as { name: string; ready: boolean }[]).find((p) => p.name === state.slug);
  note('central path state before any viewer (null = not even active)', idleMine ? { ready: idleMine.ready } : null);
  expect(idleMine?.ready ?? false).toBe(false);
});

test('the real player plays the real picture over WebRTC, then renews its session past the cap (interruption measured)', async ({ browser }) => {
  const c = await customerPage(browser);
  const traffic = recordTraffic(c.page);
  const events: { outcome: string; protocol: string; startupMs?: number }[] = [];
  let posts = 0;
  const timeline: string[] = [];
  const t0 = Date.now();
  const at = () => `${((Date.now() - t0) / 1000).toFixed(1)}s`;
  c.page.on('request', (r) => {
    if (r.method() === 'POST' && /\/stream-sessions$/.test(r.url())) posts++;
    if (r.method() === 'POST' && /\/events$/.test(r.url())) { events.push(JSON.parse(r.postData() ?? '{}')); timeline.push(`${at()} event ${r.postData()}`); }
    if (r.method() === 'DELETE' && /\/stream-sessions\//.test(r.url())) timeline.push(`${at()} end-session`);
  });
  c.page.on('response', async (r) => {
    if (r.request().method() === 'POST' && /\/stream-sessions$/.test(r.url())) {
      const d = (await r.json().catch(() => null))?.data;
      timeline.push(`${at()} grant ${r.status()} endsIn=${d ? Math.round((new Date(d.sessionEndsAt).getTime() - Date.now()) / 1000) : '?'}s`);
    }
  });
  c.page.on('response', (r) => { if (r.status() >= 400 && !/127\.0\.0\.1:188/.test(r.url())) timeline.push(`${at()} HTTP ${r.status()} ${r.request().method()} ${r.url().replace(ORIGIN, '').replace(/[0-9a-f-]{36}/g, '<id>')}`); });
  c.page.on('console', (m) => { if (m.type() === 'error' || m.type() === 'warning') timeline.push(`${at()} console.${m.type()} ${m.text().slice(0, 160)}`); });
  await c.page.goto('/live');
  await c.page.evaluate(() => {
    // records every change of the on-screen badge, to measure how long a renewal interrupts the picture
    const w = window as unknown as { __badge: { t: number; text: string }[] };
    w.__badge = [];
    let last = '';
    setInterval(() => {
      const text = document.querySelector('[data-testid=live-badge]')?.textContent ?? '(none)';
      if (text !== last) { w.__badge.push({ t: Date.now(), text }); last = text; }
    }, 50);
  });
  await expect(c.page.getByTestId('live-badge')).toContainText('Live', { timeout: 40_000 });
  await expectAdvancing(c.page);
  note('webrtc player events', events);
  expect(events[0]?.protocol).toBe('WEBRTC');
  expect(events[0]?.outcome).toBe('STARTED');
  const sessions = await (await centralGet('/v3/webrtcsessions/list')).json();
  note('central webrtc sessions while playing', sessions.items.length);
  expect(sessions.items.length).toBe(1);
  await c.page.screenshot({ path: shot('player-webrtc'), fullPage: true });
  assertNoSecrets(traffic.seen);

  // session cap is 90 s and the player renews 60 s before the end: watch past it
  const firstPosts = posts;
  await c.page.waitForTimeout(100_000);
  await expectAdvancing(c.page);
  note('session grants over ~105 s', posts);
  note('player timeline', timeline);
  const tally: Record<string, number> = {};
  for (const m of traffic.media) { const k = `${m.method} ${m.url.replace(/\/[0-9a-f-]{36}/g, '/<id>').replace(/[a-z0-9]{32}-sub/, '<slug>')} -> ${m.status} auth=${m.hasAuthorization}`; tally[k] = (tally[k] ?? 0) + 1; }
  note('media requests from the browser (WebRTC test)', tally);
  const badge = await c.page.evaluate(() => (window as unknown as { __badge: { t: number; text: string }[] }).__badge);
  const gaps: number[] = [];
  for (let i = 0; i < badge.length - 1; i++) if (!/Live/.test(badge[i].text)) gaps.push(badge[i + 1].t - badge[i].t);
  note('badge changes', badge.map((b, i) => `${i === 0 ? 0 : ((b.t - badge[0].t) / 1000).toFixed(1)}s ${b.text}`));
  note('renewal interruptions (ms, badge not "Live")', gaps);
  expect(posts).toBeGreaterThan(firstPosts);
  await expect(c.page.getByTestId('live-badge')).toContainText('Live');
  await c.page.screenshot({ path: shot('player-webrtc-after-renewal'), fullPage: true });
  assertNoSecrets(traffic.seen);
  await c.context.close();
});

interface Grant { sessionId: string; whepUrl: string; hlsUrl: string; token: string; path: string; iceServers: unknown[]; tokenExpiresAt: string; sessionEndsAt: string }
async function grantSession(page: Page): Promise<Grant> {
  const res = await api<Grant>(page, 'POST', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions`, { quality: 'SUB' });
  expectStatus(res, 201);
  issuedTokens.push(res.data.token);
  return res.data;
}
const endSession = (page: Page, g: Grant) => api(page, 'DELETE', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions/${g.sessionId}`);

/** The same request a WHEP client makes, from the browser, with a deliberately empty offer: tells "refused" (401) from "accepted, but unusable SDP" (400). */
async function whepProbe(page: Page, url: string, token: string | null) {
  return page.evaluate(async ({ url, token }) => {
    const r = await fetch(url, { method: 'POST', credentials: 'omit', headers: { 'Content-Type': 'application/sdp', ...(token ? { Authorization: `Bearer ${token}` } : {}) }, body: 'v=0\r\n' });
    return r.status;
  }, { url, token });
}

const sessionsOnCentral = async (kind: 'webrtc' | 'hls', slug = state.slug) => {
  const j = await (await centralGet(`/v3/${kind}/sessions/list`)).json();
  return (j.items as { path: string }[]).filter((s) => s.path === slug).length;
};
const pathState = async (base: string, auth: string | null, slug = state.slug) => {
  const j = await (await fetch(`${base}/v3/paths/list`, { headers: auth ? { Authorization: auth } : {} })).json();
  const p = (j.items as { name: string; ready: boolean; available: boolean; online: boolean; readers: unknown[]; source: unknown }[]).find((x) => x.name === slug);
  return p ? { ready: p.ready, available: p.available, online: p.online, readers: p.readers.length, hasSource: !!p.source } : null;
};

test('with WebRTC unavailable the real player falls back to HLS, sending the Bearer header', async ({ browser }) => {
  const c = await customerPage(browser, async (ctx) => {
    await ctx.addInitScript(() => { Object.defineProperty(window, 'RTCPeerConnection', { value: undefined, configurable: true }); });
  });
  const traffic = recordTraffic(c.page);
  const events: { outcome: string; protocol: string; startupMs?: number }[] = [];
  c.page.on('request', (r) => { if (r.method() === 'POST' && /\/events$/.test(r.url())) events.push(JSON.parse(r.postData() ?? '{}')); });
  await c.page.goto('/live');
  await expect(c.page.getByTestId('live-badge')).toContainText('Live', { timeout: 60_000 });
  await expectAdvancing(c.page, 5);
  note('hls player events', events);
  expect(events[0]?.protocol).toBe('HLS');
  const tally: Record<string, number> = {};
  for (const m of traffic.media) {
    const k = `${m.method} ${m.url.replace(/[a-z0-9]{32}-sub/, '<slug>').replace(/(seg|part|stream)[^/?]*\.(mp4|ts|m4s)/, '$1…')} -> ${m.status} authorization=${m.hasAuthorization} origin=${m.origin ?? '-'} acao=${m.acao ?? '-'} setCookie=${m.setCookie}`;
    tally[k] = (tally[k] ?? 0) + 1;
  }
  note('media requests from the browser (HLS test)', tally);
  const cookies = await c.context.cookies('http://127.0.0.1:18888');
  note('cookies the browser holds for the HLS origin', cookies.map((k) => ({ name: k.name, httpOnly: k.httpOnly, sameSite: k.sameSite, path: k.path })));
  expect(traffic.media.every((m) => m.status < 400 || m.status === 404), 'no refused media requests').toBe(true);
  expect(traffic.media.some((m) => m.hasAuthorization)).toBe(true);
  await c.page.screenshot({ path: shot('player-hls'), fullPage: true });
  assertNoSecrets(traffic.seen);
  await c.context.close();
});

test('nothing is pulled from the camera while nobody watches, and the pull stops soon after the last viewer leaves', async () => {
  const t0 = Date.now();
  let idleAfterMs = -1;
  let centralIdleMs = -1;
  let edgeIdleMs = -1;
  await expect.poll(async () => {
    const central = await pathState(CENTRAL, SERVICE);
    const edge = await pathState(EDGE, null);
    if (centralIdleMs < 0 && (!central || !central.ready)) centralIdleMs = Date.now() - t0;
    if (edgeIdleMs < 0 && (!edge || !edge.ready)) edgeIdleMs = Date.now() - t0;
    const idle = (!central || !central.ready) && (!edge || !edge.ready);
    if (idle && idleAfterMs < 0) idleAfterMs = Date.now() - t0;
    return idle;
  }, { timeout: 120_000, intervals: [1000] }).toBe(true);
  note('seconds after the last viewer left until the central / edge server stopped pulling', { central: Math.round(centralIdleMs / 1000), edge: Math.round(edgeIdleMs / 1000), both: Math.round(idleAfterMs / 1000) });
  note('central path when idle', await pathState(CENTRAL, SERVICE));
  note('edge path when idle', await pathState(EDGE, null));
  expect(await sessionsOnCentral('webrtc')).toBe(0);
});

test('raw protocol checks: start deadline, path binding, no token, and WebRTC + HLS cut off at the session end', async ({ browser }) => {
  test.setTimeout(240_000);
  const c = await customerPage(browser);
  const traffic = recordTraffic(c.page);
  const g1 = await grantSession(c.page); // raw WebRTC, connects now
  const g2 = await grantSession(c.page); // kept unused until its start deadline has passed
  const g3 = await grantSession(c.page); // raw HLS
  const base = g1.whepUrl.replace(/\/[^/]+\/whep$/, '');

  // --- before the deadline: accepted by the webhook (400 = "I could not use your empty SDP"), refused when bound to another path or absent
  // a second, real path (MediaMTX answers 400 for a path it does not have, before it asks the webhook anything)
  const otherPath = `${'b'.repeat(32)}-sub`;
  const created = await fetch(`${CENTRAL}/v3/config/paths/add/${otherPath}`, { method: 'POST', headers: { 'Content-Type': 'application/json', Authorization: SERVICE }, body: JSON.stringify({ source: `rtsp://127.0.0.1:18555/${state.slug}`, sourceOnDemand: true }) });
  expect(created.status).toBe(200);
  const mark = tap.entries.length;
  const fresh = await whepProbe(c.page, g2.whepUrl, g2.token);
  const wrongPath = await whepProbe(c.page, `${base}/${otherPath}/whep`, g2.token);
  const unknownPath = await whepProbe(c.page, `${base}/${'0'.repeat(32)}-sub/whep`, g2.token);
  const noToken = await whepProbe(c.page, g2.whepUrl, null);
  const garbageToken = await whepProbe(c.page, g2.whepUrl, 'A'.repeat(43));
  const after = tap.entries.slice(mark).map((e) => ({ action: e.action, path: e.path === otherPath ? '<other path>' : e.path.replace(/[a-z0-9]{32}-sub/, '<slug>'), hasToken: e.hasToken, status: e.status }));
  note('WHEP before the start deadline (fresh / token on another real path / path that does not exist / no token / garbage token)', { fresh, wrongPath, unknownPath, noToken, garbageToken });
  note('webhook calls those four requests caused', after);
  expect(fresh).toBe(400);
  expect([wrongPath, noToken, garbageToken]).toEqual([401, 401, 401]);
  expect(unknownPath, 'a path that does not exist never reaches authentication').toBe(400);
  await fetch(`${CENTRAL}/v3/config/paths/delete/${otherPath}`, { method: 'DELETE', headers: { Authorization: SERVICE } });

  // --- raw WebRTC and HLS sessions with g1 and g3
  const whep = await c.page.evaluate(async ({ url, token, ice }) => {
    const pc = new RTCPeerConnection({ iceServers: ice as RTCIceServer[] });
    (window as unknown as { __pc: RTCPeerConnection }).__pc = pc;
    pc.addTransceiver('video', { direction: 'recvonly' });
    await pc.setLocalDescription(await pc.createOffer());
    await new Promise<void>((res) => { if (pc.iceGatheringState === 'complete') return res(); pc.onicegatheringstatechange = () => pc.iceGatheringState === 'complete' && res(); setTimeout(res, 3000); });
    const r = await fetch(url, { method: 'POST', credentials: 'omit', headers: { 'Content-Type': 'application/sdp', Authorization: `Bearer ${token}` }, body: pc.localDescription!.sdp });
    if (r.status !== 201) return { status: r.status, state: 'none' };
    await pc.setRemoteDescription({ type: 'answer', sdp: await r.text() });
    for (let i = 0; i < 100 && pc.connectionState !== 'connected'; i++) await new Promise((res) => setTimeout(res, 100));
    return { status: r.status, state: pc.connectionState };
  }, { url: g1.whepUrl, token: g1.token, ice: g1.iceServers });
  note('raw WebRTC connect', whep);
  expect(whep).toEqual({ status: 201, state: 'connected' });

  const hlsFetch = (g: Grant) => c.page.evaluate(async ({ url, token }) => {
    const r = await fetch(url, { credentials: 'omit', headers: { Authorization: `Bearer ${token}` } });
    return { status: r.status, head: (await r.text()).slice(0, 7) };
  }, { url: g.hlsUrl, token: g.token });
  let hls = await hlsFetch(g3);
  for (let i = 0; i < 25 && hls.status !== 200; i++) { await c.page.waitForTimeout(1000); hls = await hlsFetch(g3); }
  note('raw HLS playlist with Bearer', hls);
  expect(hls).toEqual({ status: 200, head: '#EXTM3U' });
  // what hls.js does next: follow the playlist to the media playlist of THIS HLS session and keep requesting it with the header
  const mediaUrl = await c.page.evaluate(async ({ url, token }) => {
    const r = await fetch(url, { credentials: 'omit', headers: { Authorization: `Bearer ${token}` } });
    const line = (await r.text()).split(/\r?\n/).find((l) => l.trim() && !l.startsWith('#'));
    return new URL(line!.trim(), r.url).toString();
  }, { url: g3.hlsUrl, token: g3.token });
  const hlsMedia = (g: Grant) => c.page.evaluate(async ({ url, token }) => (await fetch(url, { credentials: 'omit', headers: { Authorization: `Bearer ${token}` } })).status, { url: mediaUrl, token: g.token });
  expect(await hlsMedia(g3)).toBe(200);
  expect(await sessionsOnCentral('webrtc')).toBe(1);
  note('hls sessions on central while reading', await sessionsOnCentral('hls'));

  // --- after the deadline the never-used token is refused, while the sessions that started in time continue
  // (the HLS session keeps requesting its media playlist meanwhile, as hls.js does; otherwise MediaMTX drops an idle session)
  const deadline = new Date(g2.tokenExpiresAt).getTime() + 1500;
  const hlsEarly: number[] = [];
  while (Date.now() < deadline) {
    hlsEarly.push(await hlsMedia(g3));
    await c.page.waitForTimeout(1000);
  }
  note('HLS media-playlist statuses while waiting for the start deadline', [...new Set(hlsEarly)]);
  expect(hlsEarly.every((s) => s === 200), 'a running HLS session is not affected by its start deadline passing').toBe(true);
  const late = await whepProbe(c.page, g2.whepUrl, g2.token);
  note('WHEP with the token after its start deadline', late);
  expect(late).toBe(401);
  const stillPlaying = await c.page.evaluate(() => (window as unknown as { __pc: RTCPeerConnection }).__pc.connectionState);
  note('the session that started in time is still connected after the deadline', stillPlaying);
  expect(stillPlaying).toBe('connected');

  // --- the session end: the server cuts both protocols off at sessionEndsAt
  const end = new Date(g1.sessionEndsAt).getTime();
  const endHls = new Date(g3.sessionEndsAt).getTime();
  let webrtcGoneMs: number | null = null;
  let hlsRefusedMs: number | null = null;
  let hlsSessionGoneMs: number | null = null;
  const t0 = Date.now();
  while (Date.now() < end + 30_000 && (webrtcGoneMs === null || hlsRefusedMs === null)) {
    if (webrtcGoneMs === null && (await sessionsOnCentral('webrtc')) === 0) webrtcGoneMs = Date.now() - end;
    if (hlsSessionGoneMs === null && (await sessionsOnCentral('hls')) === 0) hlsSessionGoneMs = Date.now() - endHls;
    if (hlsRefusedMs === null) {
      const status = await hlsMedia(g3);
      if (status === 401) hlsRefusedMs = Date.now() - endHls;
      else if (status !== 200) note('unexpected HLS media status', status);
    }
    await c.page.waitForTimeout(500);
  }
  note('WebRTC session removed from the server, ms relative to sessionEndsAt', webrtcGoneMs);
  note('HLS session removed from the server, ms relative to sessionEndsAt', hlsSessionGoneMs);
  note('HLS media-playlist request of the running session first refused (401), ms relative to sessionEndsAt', hlsRefusedMs);
  note('waited (s)', Math.round((Date.now() - t0) / 1000));
  expect(webrtcGoneMs, 'WebRTC cut off').not.toBeNull();
  expect(webrtcGoneMs!).toBeLessThan(10_000);
  expect(hlsRefusedMs, 'HLS cut off').not.toBeNull();
  expect(hlsRefusedMs!).toBeLessThan(10_000);
  expect(await hlsMedia(g3)).toBe(401);
  expect((await hlsFetch(g3)).status, 'a new HLS session with the old token is refused too').toBe(401);
  assertNoSecrets(traffic.seen);
  for (const g of [g1, g2, g3]) await endSession(c.page, g);
  await c.context.close();
});

test('disabling the camera cuts off a viewer on WebRTC and one on HLS within seconds (kick after commit)', async ({ browser }) => {
  test.setTimeout(200_000);
  const w = await customerPage(browser);
  const h = await customerPage(browser, async (ctx) => {
    await ctx.addInitScript(() => { Object.defineProperty(window, 'RTCPeerConnection', { value: undefined, configurable: true }); });
  });
  for (const p of [w.page, h.page]) {
    await p.goto('/live');
    await expect(p.getByTestId('live-badge')).toContainText('Live', { timeout: 60_000 });
    await expectAdvancing(p, 3);
  }
  const wsBefore = await sessionsOnCentral('webrtc');
  const hsBefore = await sessionsOnCentral('hls');
  note('sessions on central with a WebRTC viewer and an HLS viewer', { webrtc: wsBefore, hls: hsBefore });
  expect(wsBefore).toBe(1);
  expect(hsBefore).toBeGreaterThanOrEqual(1);

  const t0 = Date.now();
  expectStatus(await api(admin.page, 'PATCH', `/api/admin/cameras/${state.cameraId}/status`, { active: false }), 200);
  const disabledMs = Date.now() - t0;
  let wGone = -1;
  let hGone = -1;
  let wBadge = -1;
  let hBadge = -1;
  while (Date.now() - t0 < 60_000 && (wGone < 0 || hGone < 0 || wBadge < 0 || hBadge < 0)) {
    if (wGone < 0 && (await sessionsOnCentral('webrtc')) === 0) wGone = Date.now() - t0;
    if (hGone < 0 && (await sessionsOnCentral('hls')) === 0) hGone = Date.now() - t0;
    if (wBadge < 0 && !/Live/.test((await w.page.getByTestId('live-badge').textContent()) ?? '')) wBadge = Date.now() - t0;
    if (hBadge < 0 && !/Live/.test((await h.page.getByTestId('live-badge').textContent()) ?? '')) hBadge = Date.now() - t0;
    await w.page.waitForTimeout(250);
  }
  note('disable request took (ms)', disabledMs);
  note('ms from the start of the disable request until the server session was gone (WebRTC / HLS)', { webrtc: wGone, hls: hGone });
  note('ms until the viewer screen stopped saying Live (WebRTC / HLS)', { webrtc: wBadge, hls: hBadge });
  expect(wGone, 'WebRTC session kicked').toBeGreaterThanOrEqual(0);
  expect(hGone, 'HLS session kicked').toBeGreaterThanOrEqual(0);
  expect(wBadge, 'WebRTC viewer stopped').toBeGreaterThanOrEqual(0);
  expect(hBadge, 'HLS viewer stopped').toBeGreaterThanOrEqual(0);
  await expect(w.page.getByTestId('live-badge')).not.toContainText('Live');
  await w.page.screenshot({ path: shot('viewer-after-disable'), fullPage: true });

  // the camera is gone for customers, and the server refuses new sessions
  const refused = await api(w.page, 'POST', `/api/projects/${A1}/cameras/${state.cameraId}/stream-sessions`, { quality: 'SUB' });
  note('new session after disable', refused.status);
  expect(refused.status).toBe(404);

  expectStatus(await api(admin.page, 'PATCH', `/api/admin/cameras/${state.cameraId}/status`, { active: true }), 200);
  await w.context.close();
  await h.context.close();
});

test('the control API and the webhook cannot be used without credentials, and a broken webhook answer fails open in MediaMTX but cannot come from this backend', async ({ browser }) => {
  // 1) the Control API of the real central server
  const noAuth = (await centralGet('/v3/paths/list', null)).status;
  const wrong = (await centralGet('/v3/paths/list', 'Basic ' + Buffer.from('local-media-service:wrong-password').toString('base64'))).status;
  const right = (await centralGet('/v3/paths/list', SERVICE)).status;
  const wrongUserRightPass = (await centralGet('/v3/paths/list', 'Basic ' + Buffer.from(`other:${REALMEDIA.mediaApiPassword}`).toString('base64'))).status;
  const mutate = (await fetch(`${CENTRAL}/v3/config/paths/add/evil-path`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ source: 'rtsp://127.0.0.1:1/x' }) })).status;
  note('Control API status: no credentials / wrong password / correct / right password, wrong user / unauthenticated path creation', { noAuth, wrong, right, wrongUserRightPass, mutate });
  expect([noAuth, wrong, wrongUserRightPass, mutate]).toEqual([401, 401, 401, 401]);
  expect(right).toBe(200);
  const evil = await (await centralGet('/v3/config/paths/list')).json();
  expect((evil.items as { name: string }[]).some((p) => p.name === 'evil-path')).toBe(false);
  // no HLS read without a token either
  const hlsNoToken = (await fetch(`http://127.0.0.1:18888/${state.slug}/index.m3u8`)).status;
  const hlsGarbage = (await fetch(`http://127.0.0.1:18888/${state.slug}/index.m3u8`, { headers: { Authorization: 'Bearer ' + 'B'.repeat(43) } })).status;
  const hlsQuery = (await fetch(`http://127.0.0.1:18888/${state.slug}/index.m3u8?token=${'C'.repeat(43)}`)).status;
  note('HLS read without a token / with a garbage token / token in the query string', { hlsNoToken, hlsGarbage, hlsQuery });
  expect([hlsNoToken, hlsGarbage, hlsQuery]).toEqual([401, 401, 401]);

  // 2) reproduce MediaMTX's fail-open: a webhook that answers 2xx with a body it cannot parse allows the request
  const stub = http.createServer((req, res) => { req.resume(); res.writeHead(200, { 'Content-Type': 'text/plain' }); res.end('this is not json'); });
  await new Promise<void>((r) => stub.listen(8085, '127.0.0.1', r));
  const probe = P.startMediaMtx('failopen', 'mediamtx-central.yml', {
    MTX_AUTHHTTPADDRESS: 'http://127.0.0.1:8085/auth', MTX_APIADDRESS: '127.0.0.1:29998', MTX_HLSADDRESS: '127.0.0.1:28888', MTX_WEBRTCADDRESS: '127.0.0.1:28889',
    MTX_WEBRTCLOCALUDPADDRESS: '127.0.0.1:28189',
  }, LOGS);
  try {
    await P.waitForPort(29998);
    await P.waitForPort(28888);
    const created = await fetch('http://127.0.0.1:29998/v3/config/paths/add/probe-sub', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ source: `rtsp://127.0.0.1:18555/${state.slug}`, sourceOnDemand: true }) });
    let read = { status: 0, head: '' };
    for (let i = 0; i < 15 && read.status !== 200; i++) {
      const r = await fetch('http://127.0.0.1:28888/probe-sub/index.m3u8');
      read = { status: r.status, head: (await r.text()).slice(0, 7) };
      if (read.status !== 200) await new Promise((res) => setTimeout(res, 1000));
    }
    note('FAIL-OPEN REPRODUCED: webhook answers 200 + non-JSON; unauthenticated path creation / unauthenticated HLS read', { created: created.status, read });
    expect(created.status).toBe(200);
    expect(read.status, 'MediaMTX allowed an unauthenticated read when the webhook body was not JSON').toBe(200);
  } finally {
    await probe.stop();
    await new Promise<void>((r) => stub.close(() => r()));
  }

  // 3) our endpoint can never produce that: every 2xx it sends is valid JSON, and malformed or hostile input never gets a 2xx
  const bodies: (string | null)[] = ['', 'not json', '[]', 'null', '{}', '{"action":"read"}', '{"action":"read","path":"x","token":""}', '{"action":"api"}', '{"action":"publish","path":"x"}',
    '{"action":"read","path":' + JSON.stringify(state.slug) + ',"token":' + JSON.stringify('D'.repeat(43)) + '}', '{"action":"read","path":"x","token":"' + 'E'.repeat(100_000) + '"}', '\u0000\u0001', '{"action":'];
  const results: { body: string; status: number; jsonIfOk: boolean }[] = [];
  for (const b of bodies) {
    const r = await fetch(`http://127.0.0.1:${REALMEDIA.apiPort}/internal/mediamtx/auth?secret=${REALMEDIA.webhookSecret}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: b ?? undefined });
    const text = await r.text();
    let jsonOk = false;
    try { JSON.parse(text); jsonOk = true; } catch { /* not json */ }
    results.push({ body: (b ?? '').slice(0, 40), status: r.status, jsonIfOk: r.status >= 200 && r.status < 300 ? jsonOk : true });
  }
  note('webhook answers to malformed / hostile bodies', results.map((x) => `${x.status}`).join(','));
  expect(results.filter((x) => x.status >= 200 && x.status < 300), 'no malformed or unauthenticated request is ever allowed').toEqual([]);
  const noSecret = await fetch(`http://127.0.0.1:${REALMEDIA.apiPort}/internal/mediamtx/auth`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
  const badSecret = await fetch(`http://127.0.0.1:${REALMEDIA.apiPort}/internal/mediamtx/auth?secret=wrong`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
  const viaProxy = await fetch(`${ORIGIN}/internal/mediamtx/auth?secret=${REALMEDIA.webhookSecret}`, { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' });
  note('webhook without secret / wrong secret / through the public web origin', { noSecret: noSecret.status, badSecret: badSecret.status, viaProxy: viaProxy.status });
  expect([noSecret.status, badSecret.status]).toEqual([401, 401]);
  expect(viaProxy.status).toBe(404);
  void browser;
});

test('what MediaMTX actually sends to the webhook, and where secrets did and did not end up', async () => {
  const reads = tap.entries.filter((e) => e.action === 'read');
  const shapes = new Map<string, number>();
  for (const e of tap.entries) {
    const k = `action=${e.action} protocol=${e.protocol || '-'} token=${e.hasToken ? `yes(${e.tokenLength} chars)` : 'no'} user=${e.user || '-'} idIsUuid=${/^[0-9a-f-]{36}$/.test(e.id)} queryKeys=[${e.queryKeys}] -> ${e.status}`;
    shapes.set(k, (shapes.get(k) ?? 0) + 1);
  }
  note('webhook requests seen by MediaMTX type (count)', Object.fromEntries(shapes));
  const allowed = tap.entries.filter((e) => e.status === 200 && e.action === 'read');
  expect(allowed.length).toBeGreaterThan(0);
  for (const e of allowed) {
    const body = JSON.parse(e.response);
    expect(new Date(body.expireAt).getTime(), 'every allow carries a future-or-recent expiry').toBeGreaterThan(Date.now() - 600_000);
  }
  expect(tap.entries.filter((e) => ['publish', 'playback', 'metrics', 'pprof'].includes(e.action) && e.status < 300)).toEqual([]);
  expect(reads.every((e) => !e.path || /^[a-z0-9]{32}-sub$|^0+-sub$/.test(e.path))).toBe(true);

  // secrets: scan the log of every server for the camera password and for every session token that was issued
  const scan: Record<string, { cameraPassword: number; sessionTokens: number; agentToken: number; mediaApiPassword: number }> = {};
  for (const name of ['central', 'edge', 'camera', 'ffmpeg', 'failopen']) {
    const f = path.join(LOGS, `${name}.log`);
    if (!fs.existsSync(f)) continue;
    const text = fs.readFileSync(f, 'utf8');
    scan[name] = {
      cameraPassword: text.split(P.CAMERA_PASSWORD).length - 1,
      sessionTokens: issuedTokens.reduce((n, t) => n + (text.includes(t) ? 1 : 0), 0),
      agentToken: text.includes(state.agentToken) ? 1 : 0,
      mediaApiPassword: text.split(REALMEDIA.mediaApiPassword).length - 1,
    };
  }
  note('secret occurrences in each process log (central must show none)', scan);
  expect(scan.central).toEqual({ cameraPassword: 0, sessionTokens: 0, agentToken: 0, mediaApiPassword: 0 });
  note('session tokens issued during the run', issuedTokens.length);
});
