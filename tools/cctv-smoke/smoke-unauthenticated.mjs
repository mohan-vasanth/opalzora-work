// Post-deployment smoke test for live CCTV streaming: everything that must be REFUSED to an unauthenticated or invalid caller.
// Procedure and meaning of every check: docs/cctv-phase-c.md section 10.
//
// It only sends unauthenticated or invalid requests (reads, and writes that must be rejected), creates nothing and logs no secret.
// Node 18 or later, no dependencies. Exit code 0 only when at least one check ran and every executed check passed.
//
//   MEDIA_API_URL     MediaMTX Control API (internal), e.g. http://127.0.0.1:9997
//   WEBHOOK_URL       exactly MediaMTX's authHTTPAddress (carries the secret; never printed)
//   WHEP_BASE_URL     public WebRTC origin, e.g. https://stream.example.com:8889
//   HLS_BASE_URL      public HLS origin
//   STREAM_PATH       the path of any enabled camera ("<slug>-sub"); without it the stream reads prove little (reported)
//   PUBLIC_ORIGINS    comma-separated public origins (app and stream) that must not expose /internal or /actuator
const env = process.env;
const results = [];
const TIMEOUT_MS = 15_000;

const redact = (s) => String(s).replace(/([?&]secret=)[^&\s"']+/gi, '$1<redacted>');
const originOf = (u) => {
  try { return new URL(u).origin; } catch { return '<invalid url>'; }
};
function record(status, name, detail = '') {
  results.push({ status, name, detail });
  console.log(`${status.padEnd(8)} ${name}${detail ? `  (${redact(detail)})` : ''}`);
}
const is2xx = (s) => typeof s === 'number' && s >= 200 && s < 300;

async function call(url, init = {}) {
  try {
    const res = await fetch(url, { redirect: 'manual', signal: AbortSignal.timeout(TIMEOUT_MS), ...init });
    const text = await res.text().catch(() => '');
    return { status: res.status, text: text.slice(0, 300), headers: res.headers };
  } catch (e) {
    return { error: e?.name === 'TimeoutError' ? 'timeout' : (e?.cause?.code ?? e?.name ?? 'error') };
  }
}
/** Follows redirects by hand with a tiny cookie jar (MediaMTX answers the first HLS request with a 302 and a cookie check). */
async function callFollowing(url, init = {}) {
  let cookie = '';
  let u = url;
  for (let i = 0; i < 5; i++) {
    const r = await call(u, { ...init, headers: { ...(init.headers ?? {}), ...(cookie ? { Cookie: cookie } : {}) } });
    if (r.error) return r;
    const set = r.headers.getSetCookie?.() ?? [];
    if (set.length) cookie = set.map((c) => c.split(';')[0]).join('; ');
    const loc = r.headers.get('location');
    if (r.status >= 300 && r.status < 400 && loc) { u = new URL(loc, u).toString(); continue; }
    return r;
  }
  return { error: 'too many redirects' };
}
const expectStatus = (name, r, wanted, hint = '') => {
  if (r.error) return record('FAIL', name, `no answer: ${r.error}${hint}`);
  record(wanted.includes(r.status) ? 'PASS' : 'FAIL', name, `HTTP ${r.status}, expected ${wanted.join(' or ')}${hint}`);
};
// "No answer" is never a pass: a check that could not reach the service has proved nothing (wrong address, firewall, service down).
const expectNot2xx = (name, r) => {
  if (r.error) return record('FAIL', name, `no answer (${r.error}): the check did not reach the service, so it proves nothing; fix the address or the network`);
  record(is2xx(r.status) ? 'FAIL' : 'PASS', name, `HTTP ${r.status}${is2xx(r.status) ? ': a 2xx here is read by MediaMTX as "allowed"' : ''}`);
};

// ------------------------------------------------------------------ MediaMTX Control API
if (env.MEDIA_API_URL) {
  const api = env.MEDIA_API_URL.replace(/\/+$/, '');
  expectStatus('Control API without credentials: /v3/paths/list', await call(`${api}/v3/paths/list`), [401]);
  expectStatus('Control API without credentials: /v3/config/global/get', await call(`${api}/v3/config/global/get`), [401]);
  const wrong = 'Basic ' + Buffer.from('smoke-user:wrong-' + Math.random().toString(36).slice(2)).toString('base64');
  expectStatus('Control API with a wrong password', await call(`${api}/v3/paths/list`, { headers: { Authorization: wrong } }), [401]);
} else {
  record('SKIPPED', 'Control API checks', 'MEDIA_API_URL not set');
}

// ------------------------------------------------------------------ the webhook, exactly as MediaMTX reaches it
if (env.WEBHOOK_URL) {
  const url = env.WEBHOOK_URL;
  const wrongSecret = (() => { try { const u = new URL(url); u.searchParams.set('secret', 'wrong-secret-' + Math.random().toString(36).slice(2)); return u.toString(); } catch { return url; } })();
  const json = { 'Content-Type': 'application/json' };
  const garbageToken = 'A'.repeat(43);
  const cases = [
    ['not JSON', url, { method: 'POST', headers: json, body: 'this is not json' }],
    ['empty body', url, { method: 'POST', headers: json, body: '' }],
    ['empty object', url, { method: 'POST', headers: json, body: '{}' }],
    ['read with a garbage token', url, { method: 'POST', headers: json, body: JSON.stringify({ action: 'read', token: garbageToken, path: 'smoke', protocol: 'webrtc' }) }],
    ['api without credentials', url, { method: 'POST', headers: json, body: JSON.stringify({ action: 'api' }) }],
    ['valid JSON, wrong content type', url, { method: 'POST', headers: { 'Content-Type': 'text/plain' }, body: JSON.stringify({ action: 'api' }) }],
    ['wrong secret', wrongSecret, { method: 'POST', headers: json, body: JSON.stringify({ action: 'api' }) }],
    ['GET instead of POST', url, { method: 'GET' }],
  ];
  for (const [label, target, init] of cases) expectNot2xx(`Webhook (${originOf(url)}), ${label}: never 2xx`, await call(target, init));
} else {
  record('SKIPPED', 'Webhook checks', 'WEBHOOK_URL not set');
}

// ------------------------------------------------------------------ public stream origins
const path = env.STREAM_PATH || '';
const weak = path ? '' : ' [no STREAM_PATH: an unknown path may be refused before authentication, so this proves little]';
const streamPath = path || 'smoke-nonexistent-path-sub';
if (env.WHEP_BASE_URL) {
  const whep = env.WHEP_BASE_URL.replace(/\/+$/, '');
  const sdp = { 'Content-Type': 'application/sdp' };
  const open = path ? [401] : [401, 400, 404];
  expectStatus(`WHEP read without a token (${originOf(whep)})`, await call(`${whep}/${streamPath}/whep`, { method: 'POST', headers: sdp, body: 'v=0\r\n' }), open, weak);
  expectStatus(`WHEP read with a garbage token (${originOf(whep)})`, await call(`${whep}/${streamPath}/whep`, { method: 'POST', headers: { ...sdp, Authorization: `Bearer ${'A'.repeat(43)}` }, body: 'v=0\r\n' }), open, weak);
} else {
  record('SKIPPED', 'WHEP checks', 'WHEP_BASE_URL not set');
}
if (env.HLS_BASE_URL) {
  const hls = env.HLS_BASE_URL.replace(/\/+$/, '');
  const open = path ? [401] : [401, 404];
  expectStatus(`HLS read without a token (${originOf(hls)})`, await callFollowing(`${hls}/${streamPath}/index.m3u8`), open, weak);
  expectStatus(`HLS read with a garbage token (${originOf(hls)})`, await callFollowing(`${hls}/${streamPath}/index.m3u8`, { headers: { Authorization: `Bearer ${'A'.repeat(43)}` } }), open, weak);
} else {
  record('SKIPPED', 'HLS checks', 'HLS_BASE_URL not set');
}

// ------------------------------------------------------------------ the public proxy must not expose the internal surface
const origins = (env.PUBLIC_ORIGINS || '').split(',').map((s) => s.trim().replace(/\/+$/, '')).filter(Boolean);
if (origins.length) {
  const probes = [
    ['POST', '/internal/mediamtx/auth?secret=smoke', '{}'],
    ['GET', '/internal/mediamtx/auth', undefined],
    ['GET', '/internal/', undefined],
    ['GET', '/actuator/health', undefined],
    ['GET', '/actuator/health/liveness', undefined],
    ['GET', '/actuator/env', undefined],
  ];
  for (const origin of origins) {
    for (const [method, p, body] of probes) {
      const r = await call(origin + p, { method, headers: body ? { 'Content-Type': 'application/json' } : {}, body });
      const label = `Public ${origin} ${method} ${p.split('?')[0]}: refused by the proxy`;
      if (r.error) { record('FAIL', label, `no answer (${r.error}): the check did not reach the origin, so it proves nothing; fix the address or the network`); continue; }
      const reachedBackend = r.status === 401 && /"denied"|UNAUTHENTICATED|"success":false/.test(r.text);
      if (is2xx(r.status)) record('FAIL', label, `HTTP ${r.status}: answered successfully (a SPA fallback or a forwarded path)`);
      else if (reachedBackend) record('FAIL', label, `HTTP ${r.status}: the backend answered, so the proxy forwards this path`);
      else if (r.status === 404 || r.status === 403) record('PASS', label, `HTTP ${r.status}`);
      else record('FAIL', label, `HTTP ${r.status}: expected 404 or 403 from the proxy`);
    }
  }
} else {
  record('SKIPPED', 'Public proxy checks', 'PUBLIC_ORIGINS not set');
}

// ------------------------------------------------------------------ verdict
const ran = results.filter((r) => r.status !== 'SKIPPED');
const failed = results.filter((r) => r.status === 'FAIL');
console.log(`\n${ran.length - failed.length} passed, ${failed.length} failed, ${results.length - ran.length} skipped`);
if (!ran.length) {
  console.log('NO CHECK RAN: set at least one of the variables listed at the top of this file. This counts as a failure.');
  process.exit(1);
}
if (failed.length) {
  console.log('FAILED: do not enable streaming for customers. Fix the cause (docs/cctv-phase-c.md section 10) and run the whole test again.');
  process.exit(1);
}
console.log('All executed checks passed.');
