import { useCallback, useEffect, useRef, useState } from 'react';
import { isApiError } from '../api/errors';
import type { Camera, CameraStatus, LiveViewApi, StreamGrant } from '../api/types';
import { Icon } from '../components/ui';
import { formatHours, stamp } from '../lib/time';

/**
 * What the frame is showing right now. LIVE is shown only for `playing` with a real (non-test) source —
 * never because of the clock, and never over a still image.
 */
export type PlayerPhase =
  | 'checking'
  | 'outside'
  | 'not-configured'
  | 'unavailable'
  | 'connecting'
  | 'playing'
  | 'stalled'
  | 'error';

const STALL_CHECKS = 3; // 3 × 2 s without the picture advancing → "Reconnecting"
const TOKEN_REFRESH_MS = 4 * 60_000; // stream grants last 5 minutes

/** Gate decided from the backend's camera status, before any stream is requested. */
export function gateFor(status: CameraStatus | undefined): PlayerPhase | 'ok' {
  if (!status) return 'checking';
  if (!status.withinViewingHours) return 'outside';
  if (status.state === 'NOT_CONFIGURED') return 'not-configured';
  if (status.state !== 'READY') return 'unavailable';
  return 'ok';
}

export function LivePlayer({
  api,
  projectId,
  camera,
  status,
  tz,
  onPhase,
}: {
  api: LiveViewApi;
  projectId: string;
  camera: Camera;
  status: CameraStatus | undefined;
  tz: string;
  onPhase?(phase: PlayerPhase, isTestSource: boolean): void;
}) {
  const [attempt, setAttempt] = useState(0);
  const gate = gateFor(status);

  useEffect(() => {
    if (gate !== 'ok') onPhase?.(gate, camera.isTestSource);
  }, [gate, camera.isTestSource, onPhase]);

  if (gate !== 'ok') {
    return (
      <Frame camera={camera} tz={tz} pill={pillFor(gate, camera.isTestSource)}>
        <Overlay phase={gate} hours={status ? formatHours(status.viewingHours) : ''} />
      </Frame>
    );
  }
  return (
    <StreamView
      key={`${camera.id}:${attempt}`}
      api={api}
      projectId={projectId}
      camera={camera}
      tz={tz}
      hours={status ? formatHours(status.viewingHours) : ''}
      onPhase={onPhase}
      onRetry={() => setAttempt((a) => a + 1)}
    />
  );
}

function StreamView({
  api,
  projectId,
  camera,
  tz,
  hours,
  onPhase,
  onRetry,
}: {
  api: LiveViewApi;
  projectId: string;
  camera: Camera;
  tz: string;
  hours: string;
  onPhase?(phase: PlayerPhase, isTestSource: boolean): void;
  onRetry(): void;
}) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const frameRef = useRef<HTMLDivElement>(null);
  const [phase, setPhaseState] = useState<PlayerPhase>('connecting');
  const [isTest, setIsTest] = useState(camera.isTestSource);
  const testRef = useRef(camera.isTestSource);

  const setPhase = useCallback(
    (p: PlayerPhase) => {
      setPhaseState(p);
      onPhase?.(p, testRef.current);
    },
    [onPhase],
  );

  useEffect(() => {
    onPhase?.('connecting', testRef.current);
    const video = videoRef.current;
    if (!video) return;
    let cancelled = false;
    let detach: () => void = () => {};
    let lastTime = -1;
    let still = 0;

    const onPlaying = () => {
      still = 0;
      setPhase('playing');
    };
    const onWaiting = () => setPhase('stalled');
    const onError = () => setPhase('error');
    video.addEventListener('playing', onPlaying);
    video.addEventListener('waiting', onWaiting);
    video.addEventListener('error', onError);

    // Watchdog: the badge must reflect a picture that is actually moving.
    const watchdog = window.setInterval(() => {
      if (video.paused || video.readyState < 2) return;
      if (video.currentTime === lastTime) {
        still += 1;
        if (still === STALL_CHECKS) setPhase('stalled');
      } else {
        if (still >= STALL_CHECKS) setPhase('playing');
        still = 0;
        lastTime = video.currentTime;
      }
    }, 2000);

    const fail = (e: unknown) => {
      if (cancelled) return;
      if (isApiError(e, 'OUTSIDE_VIEWING_HOURS')) setPhase('outside');
      else if (isApiError(e, 'CAMERA_UNAVAILABLE') || isApiError(e, 'NOT_FOUND')) setPhase('unavailable');
      else setPhase('error');
    };

    (async () => {
      try {
        const grant = await api.getStream(projectId, camera.id);
        if (cancelled) return;
        testRef.current = grant.isTestSource;
        setIsTest(grant.isTestSource);
        detach = await attach(video, grant, () => !cancelled && setPhase('error'));
        if (cancelled) detach();
      } catch (e) {
        fail(e);
      }
    })();

    // Re-authorise periodically; the backend refuses once viewing hours end.
    const refresh = window.setInterval(() => {
      api.getStream(projectId, camera.id).catch((e) => {
        if (isApiError(e, 'OUTSIDE_VIEWING_HOURS')) {
          detach();
          setPhase('outside');
        }
      });
    }, TOKEN_REFRESH_MS);

    return () => {
      cancelled = true;
      window.clearInterval(watchdog);
      window.clearInterval(refresh);
      video.removeEventListener('playing', onPlaying);
      video.removeEventListener('waiting', onWaiting);
      video.removeEventListener('error', onError);
      detach();
    };
  }, [api, projectId, camera.id, setPhase, onPhase]);

  const fullscreen = () => {
    const el = frameRef.current;
    const v = videoRef.current as (HTMLVideoElement & { webkitEnterFullscreen?: () => void }) | null;
    try {
      if (document.fullscreenElement) {
        void document.exitFullscreen();
      } else if (el?.requestFullscreen) {
        el.requestFullscreen().catch(() => v?.webkitEnterFullscreen?.());
      } else {
        v?.webkitEnterFullscreen?.(); // iOS Safari
      }
    } catch {
      /* full screen not available */
    }
  };

  const overlay = phase === 'playing' ? null : phase;
  return (
    <Frame camera={camera} tz={tz} pill={pillFor(phase, isTest)} frameRef={frameRef}>
      <video ref={videoRef} muted playsInline autoPlay aria-label={`${camera.cameraIdentifier} video`} />
      {phase === 'playing' && (
        <button className="br" aria-label="Full screen" onClick={fullscreen}>
          <Icon name="max" />
        </button>
      )}
      {overlay && <Overlay phase={overlay} hours={hours} onRetry={onRetry} />}
    </Frame>
  );
}

async function attach(video: HTMLVideoElement, grant: StreamGrant, onFatal: () => void): Promise<() => void> {
  if (grant.kind === 'test-pattern') {
    // Browser-generated test pattern exists only in demo builds; production test sources come from the gateway (Phase 6).
    if (import.meta.env.MODE !== 'demo') throw new Error('Test pattern is only available in demo mode');
    const { startTestPattern } = await import('./testPattern');
    const stop = startTestPattern(video);
    video.play().catch(() => {});
    return stop;
  }
  // HLS: Safari plays it natively; other browsers use hls.js (loaded only when needed).
  if (video.canPlayType('application/vnd.apple.mpegurl')) {
    video.src = grant.url;
    video.play().catch(() => {});
    return () => {
      video.removeAttribute('src');
      video.load();
    };
  }
  const { default: Hls } = await import('hls.js');
  if (!Hls.isSupported()) throw new Error('HLS is not supported in this browser');
  const hls = new Hls({ lowLatencyMode: true });
  hls.on(Hls.Events.ERROR, (_evt, data) => {
    if (data.fatal) onFatal();
  });
  hls.loadSource(grant.url);
  hls.attachMedia(video);
  video.play().catch(() => {});
  return () => hls.destroy();
}

function pillFor(phase: PlayerPhase, isTest: boolean) {
  switch (phase) {
    case 'playing':
      return isTest ? <span className="pill-s test">Test video</span> : <span className="pill-s live">Live</span>;
    case 'connecting':
    case 'checking':
      return <span className="pill-s off">Connecting</span>;
    case 'stalled':
      return <span className="pill-s off">Reconnecting</span>;
    case 'outside':
      return <span className="pill-s off">Outside viewing hours</span>;
    case 'not-configured':
      return <span className="pill-s off">Not set up</span>;
    case 'unavailable':
      return <span className="pill-s off">Offline</span>;
    case 'error':
      return <span className="pill-s off">Stream error</span>;
  }
}

function Frame({
  camera,
  tz,
  pill,
  frameRef,
  children,
}: {
  camera: Camera;
  tz: string;
  pill: React.ReactNode;
  frameRef?: React.Ref<HTMLDivElement>;
  children: React.ReactNode;
}) {
  return (
    <div className="frame" ref={frameRef}>
      {children}
      <div className="tl" data-testid="live-badge">
        {pill}
      </div>
      <div className="tr">
        <span className="camtag">
          {camera.cameraIdentifier} · {camera.cameraName.toUpperCase()}
        </span>
      </div>
      <Clock tz={tz} />
    </div>
  );
}

function Clock({ tz }: { tz: string }) {
  const [now, setNow] = useState(() => new Date());
  useEffect(() => {
    const t = window.setInterval(() => setNow(new Date()), 1000);
    return () => window.clearInterval(t);
  }, []);
  return (
    <div className="bl" aria-label="Current date and time at the site">
      {stamp(tz, now)}
    </div>
  );
}

function Overlay({ phase, hours, onRetry }: { phase: PlayerPhase; hours: string; onRetry?: () => void }) {
  const content: Record<Exclude<PlayerPhase, 'playing'>, { icon: 'clock' | 'cctv' | 'x'; title: string; text: string; retry?: boolean; spin?: boolean }> = {
    checking: { icon: 'cctv', title: 'Checking camera…', text: 'One moment.', spin: true },
    connecting: { icon: 'cctv', title: 'Connecting to camera…', text: 'The video will start in a moment.', spin: true },
    stalled: { icon: 'cctv', title: 'Reconnecting…', text: 'The video has paused. Trying to resume.', spin: true },
    outside: { icon: 'clock', title: 'Outside Viewing Hours', text: `Live view is available ${hours}, as mutually agreed.` },
    'not-configured': { icon: 'cctv', title: 'Camera not set up yet', text: 'Opalzora will connect this camera soon.' },
    unavailable: { icon: 'cctv', title: 'Camera offline', text: 'The camera is not reachable right now. Please try again later.', retry: true },
    error: { icon: 'x', title: 'Unable to play the video', text: 'The stream could not be loaded.', retry: true },
  };
  if (phase === 'playing') return null;
  const c = content[phase];
  return (
    <div className="off" role="status">
      <div>
        {c.spin ? (
          <span className="spin" style={{ margin: '0 auto 12px', display: 'block' }} aria-hidden="true" />
        ) : (
          <span className="ic">
            <Icon name={c.icon} />
          </span>
        )}
        <b>{c.title}</b>
        <span>{c.text}</span>
        {c.retry && onRetry && (
          <button className="btn ghost" onClick={onRetry}>
            Try again
          </button>
        )}
      </div>
    </div>
  );
}
