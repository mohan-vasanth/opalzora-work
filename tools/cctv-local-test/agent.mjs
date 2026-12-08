// LOCAL TEST ONLY: a stand-in for the site-gateway agent (the real agent is a later phase).
// It does exactly what the backend's gateway API is designed for, and nothing more:
//   1. GET  /api/gateway/config     with its agent token  -> the cameras of THIS gateway, with their RTSP addresses
//   2. adds one on-demand path per camera on the LOCAL edge MediaMTX (the address stays in this process and that one server)
//   3. probes each camera over RTSP (OPTIONS) and POSTs /api/gateway/heartbeat with the result
// The addresses contain camera passwords, so nothing here ever logs them.
import net from 'node:net';

export function startAgent({ backend, token, edgeApi, intervalMs = 5000, log = () => {}, mapAddress = (u) => u }) {
  let stopped = false;
  let timer = null;
  const known = new Map(); // path -> sourceUrl currently configured on the edge
  const status = { paths: [], lastConfigAt: null, lastHeartbeatAt: null, lastHeartbeatStatus: null, cameras: {}, errors: [] };

  const headers = { Authorization: `Bearer ${token}` };

  async function fetchConfig() {
    const r = await fetch(`${backend}/api/gateway/config`, { headers });
    if (!r.ok) throw new Error(`config ${r.status}`);
    status.lastConfigAt = Date.now();
    const body = await r.json(); // the backend's usual envelope: { success, data, … }
    return body.data ?? body;
  }

  async function edge(method, path, body) {
    const r = await fetch(`${edgeApi}${path}`, { method, headers: body ? { 'Content-Type': 'application/json' } : undefined, body: body ? JSON.stringify(body) : undefined });
    return r;
  }

  async function syncEdge(cameras) {
    const wanted = new Map(cameras.map((c) => [c.path, mapAddress(c.sourceUrl)]));
    for (const [path, source] of wanted) {
      if (known.get(path) === source) continue;
      const conf = { source, sourceOnDemand: true, sourceOnDemandStartTimeout: '10s', sourceOnDemandCloseAfter: '10s', rtspTransport: 'tcp' };
      let r = await edge('POST', `/v3/config/paths/add/${encodeURIComponent(path)}`, conf);
      if (r.status === 400 || r.status === 409) r = await edge('POST', `/v3/config/paths/replace/${encodeURIComponent(path)}`, conf);
      if (!r.ok) throw new Error(`edge path ${path}: ${r.status}`);
      known.set(path, source);
      log(`edge path ready: ${path}`);
    }
    for (const path of [...known.keys()]) {
      if (wanted.has(path)) continue;
      await edge('DELETE', `/v3/config/paths/delete/${encodeURIComponent(path)}`);
      known.delete(path);
      log(`edge path removed: ${path}`);
    }
  }

  /** RTSP "OPTIONS" against the camera: any RTSP answer means the camera is reachable. The address never leaves this function. */
  function probe(sourceUrl) {
    return new Promise((resolve) => {
      let u;
      try { u = new URL(sourceUrl); } catch { return resolve({ state: 'ERROR', lastError: 'bad address' }); }
      const sock = net.connect({ host: u.hostname, port: Number(u.port || 554) });
      let buf = '';
      const done = (res) => { sock.destroy(); resolve(res); };
      sock.setTimeout(3000, () => done({ state: 'OFFLINE', lastError: 'camera did not answer' }));
      sock.on('error', () => done({ state: 'OFFLINE', lastError: 'camera not reachable' }));
      sock.on('connect', () => sock.write(`OPTIONS rtsp://${u.host}${u.pathname} RTSP/1.0\r\nCSeq: 1\r\n\r\n`));
      sock.on('data', (d) => {
        buf += d.toString('latin1');
        if (buf.includes('\r\n')) done(buf.startsWith('RTSP/1.0') ? { state: 'READY', codec: 'H264', width: 640, height: 360, fps: 15 } : { state: 'ERROR', lastError: 'not an RTSP server' });
      });
    });
  }

  async function tick() {
    if (stopped) return;
    try {
      const cfg = await fetchConfig();
      status.paths = cfg.cameras.map((c) => c.path);
      await syncEdge(cfg.cameras);
      const reports = [];
      for (const c of cfg.cameras) {
        if (c.kind !== 'SUB') continue;
        const p = await probe(mapAddress(c.sourceUrl));
        status.cameras[c.cameraId] = p.state;
        reports.push({ cameraId: c.cameraId, ...p });
      }
      const r = await fetch(`${backend}/api/gateway/heartbeat`, {
        method: 'POST',
        headers: { ...headers, 'Content-Type': 'application/json' },
        body: JSON.stringify({ agentVersion: 'local-test-0.1', cpuPercent: 5, ramPercent: 20, diskPercent: 30, wgHandshakeAgeSeconds: 12, uplinkLatencyMs: 20, cameras: reports }),
      });
      status.lastHeartbeatAt = Date.now();
      status.lastHeartbeatStatus = r.status;
    } catch (e) {
      status.errors.push(String(e.message ?? e));
      log(`agent error: ${e.message}`);
    }
    if (!stopped) timer = setTimeout(tick, intervalMs);
  }

  tick();
  return {
    status,
    /** Runs one cycle right now (config + edge + probe + heartbeat). */
    async tickNow() { clearTimeout(timer); await tick(); },
    stop() { stopped = true; clearTimeout(timer); },
  };
}

// command-line use:  node agent.mjs <backend-url> <agent-token> <edge-api-url>
if (process.argv[1] && import.meta.url.endsWith(process.argv[1].replaceAll('\\', '/').split('/').pop())) {
  const [backend, token, edgeApi] = process.argv.slice(2);
  if (!backend || !token || !edgeApi) {
    console.error('usage: node agent.mjs <backend-url> <agent-token> <edge-api-url>');
    process.exit(2);
  }
  startAgent({ backend, token, edgeApi, log: (m) => console.log(new Date().toISOString(), m) });
}
