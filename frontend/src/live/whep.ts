import type { IceServer } from '../api/types';

/**
 * WebRTC playback over WHEP (the standard HTTP signalling MediaMTX offers). The short-lived stream token is sent only
 * as an `Authorization: Bearer` header to the media server; it is never put in a URL, never logged, never stored, and
 * never part of an error message. No cookies are sent to the media server.
 */

export class WhepError extends Error {
  readonly status: number;

  constructor(message: string, status = 0) {
    super(message); // generic text only: no URL, no token
    this.name = 'WhepError';
    this.status = status;
  }
}

export interface WhepHandle {
  stop(): void;
}

export interface WhepOptions {
  url: string;
  token: string;
  iceServers: IceServer[];
  /** How long to wait for the connection (the camera may have to start up first). */
  timeoutMs?: number;
  /** How long to wait for network candidates before sending the offer. */
  gatherMs?: number;
}

const DEFAULT_TIMEOUT_MS = 12_000;
const DEFAULT_GATHER_MS = 2_000;

function toRtcServers(servers: IceServer[]): RTCIceServer[] {
  return servers.map((s) => ({ urls: s.urls, ...(s.username ? { username: s.username } : {}), ...(s.credential ? { credential: s.credential } : {}) }));
}

function gathered(pc: RTCPeerConnection, ms: number): Promise<void> {
  if (pc.iceGatheringState === 'complete') return Promise.resolve();
  return new Promise((resolve) => {
    const done = () => {
      pc.removeEventListener('icegatheringstatechange', onChange);
      window.clearTimeout(timer);
      resolve();
    };
    const onChange = () => pc.iceGatheringState === 'complete' && done();
    const timer = window.setTimeout(done, ms);
    pc.addEventListener('icegatheringstatechange', onChange);
  });
}

/**
 * Connects `video` to the stream. Resolves once the peer connection is connected; rejects with a {@link WhepError} when
 * the server refuses (status in the error), WebRTC is unavailable, or the connection does not come up in time.
 * After resolving, {@code onFatal} is called once if the connection later fails.
 */
export async function playWhep(video: HTMLVideoElement, opts: WhepOptions, onFatal: () => void): Promise<WhepHandle> {
  if (typeof RTCPeerConnection === 'undefined') throw new WhepError('WebRTC is not available in this browser');
  const pc = new RTCPeerConnection({ iceServers: toRtcServers(opts.iceServers) });
  const auth = { Authorization: `Bearer ${opts.token}` };
  let resource: string | null = null;
  let closed = false;

  const close = () => {
    if (closed) return;
    closed = true;
    pc.ontrack = null;
    pc.onconnectionstatechange = null;
    if (resource) {
      // Tell the server we are done so it frees the session now; failure here does not matter. This goes out BEFORE the
      // peer connection closes: once the connection is gone the server has already dropped the session and answers 404.
      void fetch(resource, { method: 'DELETE', headers: auth, credentials: 'omit', keepalive: true }).catch(() => undefined);
    }
    pc.close();
    video.srcObject = null;
  };

  try {
    pc.addTransceiver('video', { direction: 'recvonly' });
    pc.ontrack = (e) => {
      video.srcObject = e.streams[0] ?? new MediaStream([e.track]);
    };
    await pc.setLocalDescription(await pc.createOffer());
    await gathered(pc, opts.gatherMs ?? DEFAULT_GATHER_MS);
    const offer = pc.localDescription?.sdp;
    if (!offer) throw new WhepError('The connection could not be prepared');

    let res: Response;
    try {
      res = await fetch(opts.url, {
        method: 'POST',
        headers: { ...auth, 'Content-Type': 'application/sdp' },
        body: offer,
        credentials: 'omit',
        redirect: 'error',
      });
    } catch {
      throw new WhepError('The video server could not be reached');
    }
    if (!res.ok) throw new WhepError('The video server refused the connection', res.status);
    const location = res.headers.get('Location');
    if (location) {
      try {
        resource = new URL(location, opts.url).toString();
      } catch {
        resource = null;
      }
    }
    await pc.setRemoteDescription({ type: 'answer', sdp: await res.text() });

    await new Promise<void>((resolve, reject) => {
      const timer = window.setTimeout(() => reject(new WhepError('The video did not start in time')), opts.timeoutMs ?? DEFAULT_TIMEOUT_MS);
      const check = () => {
        if (pc.connectionState === 'connected') {
          window.clearTimeout(timer);
          resolve();
        } else if (pc.connectionState === 'failed' || pc.connectionState === 'closed') {
          window.clearTimeout(timer);
          reject(new WhepError('The video connection failed'));
        }
      };
      pc.onconnectionstatechange = check;
      check();
    });
  } catch (e) {
    close();
    throw e instanceof WhepError ? e : new WhepError('The video connection could not be set up');
  }

  pc.onconnectionstatechange = () => {
    if (closed) return;
    if (pc.connectionState === 'failed' || pc.connectionState === 'closed' || pc.connectionState === 'disconnected') {
      close();
      onFatal();
    }
  };
  return { stop: close };
}
