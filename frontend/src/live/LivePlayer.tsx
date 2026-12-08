import { useCallback, useEffect, useRef, useState } from 'react';
import { isApiError } from '../api/errors';
import type { Camera, CameraStatus, LiveSession, LiveViewApi, StreamEvent } from '../api/types';
import { Icon } from '../components/ui';
import { formatHours, stamp } from '../lib/time';
import { playHls } from './hlsPlayer';
import { playWhep } from './whep';

/**
 * What the frame is showing right now. LIVE is shown only for `playing` with a real (non-test) source —
 * never because of the clock, and never over a still image.
 */
export type PlayerPhase =
  | 'checking'
  | 'status-error'
  | 'outside'
  | 'not-configured'
  | 'unavailable'
  | 'connecting'
  | 'playing'
  | 'stalled'
  | 'busy'
  | 'error';

const STALL_CHECKS = 3; // 3 × 2 s without the picture advancing → "Reconnecting"
const RENEW_BEFORE_END_MS = 60_000; // ask for a fresh session a minute before the current one is cut
const STABLE_AFTER_MS = 60_000; // a stream that played this long earns its automatic-reconnect budget back
const AUTO_RECONNECTS = 2;
const MAX_TIMER_MS = 2 * 60 * 60 * 1000;

/** Gate decided from the backend's camera status, before any stream is requested. */
export function gateFor(status: CameraStatus | undefined, statusFailed = false): PlayerPhase | 'ok' {
  if (!status) return statusFailed ? 'status-error' : 'checking';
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
  statusFailed = false,
  onRetryStatus,
  tz,
  onPhase,
}: {
  api: LiveViewApi;
  projectId: string;
  camera: Camera;
  status: CameraStatus | undefined;
  /** The status request failed and there is no earlier answer to fall back on. */
  statusFailed?: boolean;
  /** Asks the page to check the camera status again. */
  onRetryStatus?(): void;
  tz: string;
  onPhase?(phase: PlayerPhase, isTestSource: boolean): void;
}) {
  const [attempt, setAttempt] = useState(0);
  const budget = useRef(AUTO_RECONNECTS);
  const gate = gateFor(status, statusFailed);

  useEffect(() => {
    if (gate !== 'ok') onPhase?.(gate, camera.isTestSource);
  }, [gate, camera.isTestSource, onPhase]);

  if (gate !== 'ok') {
    const canRetry = gate === 'status-error' || gate === 'unavailable';
    return (
      <Frame camera={camera} tz={tz} pill={pillFor(gate, camera.isTestSource)}>
        <Overlay phase={gate} hours={status ? formatHours(status.viewingHours) : ''} onRetry={canRetry ? onRetryStatus : undefined} />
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
      onRetry={() => {
        budget.current = AUTO_RECONNECTS;
        setAttempt((a) => a + 1);
      }}
      onReconnect={() => {
        if (budget.current <= 0) return false;
        budget.current -= 1;
        setAttempt((a) => a + 1);
        return true;
      }}
      onStable={() => {
        budget.current = AUTO_RECONNECTS;
      }}
      onRenew={() => setAttempt((a) => a + 1)}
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
  onReconnect,
  onStable,
  onRenew,
}: {
  api: LiveViewApi;
  projectId: string;
  camera: Camera;
  tz: string;
  hours: string;
  onPhase?(phase: PlayerPhase, isTestSource: boolean): void;
  onRetry(): void;
  /** Starts a fresh session after an unexpected end; false when the automatic budget is used up. */
  onReconnect(): boolean;
  onStable(): void;
  onRenew(): void;
}) {
  const videoRef = useRef<HTMLVideoElement>(null);
  const frameRef = useRef<HTMLDivElement>(null);
  const [phase, setPhaseState] = useState<PlayerPhase>('connecting');
  const [isTest, setIsTest] = useState(camera.isTestSource);
  const testRef = useRef(camera.isTestSource);
  // The parent recreates these callbacks on every render; the long-lived effect below must not restart because of that.
  const handlers = useRef({ onReconnect, onStable, onRenew });
  useEffect(() => {
    handlers.current = { onReconnect, onStable, onRenew };
  });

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
    let session: LiveSession | null = null;
    let startedAt = 0;
    let fellBack = false;
    let reported = false;
    let stableTimer = 0;
    let renewTimer = 0;

    const report = (e: StreamEvent) => {
      if (!session) return;
      void api.reportStreamEvent(projectId, camera.id, session.sessionId, e).catch(() => undefined);
    };
    const protocolOf = (): 'WEBRTC' | 'HLS' => (fellBack ? 'HLS' : 'WEBRTC');

    const onPlaying = () => {
      still = 0;
      setPhase('playing');
      if (!reported && session) {
        reported = true;
        report({ outcome: fellBack ? 'FALLBACK' : 'STARTED', protocol: protocolOf(), startupMs: Math.round(performance.now() - startedAt) });
      }
      window.clearTimeout(stableTimer);
      stableTimer = window.setTimeout(() => handlers.current.onStable(), STABLE_AFTER_MS);
    };
    // The page is being closed or reloaded: React does not run effect cleanups then, so the viewer-left call goes out here, with
    // keepalive so the browser still delivers it. (If it never arrives, the server frees the slot when the session expires.)
    const onPageHide = () => {
      if (session) void api.endStreamSession(projectId, camera.id, session.sessionId, { keepalive: true }).catch(() => undefined);
    };
    // Coming back from the browser's back/forward cache: the session above was ended on the way out, so start a fresh one.
    const onPageShow = (e: PageTransitionEvent) => {
      if (e.persisted && session) handlers.current.onRenew();
    };
    window.addEventListener('pagehide', onPageHide);
    window.addEventListener('pageshow', onPageShow);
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
      else if (isApiError(e, 'RATE_LIMITED')) setPhase('busy');
      else {
        if (session) report({ outcome: 'FAILED', protocol: protocolOf() });
        setPhase('error');
      }
    };

    // The media connection ended on its own (server cut it, network dropped): get a fresh session quietly a few times,
    // then stop and say so. If the viewing hours have closed, the new request is refused and the page says that instead.
    const lost = () => {
      if (cancelled) return;
      if (!handlers.current.onReconnect()) {
        if (session) report({ outcome: 'FAILED', protocol: protocolOf() });
        setPhase('error');
      }
    };

    (async () => {
      try {
        const grant = await api.createStreamSession(projectId, camera.id, 'SUB');
        if (cancelled) {
          if (grant.kind === 'live') void api.endStreamSession(projectId, camera.id, grant.sessionId).catch(() => undefined);
          return;
        }
        if (grant.kind === 'test-pattern') {
          // Browser-generated test pattern exists only in demo builds.
          if (import.meta.env.MODE !== 'demo') throw new Error('Test pattern is only available in demo mode');
          testRef.current = grant.isTestSource;
          setIsTest(grant.isTestSource);
          const { startTestPattern } = await import('./testPattern');
          const stop = startTestPattern(video);
          void video.play().catch(() => undefined);
          detach = stop;
          if (cancelled) detach();
          return;
        }
        session = grant;
        startedAt = performance.now();
        testRef.current = grant.isTestSource;
        setIsTest(grant.isTestSource);
        try {
          const h = await playWhep(video, { url: grant.whepUrl, token: grant.token, iceServers: grant.iceServers }, lost);
          detach = h.stop;
        } catch {
          if (cancelled) return;
          fellBack = true; // WebRTC could not be set up here: HLS is the fallback
          const h = await playHls(video, grant.hlsUrl, grant.token, lost);
          detach = h.stop;
        }
        if (cancelled) {
          detach();
          return;
        }
        // clamped: a timer longer than about 24 days overflows and would fire at once
        const untilRenew = Math.min(MAX_TIMER_MS, Math.max(5_000, new Date(grant.sessionEndsAt).getTime() - Date.now() - RENEW_BEFORE_END_MS));
        renewTimer = window.setTimeout(() => handlers.current.onRenew(), untilRenew);
      } catch (e) {
        fail(e);
      }
    })();

    return () => {
      cancelled = true;
      window.clearInterval(watchdog);
      window.clearTimeout(stableTimer);
      window.clearTimeout(renewTimer);
      video.removeEventListener('playing', onPlaying);
      video.removeEventListener('waiting', onWaiting);
      video.removeEventListener('error', onError);
      window.removeEventListener('pagehide', onPageHide);
      window.removeEventListener('pageshow', onPageShow);
      detach();
      if (session) void api.endStreamSession(projectId, camera.id, session.sessionId).catch(() => undefined);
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
    case 'status-error':
      return <span className="pill-s off">Status unknown</span>;
    case 'busy':
      return <span className="pill-s off">Busy</span>;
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
    'status-error': { icon: 'x', title: 'Couldn’t check the camera', text: 'We could not reach the camera service. Please try again.', retry: true },
    connecting: { icon: 'cctv', title: 'Connecting to camera…', text: 'The video will start in a moment.', spin: true },
    stalled: { icon: 'cctv', title: 'Reconnecting…', text: 'The video has paused. Trying to resume.', spin: true },
    outside: { icon: 'clock', title: 'Outside Viewing Hours', text: `Live view is available ${hours}, as mutually agreed.` },
    'not-configured': { icon: 'cctv', title: 'Camera not set up yet', text: 'Opalzora will connect this camera soon.' },
    unavailable: { icon: 'cctv', title: 'Camera offline', text: 'The camera is not reachable right now. Please try again later.', retry: true },
    busy: { icon: 'cctv', title: 'Too many live views open', text: 'Close another live view and try again.', retry: true },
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
