import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
import type { Camera, CameraStatus, LiveViewApi, ProjectListItem, StreamGrant } from '../api/types';
import { ApiProvider } from '../app/ApiContext';
import { ProjectProvider, useProjects } from '../app/ProjectContext';
import { playHls } from '../live/hlsPlayer';
import { playWhep } from '../live/whep';
import { LivePage } from './LivePage';

vi.mock('../live/whep', () => ({ playWhep: vi.fn() }));
vi.mock('../live/hlsPlayer', () => ({ playHls: vi.fn() }));

const project: ProjectListItem = { id: 'p1', projectName: 'Raman Residence', projectLocation: 'Trichy', status: 'ACTIVE', timezone: 'Asia/Kolkata' };
const front: Camera = { id: 'c1', cameraIdentifier: 'CAM 01', cameraName: 'Front gate', position: 1, isTestSource: false };
const back: Camera = { id: 'c2', cameraIdentifier: 'CAM 02', cameraName: 'Back yard', position: 2, isTestSource: false };
const hours = { start: '09:00', end: '17:00', timezone: 'Asia/Kolkata' };

const status = (cameraId: string, over: Partial<CameraStatus> = {}): CameraStatus => ({
  cameraId, state: 'READY', withinViewingHours: true, viewingHours: hours, checkedAt: '2026-12-04T05:00:00Z', ...over,
});

const grant = (): StreamGrant => ({
  kind: 'live', sessionId: 's1', quality: 'SUB', path: 'abc-sub', whepUrl: 'https://m/abc-sub/whep', hlsUrl: 'https://m/abc-sub/index.m3u8',
  token: 'tok-never-rendered-0123456789012345678901', iceServers: [], tokenExpiresAt: '2099-01-01T00:05:00Z', sessionEndsAt: new Date(Date.now() + 25 * 60_000).toISOString(), isTestSource: false,
});

type Api = LiveViewApi & Record<'listCameras' | 'getCameraStatus' | 'createStreamSession' | 'endStreamSession' | 'reportStreamEvent', ReturnType<typeof vi.fn>>;

function apiWith(over: Partial<Record<keyof Api, unknown>> = {}): Api {
  return {
    isDemo: false,
    listProjects: async () => [project],
    listCameras: vi.fn(async () => [front, back]),
    getCameraStatus: vi.fn(async (_p: string, c: string) => status(c)),
    createStreamSession: vi.fn(async () => grant()),
    endStreamSession: vi.fn(async () => undefined),
    reportStreamEvent: vi.fn(async () => undefined),
    ...over,
  } as unknown as Api;
}

/** The real layout only shows a screen once a project exists; this does the same. */
function AfterProject() {
  const { current } = useProjects();
  return current ? <LivePage /> : null;
}

const page = (api: Api) => (
  <ApiProvider api={api}>
    <ProjectProvider>
      <AfterProject />
    </ProjectProvider>
  </ApiProvider>
);
const badge = () => screen.getByTestId('live-badge');
const cameraStatusCard = () => screen.getByTestId('camera-status');

beforeEach(() => {
  vi.mocked(playWhep).mockReset().mockResolvedValue({ stop: vi.fn() });
  vi.mocked(playHls).mockReset().mockResolvedValue({ stop: vi.fn() });
});
afterEach(() => {
  vi.useRealTimers();
  vi.restoreAllMocks();
});

describe('Live page — what the customer sees', () => {
  it('shows the designed empty state when the project has no camera', async () => {
    render(page(apiWith({ listCameras: vi.fn(async () => []) })));
    expect(await screen.findByText('No camera is connected to this project yet')).toBeInTheDocument();
    expect(screen.queryByTestId('live-badge')).not.toBeInTheDocument();
  });

  it('lists the cameras and starts the first one when it is ready', async () => {
    const api = apiWith();
    render(page(api));
    expect(await screen.findByRole('button', { name: /CAM 01/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /CAM 02/ })).toBeInTheDocument();
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledWith('p1', 'c1', 'SUB'));
    expect(api.getCameraStatus).toHaveBeenCalledWith('p1', 'c1');
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
  });

  it('while the status is loading it says "checking", and the viewing hours card has a placeholder', async () => {
    const api = apiWith({ getCameraStatus: vi.fn(() => new Promise(() => undefined)) });
    render(page(api));
    expect(await screen.findByText('Checking camera…')).toBeInTheDocument();
    expect(cameraStatusCard()).toHaveTextContent('Checking…');
    expect(api.createStreamSession).not.toHaveBeenCalled();
  });

  it('a failed status request is an error with a retry, not an endless spinner, and retrying recovers', async () => {
    const getCameraStatus = vi.fn().mockRejectedValueOnce(new ApiError('NOT_FOUND', 'x', 404)).mockImplementation(async (_p: string, c: string) => status(c));
    const api = apiWith({ getCameraStatus });
    render(page(api));
    expect(await screen.findByText('Couldn’t check the camera')).toBeInTheDocument();
    expect(screen.queryByText('Checking camera…')).not.toBeInTheDocument();
    await waitFor(() => expect(cameraStatusCard()).toHaveTextContent('Status unavailable'));
    expect(within(badge()).getByText('Status unknown')).toBeInTheDocument();
    expect(api.createStreamSession).not.toHaveBeenCalled();

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledTimes(1));
    expect(screen.queryByText('Couldn’t check the camera')).not.toBeInTheDocument();
  });

  it('shows each camera condition in its own words and never asks for a stream', async () => {
    const cases: [Partial<CameraStatus>, string][] = [
      [{ state: 'OFFLINE' }, 'Camera offline'],
      [{ state: 'ERROR' }, 'Camera offline'],
      [{ state: 'NOT_CONFIGURED' }, 'Camera not set up yet'],
      [{ withinViewingHours: false }, 'Outside Viewing Hours'],
    ];
    for (const [over, text] of cases) {
      const api = apiWith({ getCameraStatus: vi.fn(async (_p: string, c: string) => status(c, over)) });
      const { unmount } = render(page(api));
      expect(await screen.findByText(text)).toBeInTheDocument();
      expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
      expect(api.createStreamSession).not.toHaveBeenCalled();
      unmount();
    }
  });

  it('shows "Live now" only after the picture really plays', async () => {
    const api = apiWith();
    const { container } = render(page(api));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    expect(cameraStatusCard()).not.toHaveTextContent('Live now');
    act(() => void fireEvent(container.querySelector('video')!, new Event('playing')));
    expect(cameraStatusCard()).toHaveTextContent('Live now');
    expect(within(badge()).getByText('Live')).toBeInTheDocument();
  });

  it('the stream token never reaches the page text or browser storage', async () => {
    const { container } = render(page(apiWith()));
    await waitFor(() => expect(playWhep).toHaveBeenCalled());
    act(() => void fireEvent(container.querySelector('video')!, new Event('playing')));
    expect(document.body.innerHTML).not.toContain('tok-never-rendered');
    expect(JSON.stringify({ ...localStorage }) + JSON.stringify({ ...sessionStorage })).not.toContain('tok-never-rendered');
  });
});

describe('Live page — staying steady', () => {
  it('one failed 30-second status check does not tear down a stream that is playing', async () => {
    vi.useFakeTimers({ toFake: ['setTimeout', 'clearTimeout', 'setInterval', 'clearInterval', 'Date'] });
    const getCameraStatus = vi.fn()
      .mockImplementationOnce(async (_p: string, c: string) => status(c))
      .mockRejectedValueOnce(new ApiError('SERVER', 'blip', 500))
      .mockImplementation(async (_p: string, c: string) => status(c));
    const api = apiWith({ getCameraStatus });
    const { container } = render(page(api));
    await act(async () => void (await vi.advanceTimersByTimeAsync(200)));
    expect(playWhep).toHaveBeenCalledTimes(1);
    act(() => void fireEvent(container.querySelector('video')!, new Event('playing')));
    expect(within(badge()).getByText('Live')).toBeInTheDocument();

    await act(async () => void (await vi.advanceTimersByTimeAsync(30_100))); // the next check fails
    expect(getCameraStatus).toHaveBeenCalledTimes(2);
    expect(screen.queryByText('Couldn’t check the camera')).not.toBeInTheDocument();
    expect(within(badge()).getByText('Live')).toBeInTheDocument();
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);

    await act(async () => void (await vi.advanceTimersByTimeAsync(30_000))); // and the one after succeeds
    expect(getCameraStatus).toHaveBeenCalledTimes(3);
    expect(api.createStreamSession).toHaveBeenCalledTimes(1);
  });

  it('switching camera never reuses the other camera’s status', async () => {
    let releaseBack: (s: CameraStatus) => void = () => undefined;
    const getCameraStatus = vi.fn((_p: string, c: string) => (c === 'c1' ? Promise.resolve(status('c1')) : new Promise<CameraStatus>((r) => (releaseBack = r))));
    const api = apiWith({ getCameraStatus });
    render(page(api));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledWith('p1', 'c1', 'SUB'));
    fireEvent.click(screen.getByRole('button', { name: /CAM 02/ }));
    expect(await screen.findByText('Checking camera…')).toBeInTheDocument();
    expect(api.createStreamSession).not.toHaveBeenCalledWith('p1', 'c2', 'SUB');
    act(() => releaseBack(status('c2')));
    await waitFor(() => expect(api.createStreamSession).toHaveBeenCalledWith('p1', 'c2', 'SUB'));
  });
});
