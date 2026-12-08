// LOCAL TEST ONLY: starts and stops the throw-away media processes (all on 127.0.0.1).
//   CCTV_TEST_BIN  folder holding mediamtx.exe (or mediamtx) and ffmpeg(.exe)   — downloaded by you, never committed
import { spawn } from 'node:child_process';
import fs from 'node:fs';
import net from 'node:net';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const here = path.dirname(fileURLToPath(import.meta.url));
const exe = (n) => (process.platform === 'win32' ? `${n}.exe` : n);

export const PORTS = { cameraRtsp: 18554, edgeRtsp: 18555, edgeApi: 19997, centralApi: 19998, hls: 18888, webrtc: 18889, webrtcUdp: 18189 };
export const CAMERA_USER = 'camuser';
export const CAMERA_PASSWORD = 'Cam-Local-Test-Only-7Xq';
export const CAMERA_PATH = 'Streaming/Channels/102';

export function binaries() {
  const dir = process.env.CCTV_TEST_BIN;
  if (!dir) throw new Error('Set CCTV_TEST_BIN to the folder that holds mediamtx and ffmpeg (see tools/cctv-local-test/README.md).');
  const mediamtx = path.join(dir, 'mediamtx', exe('mediamtx'));
  const ffmpeg = fs.existsSync(path.join(dir, 'ffmpeg', exe('ffmpeg'))) ? path.join(dir, 'ffmpeg', exe('ffmpeg')) : path.join(dir, exe('ffmpeg'));
  for (const f of [mediamtx, ffmpeg]) if (!fs.existsSync(f)) throw new Error(`Not found: ${f}`);
  return { mediamtx, ffmpeg };
}

export function waitForPort(port, timeoutMs = 20000) {
  const t0 = Date.now();
  return new Promise((resolve, reject) => {
    const attempt = () => {
      const s = net.connect({ host: '127.0.0.1', port });
      s.on('connect', () => { s.destroy(); resolve(); });
      s.on('error', () => {
        s.destroy();
        if (Date.now() - t0 > timeoutMs) reject(new Error(`port ${port} did not open`));
        else setTimeout(attempt, 200);
      });
    };
    attempt();
  });
}

/** Runs one MediaMTX with one of the yml files in this folder; extra environment overrides (MTX_*) are passed through. */
export function startMediaMtx(name, configFile, env = {}, logDir) {
  const { mediamtx } = binaries();
  const log = logDir ? fs.openSync(path.join(logDir, `${name}.log`), 'w') : 'ignore';
  const child = spawn(mediamtx, [path.join(here, configFile)], {
    env: { ...process.env, ...env },
    stdio: ['ignore', log, log],
    windowsHide: true,
  });
  return { name, child, stop: () => stop(child) };
}

/** A synthetic 640x360, 15 fps H.264 picture pushed to the simulated camera, like a real camera's sub stream. */
export function startCameraPicture(logDir) {
  const { ffmpeg } = binaries();
  const log = logDir ? fs.openSync(path.join(logDir, 'ffmpeg.log'), 'w') : 'ignore';
  const url = `rtsp://${CAMERA_USER}:${CAMERA_PASSWORD}@127.0.0.1:${PORTS.cameraRtsp}/${CAMERA_PATH}`;
  const args = ['-hide_banner', '-re', '-f', 'lavfi', '-i', 'testsrc2=size=640x360:rate=15',
    '-c:v', 'libx264', '-preset', 'ultrafast', '-tune', 'zerolatency', '-profile:v', 'baseline', '-pix_fmt', 'yuv420p', '-g', '15',
    '-f', 'rtsp', '-rtsp_transport', 'tcp', url];
  const child = spawn(ffmpeg, args, { stdio: ['ignore', log, log], windowsHide: true });
  return { name: 'ffmpeg', child, stop: () => stop(child) };
}

// The backend (rightly) refuses loopback camera addresses, so the address stored for the test camera is a made-up private
// LAN address, and the stand-in agent maps it to the simulator on this machine. Nothing is ever bound to a LAN interface.
export const STORED_CAMERA_HOST = '192.168.50.10:554';
export const cameraAddress = () => `rtsp://${CAMERA_USER}:${CAMERA_PASSWORD}@${STORED_CAMERA_HOST}/${CAMERA_PATH}`;
export const localize = (url) => url.replace(`@${STORED_CAMERA_HOST}/`, `@127.0.0.1:${PORTS.cameraRtsp}/`);

function stop(child) {
  return new Promise((resolve) => {
    if (child.exitCode !== null || child.killed) return resolve();
    child.once('exit', () => resolve());
    child.kill();
    setTimeout(() => { try { child.kill('SIGKILL'); } catch { /* already gone */ } resolve(); }, 3000);
  });
}
