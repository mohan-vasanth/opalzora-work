import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
import type { Camera, CameraStatus, LiveSession, LiveViewApi, StreamGrant } from '../api/types';
import { playHls } from './hlsPlayer';
import { LivePlayer } from './LivePlayer';
import { playWhep } from './whep';

vi.mock('./whep', () => ({ playWhep: vi.fn() }));
vi.mock('./hlsPlayer', () => ({ playHls: vi.fn() }));

const TOKEN = 'T0ken-that-must-never-be-shown-or-stored-1234567';
const camera: Camera = { id: 'c1', cameraIdentifier: 'CAM 01', cameraName: 'Front view', position: 1, isTestSource: false };
const hours = { start: '09:00', end: '17:00', timezone: 'Asia/Kolkata' };
const status = (o: Partial<CameraStatus> = {}): CameraStatus => ({
  cameraId: 'c1',
  state: 'READY',
  withinViewingHours: true,
  viewingHours: hours,
  checkedAt: '2026-12-02T05:00:00Z',
  ...o,
});

type Api = LiveViewApi & { createStreamSession: ReturnType<typeof vi.fn>; endStreamSession: ReturnType<typeof vi.fn>; reportStreamEvent: ReturnType<typeof vi.fn> };

function apiWith(create: () => Promise<StreamGrant>): Api {
  return {
    createStreamSession: vi.fn(create),
    endStreamSession: vi.fn(async () => undefined),
    reportStreamEvent: vi.fn(async () => undefined),
  } as unknown as Api;
}

let seq = 0;
const session = (over: Partial<LiveSession> = {}): LiveSession => ({
  sessionId: `s${++seq}`, quality: 'SUB', path: 'abc-sub', whepUrl: 'https://stream.example/abc-sub/whep', hlsUrl: 'https://stream.example/abc-sub/index.m3u8',
  token: TOKEN, iceServers: [{ urls: ['stun:stun.example:3478'] }], tokenExpiresAt: '2099-01-01T00:05:00Z', sessionEndsAt: '2099-01-01T00:30:00Z', isTestSource: false, ...over,
});
const live = (over: Partial<LiveSession> = {}): Promise<StreamGrant> => Promise.resolve({ kind: 'live', ...session(over) });
const badge = () => screen.getByTestId('live-badge');
const player = (api: Api, extra: Partial<React.ComponentProps<typeof LivePlayer>> = {}) => (
  <LivePlayer api={api} projectId="p1" camera={camera} status={status()} tz="Asia/Kolkata" {...extra} />
);

type OnFatal = () => void;
let fatal: OnFatal[] = [];
const stop = vi.fn();

beforeEach(() => {
  fatal = [];
  stop.mockReset();
  vi.mocked(playWhep).mockReset().mockImplementation(async (_video, _opts, onFatal) => {
    fatal.push(onFatal);
    return { stop };
  });
  vi.mocked(playHls).mockReset().mockImplementation(async () => ({ stop }));
});
afterEach(() => {
  vi.restoreAllMocks();
  vi.useRealTimers();
});

const play = (container: HTMLElement) => act(() => void fireEvent(container.querySelector('video')!, new Event('playing')));

describe('LivePlayer — states before any stream is requested', () => {
  it('outside viewing hours: shows the message and never requests a stream', () => {
    const api = apiWith(() => live());
    render(player(api, { status: status({ withinViewingHours: false }) }));
    expect(screen.getByText('Outside Viewing Hours')).toBeInTheDocument();
    expect(screen.getByText(/9:00 AM – 5:00 PM/)).toBeInTheDocument();
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
    expect(api.createStreamSession).not.toHaveBeenCalled();
  });

  it('camera offline: says so, offers a re-check, and requests nothing', () => {
    const api = apiWith(() => live());
    const onRetryStatus = vi.fn();
    render(player(api, { status: status({ state: 'OFFLINE' }), onRetryStatus }));
    expect(screen.getByText('Camera offline')).toBeInTheDocument();
    expect(within(badge()).getByText('Offline')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onRetryStatus).toHaveBeenCalledTimes(1);
    expect(api.createStreamSession).not.toHaveBeenCalled();
  });

  it('camera error state is also shown as unavailable', () => {
    render(player(apiWith(() => live()), { status: status({ state: 'ERROR' }) }));
    expect(screen.getByText('Camera offline')).toBeInTheDocument();
  });

  it('not set up yet: a calm message and no retry button', () => {
    const api = apiWith(() => live());
    render(player(api, { status: status({ state: 'NOT_CONFIGURED' }) }));
    expect(screen.getByText('Camera not set up yet')).toBeInTheDocument();
    expect(within(badge()).getByText('Not set up')).toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Try again' })).not.toBeInTheDocument();
    expect(api.createStreamSession).not.toHaveBeenCalled();
  });

  it('while the first status is loading it shows a short "checking" state', () => {
    render(player(apiWith(() => live()), { status: undefined }));
    expect(screen.getByText('Checking camera…')).toBeInTheDocument();
    expect(within(badge()).getByText('Connecting')).toBeInTheDocument();
  });

  it('a failed status check is an error with a retry, never an endless "checking" spinner', () => {
    const api = apiWith(() => live());
    const onRetryStatus = vi.fn();
    render(player(api, { status: undefined, statusFailed: true, onRetryStatus }));
    expect(screen.getByText('Couldn’t check the camera')).toBeInTheDocument();
    expect(screen.queryByText('Checking camera…')).not.toBeInTheDocument();
    expect(within(badge()).getByText('Status unknown')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    expect(onRetryStatus).toHaveBeenCalledTimes(1);
    expect(api.createStreamSession).not.toHaveBeenCalled();
  });
});

describe('LivePlayer — honest LIVE indicator', () => {
  it('real camera: asks for a session, connects over WebRTC, and shows LIVE only once the picture plays', async () => {
    const api = apiWith(() => live());
    const { container } = render(player(api));
    expect(within(badge()).getByText('Connecting')).toBeInTheDocument();
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledWith('p1', 'c1', 'SUB'));
    await waitFor(() => expect(playWhep).toHaveBeenCalledTimes(1));
    const [, opts] = vi.mocked(playWhep).mock.calls[0];
    expect(opts).toMatchObject({ url: 'https://stream.example/abc-sub/whep', token: TOKEN, iceServers: [{ urls: ['stun:stun.example:3478'] }] });
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();

    play(container);
    expect(within(badge()).getByText('Live')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Full screen' })).toBeInTheDocument();
    await waitFor(() => expect(api.reportStreamEvent).toHaveBeenCalledTimes(1));
    expect(api.reportStreamEvent).toHaveBeenCalledWith('p1', 'c1', expect.stringMatching(/^s\d+$/), expect.objectContaining({ outcome: 'STARTED', protocol: 'WEBRTC', startupMs: expect.any(Number) }));
    expect(playHls).not.toHaveBeenCalled();
  });

  it('falls back to HLS with the same token when WebRTC cannot be set up, and says FALLBACK', async () => {
    vi.mocked(playWhep).mockRejectedValue(new Error('no udp'));
    const api = apiWith(() => live());
    const { container } = render(player(api));
    await waitFor(() => expect(playHls).toHaveBeenCalledTimes(1));
    expect(vi.mocked(playHls).mock.calls[0].slice(1, 3)).toEqual(['https://stream.example/abc-sub/index.m3u8', TOKEN]);
    play(container);
    await waitFor(() => expect(api.reportStreamEvent).toHaveBeenCalledWith('p1', 'c1', expect.any(String), expect.objectContaining({ outcome: 'FALLBACK', protocol: 'HLS' })));
  });

  it('when both ways of playing fail it says so, reports the failure and offers a retry', async () => {
    vi.mocked(playWhep).mockRejectedValue(new Error('x'));
    vi.mocked(playHls).mockRejectedValue(new Error('y'));
    const api = apiWith(() => live());
    render(player(api));
    expect(await screen.findByText('Unable to play the video')).toBeInTheDocument();
    expect(within(badge()).getByText('Stream error')).toBeInTheDocument();
    await waitFor(() => expect(api.reportStreamEvent).toHaveBeenCalledWith('p1', 'c1', expect.any(String), expect.objectContaining({ outcome: 'FAILED' })));
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledTimes(2));
  });

  it('test source: shows "Test video", never LIVE, even while playing', async () => {
    const api = apiWith(() => live({ isTestSource: true }));
    const { container } = render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    play(container);
    expect(within(badge()).getByText('Test video')).toBeInTheDocument();
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
  });

  it('video error after playing removes LIVE', async () => {
    const { container } = render(player(apiWith(() => live())));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    play(container);
    act(() => void fireEvent(container.querySelector('video')!, new Event('error')));
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
    expect(within(badge()).getByText('Stream error')).toBeInTheDocument();
  });
});

describe('LivePlayer — what the server can answer to a session request', () => {
  it('outside viewing hours, even if the cached status said open', async () => {
    render(player(apiWith(() => Promise.reject(new ApiError('OUTSIDE_VIEWING_HOURS', 'closed', 403)))));
    expect(await screen.findByText('Outside Viewing Hours')).toBeInTheDocument();
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
  });

  it('camera unavailable or not found: shown as offline', async () => {
    const { unmount } = render(player(apiWith(() => Promise.reject(new ApiError('CAMERA_UNAVAILABLE', 'x', 503)))));
    expect(await screen.findByText('Camera offline')).toBeInTheDocument();
    unmount();
    render(player(apiWith(() => Promise.reject(new ApiError('NOT_FOUND', 'x', 404)))));
    expect(await screen.findByText('Camera offline')).toBeInTheDocument();
  });

  it('too many open views: a clear message with a retry', async () => {
    render(player(apiWith(() => Promise.reject(new ApiError('RATE_LIMITED', 'x', 429)))));
    expect(await screen.findByText('Too many live views open')).toBeInTheDocument();
    expect(within(badge()).getByText('Busy')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });

  it('any other failure: explains and a retry requests a new session', async () => {
    const api = apiWith(() => Promise.reject(new ApiError('SERVER', 'boom', 500)));
    render(player(api));
    expect(await screen.findByText('Unable to play the video')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledTimes(2));
  });
});

describe('LivePlayer — staying connected', () => {
  it('a re-render of the page does not restart the stream', async () => {
    const api = apiWith(() => live());
    const { rerender } = render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalledTimes(1));
    rerender(player(api, { status: status({ checkedAt: '2026-12-02T05:00:30Z' }), onRetryStatus: () => undefined }));
    rerender(player(api, { status: status({ checkedAt: '2026-12-02T05:01:00Z' }) }));
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);
    expect(playWhep).toHaveBeenCalledTimes(1);
  });

  it('if the connection is lost it quietly asks for a new session twice, then tells the viewer', async () => {
    const api = apiWith(() => live());
    render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalledTimes(1));
    act(() => fatal[0]()); // lost #1
    await waitFor(() => expect(playWhep).toHaveBeenCalledTimes(2));
    act(() => fatal[1]()); // lost #2
    await waitFor(() => expect(playWhep).toHaveBeenCalledTimes(3));
    act(() => fatal[2]()); // lost #3: budget used up
    expect(await screen.findByText('Unable to play the video')).toBeInTheDocument();
    expect(api.createStreamSession).toHaveBeenCalledTimes(3);
  });

  it('asks for a fresh session shortly before the current one is cut', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] });
    const api = apiWith(() => live({ sessionEndsAt: new Date(Date.now() + 150_000).toISOString() }));
    render(player(api));
    await act(async () => void (await vi.advanceTimersByTimeAsync(100)));
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);
    await act(async () => void (await vi.advanceTimersByTimeAsync(80_000)));
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);
    await act(async () => void (await vi.advanceTimersByTimeAsync(20_000))); // 100 s in: 50 s left, renewal was due at 90 s
    expect(api.createStreamSession).toHaveBeenCalledTimes(2);
  });

  it('leaving the page stops playback and ends the session', async () => {
    const api = apiWith(() => live());
    const { unmount } = render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    unmount();
    expect(stop).toHaveBeenCalled();
    await waitFor(() => expect(api.endStreamSession).toHaveBeenCalledWith('p1', 'c1', expect.stringMatching(/^s\d+$/)));
  });

  it('closing or reloading the page sends the viewer-left call with keepalive (React runs no cleanup then)', async () => {
    const api = apiWith(() => live({ sessionId: 'closing' }));
    render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    act(() => void window.dispatchEvent(new Event('pagehide')));
    expect(api.endStreamSession).toHaveBeenCalledTimes(1);
    expect(api.endStreamSession).toHaveBeenCalledWith('p1', 'c1', 'closing', { keepalive: true });
  });

  it('a page that goes away before the session was granted sends nothing (the unstarted grant is freed by the server)', async () => {
    const api = apiWith(() => new Promise<StreamGrant>(() => undefined));
    render(player(api));
    act(() => void window.dispatchEvent(new Event('pagehide')));
    expect(api.endStreamSession).not.toHaveBeenCalled();
  });

  it('a failed viewer-left call (no network) is harmless: the page carries on and nothing is thrown', async () => {
    const api = apiWith(() => live({ sessionId: 'offline' }));
    api.endStreamSession.mockRejectedValue(new TypeError('Failed to fetch'));
    const { container } = render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    act(() => void window.dispatchEvent(new Event('pagehide')));
    expect(api.endStreamSession).toHaveBeenCalledTimes(1);
    await act(async () => void (await Promise.resolve()));
    play(container);
    expect(badge()).toHaveTextContent('Live');
  });

  it('coming back from the back/forward cache starts a fresh session; an ordinary page show does not', async () => {
    const api = apiWith(() => live());
    render(player(api));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledTimes(1));
    act(() => void window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: false })));
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);
    act(() => void window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })));
    act(() => void window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledTimes(2));
  });

  it('after the player is gone the page events no longer reach it', async () => {
    const api = apiWith(() => live());
    const { unmount } = render(player(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    unmount();
    await waitFor(() => expect(api.endStreamSession).toHaveBeenCalledTimes(1)); // the unmount cleanup
    act(() => void window.dispatchEvent(new Event('pagehide')));
    act(() => void window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })));
    expect(api.endStreamSession).toHaveBeenCalledTimes(1);
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);
  });

  it('a session granted after the viewer already left is ended at once', async () => {
    let release: (g: StreamGrant) => void = () => undefined;
    const api = apiWith(() => new Promise<StreamGrant>((r) => (release = r)));
    const { unmount } = render(player(api));
    unmount();
    release({ kind: 'live', ...session({ sessionId: 'late' }) });
    await waitFor(() => expect(api.endStreamSession).toHaveBeenCalledWith('p1', 'c1', 'late'));
    expect(playWhep).not.toHaveBeenCalled();
  });
});

describe('LivePlayer — the stream token', () => {
  it('is never rendered, stored, or logged', async () => {
    const log = vi.spyOn(console, 'log');
    const warn = vi.spyOn(console, 'warn');
    const err = vi.spyOn(console, 'error');
    vi.mocked(playWhep).mockRejectedValue(new Error('failed'));
    const { container } = render(player(apiWith(() => live())));
    await waitFor(() => expect(playHls).toHaveBeenCalled());
    play(container);
    expect(document.body.innerHTML).not.toContain(TOKEN);
    expect(JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage })).not.toContain(TOKEN);
    for (const spy of [log, warn, err]) expect(JSON.stringify(spy.mock.calls)).not.toContain(TOKEN);
  });
});
