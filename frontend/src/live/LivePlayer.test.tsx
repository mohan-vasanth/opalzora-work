import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ApiError } from '../api/errors';
import type { Camera, CameraStatus, LiveViewApi, StreamGrant } from '../api/types';
import { LivePlayer } from './LivePlayer';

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

function apiWith(getStream: () => Promise<StreamGrant>) {
  return { getStream: vi.fn(getStream) } as unknown as LiveViewApi & { getStream: ReturnType<typeof vi.fn> };
}

const hlsGrant = (isTestSource: boolean): StreamGrant => ({ kind: 'hls', url: 'https://stream.example/abc/index.m3u8', expiresAt: '', isTestSource });
const badge = () => screen.getByTestId('live-badge');

beforeEach(() => {
  // Pretend the browser plays HLS natively so no network library is needed in tests.
  Object.defineProperty(HTMLMediaElement.prototype, 'canPlayType', { configurable: true, value: () => 'maybe' });
});
afterEach(() => vi.restoreAllMocks());

describe('LivePlayer — honest LIVE indicator', () => {
  it('outside viewing hours: shows the message and never requests a stream', async () => {
    const api = apiWith(() => Promise.resolve(hlsGrant(false)));
    render(<LivePlayer api={api} projectId="p1" camera={camera} status={status({ withinViewingHours: false })} tz="Asia/Kolkata" />);
    expect(screen.getByText('Outside Viewing Hours')).toBeInTheDocument();
    expect(screen.getByText(/9:00 AM – 5:00 PM/)).toBeInTheDocument();
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
    expect(api.getStream).not.toHaveBeenCalled();
  });

  it('camera offline: shows offline, no LIVE', () => {
    const api = apiWith(() => Promise.resolve(hlsGrant(false)));
    render(<LivePlayer api={api} projectId="p1" camera={camera} status={status({ state: 'OFFLINE' })} tz="Asia/Kolkata" />);
    expect(screen.getByText('Camera offline')).toBeInTheDocument();
    expect(within(badge()).getByText('Offline')).toBeInTheDocument();
    expect(api.getStream).not.toHaveBeenCalled();
  });

  it('real camera: LIVE appears only after the video actually starts playing', async () => {
    const api = apiWith(() => Promise.resolve(hlsGrant(false)));
    const { container } = render(<LivePlayer api={api} projectId="p1" camera={camera} status={status()} tz="Asia/Kolkata" />);
    expect(within(badge()).getByText('Connecting')).toBeInTheDocument();
    await waitFor(() => expect(api.getStream).toHaveBeenCalledWith('p1', 'c1'));
    const video = container.querySelector('video')!;
    await waitFor(() => expect(video.getAttribute('src')).toBe('https://stream.example/abc/index.m3u8'));
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();

    act(() => {
      fireEvent(video, new Event('playing'));
    });
    expect(within(badge()).getByText('Live')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Full screen' })).toBeInTheDocument();
  });

  it('test source: shows "Test video", never LIVE, even while playing', async () => {
    const api = apiWith(() => Promise.resolve(hlsGrant(true)));
    const { container } = render(<LivePlayer api={api} projectId="p1" camera={camera} status={status()} tz="Asia/Kolkata" />);
    const video = container.querySelector('video')!;
    await waitFor(() => expect(video.getAttribute('src')).toBeTruthy());
    act(() => {
      fireEvent(video, new Event('playing'));
    });
    expect(within(badge()).getByText('Test video')).toBeInTheDocument();
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
  });

  it('backend refuses outside hours even if the cached status said open', async () => {
    const api = apiWith(() => Promise.reject(new ApiError('OUTSIDE_VIEWING_HOURS', 'closed', 403)));
    render(<LivePlayer api={api} projectId="p1" camera={camera} status={status()} tz="Asia/Kolkata" />);
    expect(await screen.findByText('Outside Viewing Hours')).toBeInTheDocument();
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
  });

  it('stream error: explains and offers a retry that requests a new stream', async () => {
    const api = apiWith(() => Promise.reject(new ApiError('SERVER', 'boom', 500)));
    render(<LivePlayer api={api} projectId="p1" camera={camera} status={status()} tz="Asia/Kolkata" />);
    expect(await screen.findByText('Unable to play the video')).toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
    await waitFor(() => expect(api.getStream).toHaveBeenCalledTimes(2));
  });

  it('video element error after playing removes LIVE', async () => {
    const api = apiWith(() => Promise.resolve(hlsGrant(false)));
    const { container } = render(<LivePlayer api={api} projectId="p1" camera={camera} status={status()} tz="Asia/Kolkata" />);
    const video = container.querySelector('video')!;
    await waitFor(() => expect(video.getAttribute('src')).toBeTruthy());
    act(() => {
      fireEvent(video, new Event('playing'));
    });
    act(() => {
      fireEvent(video, new Event('error'));
    });
    expect(within(badge()).queryByText('Live')).not.toBeInTheDocument();
    expect(within(badge()).getByText('Stream error')).toBeInTheDocument();
  });
});
