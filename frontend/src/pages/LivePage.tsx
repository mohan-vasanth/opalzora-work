import { useCallback, useEffect, useState } from 'react';
import type { CameraStatus } from '../api/types';
import { useApi } from '../app/ApiContext';
import { useCurrentProject } from '../app/ProjectContext';
import { EmptyState, ErrorState, Icon, Loading, PageTitle, Tag } from '../components/ui';
import { LivePlayer, type PlayerPhase } from '../live/LivePlayer';
import { formatHours } from '../lib/time';
import { useAsync } from '../lib/useAsync';

const STATUS_POLL_MS = 30_000;

function statusText(st: CameraStatus | undefined, phase: PlayerPhase | null, isTest: boolean): string {
  if (!st) return phase === 'status-error' ? 'Status unavailable' : 'Checking…';
  if (!st.withinViewingHours) return 'Outside viewing hours';
  switch (phase) {
    case 'playing':
      return isTest ? 'Test video playing (not CCTV)' : 'Live now';
    case 'connecting':
    case 'checking':
      return 'Connecting…';
    case 'stalled':
      return 'Reconnecting…';
    case 'not-configured':
      return 'Not set up yet';
    case 'unavailable':
      return 'Offline';
    case 'status-error':
      return 'Status unavailable';
    case 'busy':
      return 'Too many live views open';
    case 'error':
      return 'Stream error';
    default:
      return st.state === 'READY' ? 'Available' : 'Offline';
  }
}

export function LivePage() {
  const api = useApi();
  const project = useCurrentProject();
  const cams = useAsync(() => api.listCameras(project.id), [api, project.id]);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const list = [...(cams.data ?? [])].sort((a, b) => a.position - b.position);
  const camera = list.find((c) => c.id === selectedId) ?? list[0] ?? null;

  const status = useAsync(
    () => (camera ? api.getCameraStatus(project.id, camera.id) : Promise.resolve(undefined)),
    [api, project.id, camera?.id],
    { keepPrevious: true },
  );
  const { reload } = status;
  useEffect(() => {
    const t = window.setInterval(reload, STATUS_POLL_MS);
    return () => window.clearInterval(t);
  }, [reload]);

  // Keep the last good answer for this camera, so one failed 30-second check does not tear down a stream that is playing.
  const [kept, setKept] = useState<CameraStatus | undefined>();
  if (status.data && kept !== status.data) setKept(status.data);
  const st = status.data ?? (kept && kept.cameraId === camera?.id ? kept : undefined);
  const statusFailed = status.status === 'error' && !st;

  const [phase, setPhase] = useState<{ phase: PlayerPhase; test: boolean } | null>(null);
  const onPhase = useCallback((p: PlayerPhase, test: boolean) => setPhase({ phase: p, test }), []);

  return (
    <section className="wrap" data-view="live">
      <PageTitle title="Live CCTV Access" lead="View your construction site live through your smartphone during mutually agreed daytime hours." />
      {cams.status === 'loading' && <Loading label="Loading cameras…" />}
      {cams.status === 'error' && <ErrorState error={cams.error} onRetry={cams.reload} />}
      {cams.status === 'success' && !camera && (
        <EmptyState icon="cctv" title="No camera is connected to this project yet">
          When Opalzora installs a site camera for your project, you will be able to watch it here during the agreed
          viewing hours.
        </EmptyState>
      )}
      {camera && (
        <div className="live-grid">
          <div>
            <LivePlayer
              api={api}
              projectId={project.id}
              camera={camera}
              status={st}
              statusFailed={statusFailed}
              onRetryStatus={reload}
              tz={project.timezone}
              onPhase={onPhase}
            />
            <p className="note" style={{ textAlign: 'left' }}>
              {camera.isTestSource
                ? `${camera.cameraIdentifier} is a test video used during development. It is not a CCTV camera.`
                : 'Live view is available during the mutually agreed daytime viewing hours.'}
            </p>
          </div>
          <div>
            <Tag full>SITE CAMERAS</Tag>
            <div className="camlist" style={{ marginTop: 12 }}>
              {list.map((c) => (
                <button key={c.id} className="cam" aria-pressed={c.id === camera.id} onClick={() => setSelectedId(c.id)}>
                  <span className="thumb" aria-hidden="true">
                    <Icon name="cctv" />
                  </span>
                  <div>
                    <b>{c.cameraIdentifier}</b>
                    <span>{c.cameraName}</span>
                    {c.isTestSource && <span className="pill-s test">Test source</span>}
                  </div>
                </button>
              ))}
            </div>
            <div className="info">
              <div className="card">
                <span className="ic">
                  <Icon name="clock" />
                </span>
                <div>
                  <div className="k">Agreed viewing hours</div>
                  <div className="v">{st ? `${formatHours(st.viewingHours)}, daily` : '—'}</div>
                </div>
              </div>
              <div className="card">
                <span className="ic">
                  <Icon name="cctv" />
                </span>
                <div>
                  <div className="k">Camera status</div>
                  <div className="v" data-testid="camera-status">
                    {statusText(st, phase?.phase ?? null, phase?.test ?? camera.isTestSource)}
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}
    </section>
  );
}
