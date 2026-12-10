import { Link } from 'react-router-dom';
import { ErrorState, Icon, type IconName } from '../../components/ui';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi, type AdminApi } from '../adminApi';
import { Skeleton, humanize } from '../ui/Controls';
import type { AuditRow } from '../types';

interface Stats {
  customers: number;
  activeCustomers: number;
  projects: number;
  byStatus: Record<'PLANNED' | 'ACTIVE' | 'ON_HOLD' | 'COMPLETED', number>;
}

/** Counts come only from existing list endpoints (exact totals); nothing is estimated. */
async function loadStats(api: AdminApi): Promise<Stats> {
  const first = await api.listCustomers({ page: 0, size: 100 });
  const customers = first.total;
  let activeCustomers = first.items.filter((c) => c.active).length;
  let loaded = first.items.length;
  for (let page = 1; loaded < customers && page < 100; page++) {
    const r = await api.listCustomers({ page, size: 100 });
    if (r.items.length === 0) break;
    activeCustomers += r.items.filter((c) => c.active).length;
    loaded += r.items.length;
  }

  const statuses = ['PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED'] as const;
  const [projects, ...counts] = await Promise.all([
    api.listProjects({ size: 1 }).then((r) => r.total),
    ...statuses.map((s) => api.listProjects({ status: s, size: 1 }).then((r) => r.total)),
  ]);
  return {
    customers,
    activeCustomers,
    projects,
    byStatus: { PLANNED: counts[0], ACTIVE: counts[1], ON_HOLD: counts[2], COMPLETED: counts[3] },
  };
}

function Stat({ icon, value, label, to }: { icon: IconName; value: number; label: string; to?: string }) {
  const body = (
    <>
      <span className="ic">
        <Icon name={icon} />
      </span>
      <div>
        <b>{value.toLocaleString('en-IN')}</b>
        <span>{label}</span>
      </div>
    </>
  );
  return to ? (
    <Link className="ad-stat" to={to} style={{ textDecoration: 'none', color: 'inherit' }}>
      {body}
    </Link>
  ) : (
    <div className="ad-stat">{body}</div>
  );
}

export const formatWhen = (iso: string) =>
  new Date(iso).toLocaleString('en-IN', { timeZone: 'Asia/Kolkata', day: 'numeric', month: 'short', hour: '2-digit', minute: '2-digit' });

export function describeAudit(r: AuditRow): string {
  const who = r.actorRole ? `${humanize(r.actorRole)} ${r.actorId ? r.actorId.slice(0, 8) : ''}`.trim() : 'System';
  return `${who} · ${r.entityType}`;
}

export function DashboardPage() {
  const api = useAdminApi();
  const stats = useAsync(() => loadStats(api), [api]);
  const summary = useAsync(() => api.getDashboardSummary(), [api]);
  const activity = useAsync(() => api.listAudit({ limit: 10 }), [api]);

  return (
    <>
      <PageHeader title="Dashboard" lead="A live overview of customers, projects and the latest activity." />

      {stats.status === 'loading' && (
        <div className="ad-stats" aria-label="Loading summary">
          {Array.from({ length: 7 }, (_, i) => (
            <div className="ad-stat" key={i}>
              <Skeleton rows={2} />
            </div>
          ))}
        </div>
      )}
      {stats.status === 'error' && <ErrorState error={stats.error} onRetry={stats.reload} />}
      {stats.status === 'success' && stats.data && (
        <>
          <div className="ad-stats" data-testid="dashboard-stats">
            <Stat icon="users" value={stats.data.customers} label="Total customers" to="/admin/customers" />
            <Stat icon="check" value={stats.data.activeCustomers} label="Active customers" to="/admin/customers" />
            <Stat icon="building" value={stats.data.projects} label="Total projects" to="/admin/projects" />
            <Stat icon="check" value={stats.data.byStatus.ACTIVE} label="Active projects" to="/admin/projects" />
            <Stat icon="cal" value={stats.data.byStatus.PLANNED} label="Planned projects" to="/admin/projects" />
            <Stat icon="clock" value={stats.data.byStatus.ON_HOLD} label="On-hold projects" to="/admin/projects" />
            <Stat icon="award" value={stats.data.byStatus.COMPLETED} label="Completed projects" to="/admin/projects" />
          </div>
        </>
      )}

      {/* Whole-system totals come from their own endpoint, so a failure here never hides the rest of the dashboard. */}
      {summary.status === 'loading' && (
        <div className="ad-stats" style={{ marginTop: 14 }} aria-label="Loading totals">
          {Array.from({ length: 4 }, (_, i) => (
            <div className="ad-stat" key={i}>
              <Skeleton rows={2} />
            </div>
          ))}
        </div>
      )}
      {summary.status === 'error' && (
        <div style={{ marginTop: 14 }}>
          <ErrorState error={summary.error} onRetry={summary.reload} />
        </div>
      )}
      {summary.status === 'success' && summary.data && (
        <div className="ad-stats" style={{ marginTop: 14 }} data-testid="dashboard-totals">
          <Stat icon="camera" value={summary.data.totalPhotos} label="Site photos" to="/admin/photos" />
          <Stat icon="report" value={summary.data.totalReports} label="Daily reports" to="/admin/reports" />
          <Stat icon="clock" value={summary.data.pendingInspections} label="Pending inspections" to="/admin/inspections" />
          <Stat icon="shield" value={summary.data.completedInspections} label="Completed inspections" to="/admin/inspections" />
        </div>
      )}

      <div className="ad-grid2">
        <section className="ad-card" aria-labelledby="recent-h">
          <div className="ad-card-h">
            <h2 id="recent-h">Recent activity</h2>
          </div>
          {activity.status === 'loading' && <Skeleton rows={6} />}
          {activity.status === 'error' && <ErrorState error={activity.error} onRetry={activity.reload} />}
          {activity.status === 'success' && activity.data?.length === 0 && (
            <div className="ad-empty"><b>No activity yet</b>Changes made in the dashboard will be listed here.</div>
          )}
          {activity.status === 'success' && activity.data && activity.data.length > 0 && (
            <ul className="ad-history" style={{ listStyle: 'none' }}>
              {activity.data.map((r) => (
                <li key={r.id}>
                  <b>{humanize(r.action)}</b>
                  <span>{describeAudit(r)}</span>
                  <span style={{ color: 'var(--muted)' }}>{formatWhen(r.createdAt)}</span>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="ad-card" aria-labelledby="quick-h">
          <div className="ad-card-h">
            <h2 id="quick-h">Quick actions</h2>
          </div>
          <div className="ad-pick">
            <Link className="ad-btn ghost" to="/admin/onboarding">
              <Icon name="check" /> Start guided customer setup
            </Link>
            <Link className="ad-btn ghost" to="/admin/customers?new=1">
              <Icon name="users" /> Add a customer
            </Link>
            <Link className="ad-btn ghost" to="/admin/projects?new=1">
              <Icon name="building" /> Create a project
            </Link>
            <Link className="ad-btn ghost" to="/admin/photos">
              <Icon name="camera" /> Upload site photos
            </Link>
            <Link className="ad-btn ghost" to="/admin/reports">
              <Icon name="report" /> Write a daily report
            </Link>
          </div>
        </section>
      </div>
    </>
  );
}
