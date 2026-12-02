import { useNavigate } from 'react-router-dom';
import type { CameraStatus, HomeSummary } from '../api/types';
import { useApi } from '../app/ApiContext';
import { useCurrentProject } from '../app/ProjectContext';
import { ClosingBanner, CommitmentStrip, GoldBadge, StageTracker, TitleBlock } from '../components/Brand';
import { ErrorState, Icon, Loading, ProgressBar, Tag, type IconName } from '../components/ui';
import { dayLabel, formatClock, formatHours, INSPECTION_LABELS, shortDate, todayIn } from '../lib/time';
import { useAsync } from '../lib/useAsync';

export function HomePage() {
  const api = useApi();
  const project = useCurrentProject();
  const q = useAsync(() => api.getSummary(project.id), [api, project.id]);

  return (
    <section className="wrap" data-view="home">
      {q.status === 'loading' && <Loading label="Loading your project…" />}
      {q.status === 'error' && <ErrorState error={q.error} onRetry={q.reload} />}
      {q.status === 'success' && q.data && <HomeContent s={q.data} />}
    </section>
  );
}

function HomeContent({ s }: { s: HomeSummary }) {
  const navigate = useNavigate();
  const p = s.project;
  const tz = p.viewingHours.timezone;
  const current = s.stages.find((x) => x.status === 'IN_PROGRESS');

  const rows: { icon: IconName; label: string; value: string | null }[] = [
    { icon: 'user', label: 'Client name', value: p.customerName },
    { icon: 'home', label: 'Project', value: p.projectName },
    { icon: 'pin', label: 'Project location', value: p.projectLocation },
    { icon: 'building', label: 'Project type', value: p.projectType },
    { icon: 'ruler', label: 'Built-up area', value: p.builtUpAreaSqft ? `${p.builtUpAreaSqft.toLocaleString('en-IN')} sq ft` : null },
    { icon: 'cal', label: 'Start date', value: p.startDate ? shortDate(p.startDate) : 'To be confirmed' },
    { icon: 'clock', label: 'Expected completion', value: p.expectedCompletionDate ? shortDate(p.expectedCompletionDate) : 'To be confirmed' },
  ];

  return (
    <>
      <div className="hero">
        <div>
          <TitleBlock tag="MY HOME" />
          <GoldBadge />
          <div className="rows">
            {rows
              .filter((r) => r.value)
              .map((r) => (
                <div className="rw" key={r.label}>
                  <span className="ic">
                    <Icon name={r.icon} />
                  </span>
                  <span>{r.label}</span>
                  <b>{r.value}</b>
                </div>
              ))}
          </div>
        </div>
        <div>
          <CameraCard s={s} onOpen={() => navigate('/live')} />
          <div className="sec">
            <Tag>CONSTRUCTION STAGE</Tag>
            {s.stages.length > 0 ? (
              <StageTracker stages={s.stages} />
            ) : (
              <p className="lead">Construction stages will appear here once work is scheduled.</p>
            )}
          </div>
          <div className="sec home-progress">
            <Tag>OVERALL PROGRESS</Tag>
            <ProgressBar label={current ? `Current stage: ${current.name}` : 'Project progress'} value={p.progressPercentage} />
          </div>
        </div>
      </div>

      <div className="sec">
        <Tag>TODAY’S UPDATES</Tag>
        <UpdateCards s={s} tz={tz} />
      </div>

      <div className="sec">
        <Tag>OUR COMMITMENT</Tag>
        <CommitmentStrip />
      </div>

      <ClosingBanner contact={s.contact} />
    </>
  );
}

function cameraLine(st: CameraStatus | null): { pill: React.ReactNode; title: string } {
  if (!st) return { pill: <span className="pill-s off">No camera</span>, title: 'Camera not set up yet' };
  if (!st.withinViewingHours)
    return { pill: <span className="pill-s off">Outside viewing hours</span>, title: `Live view opens at ${formatClock(st.viewingHours.start)}` };
  if (st.state === 'READY') return { pill: <span className="pill-s ready">Camera available</span>, title: 'Watch your site now' };
  if (st.state === 'NOT_CONFIGURED') return { pill: <span className="pill-s off">Not set up</span>, title: 'Camera not set up yet' };
  return { pill: <span className="pill-s off">Camera offline</span>, title: 'Camera is offline right now' };
}

/** Home camera card. Shows the latest site *photo* (clearly labelled), never a fake live picture. */
function CameraCard({ s, onOpen }: { s: HomeSummary; onOpen(): void }) {
  const line = cameraLine(s.cameraStatus);
  return (
    <button className="livecard" onClick={onOpen} style={{ display: 'block', width: '100%', textAlign: 'left' }}>
      {s.previewPhoto ? (
        <img src={s.previewPhoto.url} alt="Latest site photograph" />
      ) : (
        <div className="ph">
          <Icon name="cctv" />
        </div>
      )}
      <div className="ov">
        <span>{line.pill}</span>
        {s.previewPhoto && <span className="camtag">LATEST PHOTO · {shortDate(s.previewPhoto.date).toUpperCase()}</span>}
      </div>
      <div className="bt">
        <div>
          <i>LIVE CCTV ACCESS</i>
          <b>{line.title}</b>
          <small>Viewing hours {formatHours(s.project.viewingHours)}</small>
        </div>
        <span className="btn">
          Open live view <Icon name="arrow" />
        </span>
      </div>
    </button>
  );
}

function UpdateCards({ s, tz }: { s: HomeSummary; tz: string }) {
  const navigate = useNavigate();
  const today = todayIn(tz);
  const cam = cameraLine(s.cameraStatus);
  const ph = s.latestPhotoDay;
  const rp = s.latestReport;
  const ins = s.latestInspection;

  const cards: { to: string; icon: IconName; n: string; t: string; v: string; sub: string }[] = [
    {
      to: '/live', icon: 'cctv', n: '01', t: 'Live CCTV',
      v: s.cameraStatus ? cam.title : 'No camera yet',
      sub: s.cameraCount ? `${s.cameraCount} site camera${s.cameraCount > 1 ? 's' : ''} · ${formatHours(s.project.viewingHours)}` : 'Opalzora will connect your site camera',
    },
    {
      to: '/photos', icon: 'camera', n: '02', t: 'Daily photos',
      v: ph ? (ph.date === today ? `${ph.count} new photo${ph.count > 1 ? 's' : ''} today` : `${ph.count} photo${ph.count > 1 ? 's' : ''} · ${dayLabel(ph.date, tz)}`) : 'No photos yet',
      sub: ph ? ph.firstCaption : 'Daily site photos will appear here',
    },
    {
      to: '/reports', icon: 'report', n: '03', t: 'Daily report',
      v: rp ? `Report No. ${rp.number}${rp.date === today ? ' shared today' : ` · ${dayLabel(rp.date, tz)}`}` : 'No report yet',
      sub: rp ? `Overall progress ${rp.progressPercentage}%` : 'Daily progress reports will appear here',
    },
    {
      to: '/inspections', icon: 'shield', n: '04', t: 'Quality inspection',
      v: ins ? INSPECTION_LABELS[ins.stage] : 'No inspection yet',
      sub: ins ? `Latest update ${shortDate(ins.date)}` : 'Stage-wise inspection updates will appear here',
    },
  ];

  return (
    <div className="feats">
      {cards.map((c) => (
        <button className="feat" key={c.to} onClick={() => navigate(c.to)}>
          <span className="ic">
            <Icon name={c.icon} />
            <em>{c.n}</em>
          </span>
          <span className="t">{c.t}</span>
          <span className="v">{c.v}</span>
          <span className="s">{c.sub}</span>
          <span className="go">
            View <Icon name="arrow" />
          </span>
        </button>
      ))}
    </div>
  );
}
