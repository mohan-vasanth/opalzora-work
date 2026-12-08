import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { playWhep, WhepError } from './whep';

const TOKEN = 'T0ken-that-must-never-leak-from-the-whep-client-98765';
const URL_ = 'https://stream.example.test:8889/abc-sub/whep';

/** A minimal stand-in for the browser's peer connection. */
class FakePc {
  static instances: FakePc[] = [];
  static connectAfterAnswer = true;
  static gathering = false;
  config: RTCConfiguration;
  transceivers: { kind: string; init: unknown }[] = [];
  localDescription: { sdp: string } | null = null;
  remote: { type: string; sdp: string } | null = null;
  iceGatheringState: string = FakePc.gathering ? 'gathering' : 'complete';
  connectionState: string = 'new';
  ontrack: ((e: { streams: unknown[]; track: unknown }) => void) | null = null;
  onconnectionstatechange: (() => void) | null = null;
  closed = false;
  constructor(config: RTCConfiguration) {
    this.config = config;
    FakePc.instances.push(this);
  }
  addTransceiver(kind: string, init: unknown) {
    this.transceivers.push({ kind, init });
  }
  async createOffer() {
    return { type: 'offer', sdp: 'v=0 FAKE-OFFER' };
  }
  async setLocalDescription(d: { sdp: string }) {
    this.localDescription = d;
  }
  async setRemoteDescription(d: { type: string; sdp: string }) {
    this.remote = d;
    if (FakePc.connectAfterAnswer) queueMicrotask(() => this.setState('connected'));
  }
  addEventListener() {}
  removeEventListener() {}
  close() {
    this.closed = true;
    this.connectionState = 'closed';
  }
  setState(s: string) {
    this.connectionState = s;
    this.onconnectionstatechange?.();
  }
}

class FakeStream {
  tracks: unknown[];
  constructor(tracks: unknown[]) {
    this.tracks = tracks;
  }
}

const fetchMock = vi.fn();
const video = () => ({ srcObject: 'unset' as unknown }) as unknown as HTMLVideoElement;
const created = (extra: Record<string, string> = {}) => ({ ok: true, status: 201, headers: new Headers(extra), text: async () => 'v=0 FAKE-ANSWER' }) as unknown as Response;
const opts = (more: Record<string, unknown> = {}) => ({ url: URL_, token: TOKEN, iceServers: [{ urls: ['stun:s.example:3478'] }], timeoutMs: 80, gatherMs: 20, ...more });

beforeEach(() => {
  FakePc.instances = [];
  FakePc.connectAfterAnswer = true;
  FakePc.gathering = false;
  vi.stubGlobal('RTCPeerConnection', FakePc);
  vi.stubGlobal('MediaStream', FakeStream);
  vi.stubGlobal('fetch', fetchMock);
  fetchMock.mockReset().mockResolvedValue(created());
});
afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe('playWhep', () => {
  it('sends the offer to the media server with the token only in an Authorization header', async () => {
    const handle = await playWhep(video(), opts(), () => undefined);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    const [url, init] = fetchMock.mock.calls[0];
    expect(url).toBe(URL_); // no token, no query string
    expect(init.method).toBe('POST');
    expect(init.headers).toEqual({ Authorization: `Bearer ${TOKEN}`, 'Content-Type': 'application/sdp' });
    expect(init.body).toBe('v=0 FAKE-OFFER');
    expect(init.credentials).toBe('omit'); // the media server never gets the site's cookies
    expect(init.redirect).toBe('error');
    handle.stop();
  });

  it('asks for video only, applies the answer, and passes the ICE servers to the connection', async () => {
    const handle = await playWhep(video(), opts({ iceServers: [{ urls: ['stun:s:3478'] }, { urls: ['turns:t:443'], username: 'u', credential: 'c' }] }), () => undefined);
    const pc = FakePc.instances[0];
    expect(pc.transceivers).toEqual([{ kind: 'video', init: { direction: 'recvonly' } }]);
    expect(pc.remote).toEqual({ type: 'answer', sdp: 'v=0 FAKE-ANSWER' });
    expect(pc.config.iceServers).toEqual([{ urls: ['stun:s:3478'] }, { urls: ['turns:t:443'], username: 'u', credential: 'c' }]);
    handle.stop();
  });

  it('shows the incoming stream in the video element', async () => {
    const v = video();
    const handle = await playWhep(v, opts(), () => undefined);
    const stream = new FakeStream([]);
    FakePc.instances[0].ontrack?.({ streams: [stream], track: {} });
    expect(v.srcObject).toBe(stream);
    handle.stop();
  });

  it('rejects when the server refuses, with a generic error that names no URL and no token', async () => {
    fetchMock.mockResolvedValue({ ok: false, status: 401, headers: new Headers(), text: async () => 'denied' });
    const err = await playWhep(video(), opts(), () => undefined).catch((e) => e);
    expect(err).toBeInstanceOf(WhepError);
    expect(err.status).toBe(401);
    expect(err.message).not.toContain(TOKEN);
    expect(err.message).not.toContain('stream.example');
    expect(FakePc.instances[0].closed).toBe(true);
  });

  it('rejects when the server cannot be reached', async () => {
    fetchMock.mockRejectedValue(new TypeError(`Failed to fetch ${URL_}`));
    const err = await playWhep(video(), opts(), () => undefined).catch((e) => e);
    expect(err).toBeInstanceOf(WhepError);
    expect(err.message).toBe('The video server could not be reached');
    expect(err.message).not.toContain('stream.example');
    expect(FakePc.instances[0].closed).toBe(true);
  });

  it('rejects when WebRTC is not available in the browser', async () => {
    vi.stubGlobal('RTCPeerConnection', undefined);
    await expect(playWhep(video(), opts(), () => undefined)).rejects.toBeInstanceOf(WhepError);
    expect(fetchMock).not.toHaveBeenCalled();
  });

  it('rejects, and cleans up, when the connection never comes up in time', async () => {
    FakePc.connectAfterAnswer = false;
    const err = await playWhep(video(), opts({ timeoutMs: 30 }), () => undefined).catch((e) => e);
    expect(err).toBeInstanceOf(WhepError);
    expect(err.message).toBe('The video did not start in time');
    expect(FakePc.instances[0].closed).toBe(true);
  });

  it('rejects when the connection fails while starting', async () => {
    FakePc.connectAfterAnswer = false;
    const pending = playWhep(video(), opts({ timeoutMs: 500 }), () => undefined).catch((e) => e);
    await vi.waitFor(() => expect(FakePc.instances[0]?.remote).not.toBeNull());
    FakePc.instances[0].setState('failed');
    expect((await pending).message).toBe('The video connection failed');
  });

  it('does not wait forever for network candidates before sending the offer', async () => {
    FakePc.gathering = true;
    const started = Date.now();
    const handle = await playWhep(video(), opts({ gatherMs: 40 }), () => undefined);
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(Date.now() - started).toBeGreaterThanOrEqual(35);
    handle.stop();
  });

  it('on stop, closes the connection and tells the server, again with the header only', async () => {
    fetchMock.mockResolvedValue(created({ Location: '/abc-sub/whep/session-1' }));
    const v = video();
    const handle = await playWhep(v, opts(), () => undefined);
    handle.stop();
    expect(FakePc.instances[0].closed).toBe(true);
    expect(v.srcObject).toBeNull();
    expect(fetchMock).toHaveBeenCalledTimes(2);
    const [url, init] = fetchMock.mock.calls[1];
    expect(url).toBe('https://stream.example.test:8889/abc-sub/whep/session-1');
    expect(init).toMatchObject({ method: 'DELETE', headers: { Authorization: `Bearer ${TOKEN}` }, credentials: 'omit' });
    handle.stop(); // stopping twice is harmless
    expect(fetchMock).toHaveBeenCalledTimes(2);
  });

  it('does not call the server on stop when it gave no session address', async () => {
    const handle = await playWhep(video(), opts(), () => undefined);
    handle.stop();
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('tells the page once if the connection is lost later', async () => {
    const onFatal = vi.fn();
    await playWhep(video(), opts(), onFatal);
    FakePc.instances[0].setState('disconnected');
    FakePc.instances[0].setState('failed');
    expect(onFatal).toHaveBeenCalledTimes(1);
    expect(FakePc.instances[0].closed).toBe(true);
  });

  it('never logs or exposes the token', async () => {
    const log = vi.spyOn(console, 'log');
    const warn = vi.spyOn(console, 'warn');
    const error = vi.spyOn(console, 'error');
    fetchMock.mockResolvedValue({ ok: false, status: 403, headers: new Headers(), text: async () => 'no' });
    const err = await playWhep(video(), opts(), () => undefined).catch((e) => e);
    expect(String(err.stack) + err.message).not.toContain(TOKEN);
    for (const spy of [log, warn, error]) expect(JSON.stringify(spy.mock.calls)).not.toContain(TOKEN);
  });
});
