import { useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { friendlyMessage, isApiError } from '../../api/errors';
import { ErrorState } from '../../components/ui';
import { INSPECTION_LABELS, shortDate } from '../../lib/time';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { ProgressMeter, Skeleton, StatusBadge, humanize } from '../ui/Controls';
import { useToast } from '../ui/Feedback';
import { PROJECT_STATUSES, STAGE_STATUSES, type ProjectStatus } from '../types';
import { ProjectFormModal } from './projectParts';

export function ProjectDetailPage() {
  const { id = '' } = useParams();
  const api = useAdminApi();
  const toast = useToast();
  const project = useAsync(() => api.getProject(id), [api, id], { keepPrevious: true });
  const stages = useAsync(() => api.listStages(id), [api, id], { keepPrevious: true });
  const inspections = useAsync(() => api.listInspections(id), [api, id], { keepPrevious: true });
  const reports = useAsync(() => api.listReports(id), [api, id], { keepPrevious: true });
  const photoDates = useAsync(() => api.listPhotoDates(id), [api, id], { keepPrevious: true });
  const [editing, setEditing] = useState(false);
  const [busy, setBusy] = useState(false);
  const p = project.data;

  if (project.status === 'loading') return <Skeleton rows={6} tall />;
  if (project.status === 'error') {
    return isApiError(project.error, 'NOT_FOUND') ? (
      <div className="ad-empty"><b>Project not found</b><Link className="ad-link" to="/admin/projects">Back to projects</Link></div>
    ) : (
      <ErrorState error={project.error} onRetry={project.reload} />
    );
  }
  if (!p) return null;

  const changeStatus = async (status: ProjectStatus) => {
    setBusy(true);
    try {
      await api.setProjectStatus(p.id, status);
      toast.success(`Project status set to ${humanize(status)}.`);
      project.reload();
    } catch (e) {
      toast.error(friendlyMessage(e));
    } finally {
      setBusy(false);
    }
  };

  const changeStage = async (stageId: string, status: string) => {
    setBusy(true);
    try {
      await api.updateStage(p.id, stageId, { status });
      toast.success('Stage updated.');
      stages.reload();
    } catch (e) {
      toast.error(isApiError(e, 'CONFLICT') ? 'Another stage is already in progress. Complete it first.' : friendlyMessage(e));
    } finally {
      setBusy(false);
    }
  };

  const insp = inspections.data ?? [];
  const done = insp.filter((i) => i.status === 'COMPLETED').length;
  const pending = insp.filter((i) => i.status !== 'COMPLETED').length;

  return (
    <>
      <PageHeader
        crumb={<Link to="/admin/projects">Projects</Link>}
        title={p.projectName}
        lead={`${p.projectLocation} · ${p.customerName}`}
        actions={
          <>
            <label className="ad-hint" htmlFor="status-sel" style={{ fontWeight: 700 }}>Status</label>
            <select id="status-sel" className="ad-in" style={{ width: 160 }} value={p.status} disabled={busy} onChange={(e) => void changeStatus(e.target.value as ProjectStatus)}>
              {PROJECT_STATUSES.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
            </select>
            <button className="ad-btn ghost" onClick={() => setEditing(true)}>Edit project</button>
          </>
        }
      />

      <section className="ad-card" aria-label="Project details">
        <dl className="ad-dl">
          <div><dt>Customer</dt><dd><Link className="ad-link" to={`/admin/customers/${p.customerId}`}>{p.customerName}</Link></dd></div>
          <div><dt>Status</dt><dd><StatusBadge status={p.status} /></dd></div>
          <div><dt>Overall progress</dt><dd><ProgressMeter value={p.progressPercentage} /></dd></div>
          <div><dt>Type</dt><dd>{p.projectType ?? '—'}</dd></div>
          <div><dt>Built-up area</dt><dd>{p.builtUpAreaSqft ? `${p.builtUpAreaSqft.toLocaleString('en-IN')} sq ft` : '—'}</dd></div>
          <div><dt>Start</dt><dd>{p.startDate ? shortDate(p.startDate) : '—'}</dd></div>
          <div><dt>Expected completion</dt><dd>{p.expectedCompletionDate ? shortDate(p.expectedCompletionDate) : '—'}</dd></div>
          <div><dt>Live view hours</dt><dd>{p.viewingHours.start} – {p.viewingHours.end} ({p.viewingHours.timezone})</dd></div>
        </dl>
      </section>

      <div className="ad-stats" style={{ marginTop: 18 }} data-testid="project-counts">
        <div className="ad-stat"><div><b>{photoDates.status === 'success' ? photoDates.data?.length ?? 0 : '…'}</b><span>Days with photos</span></div></div>
        <div className="ad-stat"><div><b>{reports.status === 'success' ? reports.data?.length ?? 0 : '…'}</b><span>Daily reports</span></div></div>
        <div className="ad-stat"><div><b>{inspections.status === 'success' ? done : '…'}</b><span>Inspections completed</span></div></div>
        <div className="ad-stat"><div><b>{inspections.status === 'success' ? pending : '…'}</b><span>Inspections pending</span></div></div>
      </div>

      <div className="ad-grid2">
        <section className="ad-card" aria-labelledby="stages-h">
          <div className="ad-card-h"><h2 id="stages-h">Construction stages</h2></div>
          {stages.status === 'loading' && <Skeleton rows={5} />}
          {stages.status === 'error' && <ErrorState error={stages.error} onRetry={stages.reload} />}
          {stages.status === 'success' && stages.data?.length === 0 && <div className="ad-empty"><b>No stages</b>This project has no stages.</div>}
          {stages.data && stages.data.length > 0 && (
            <ul className="ad-list">
              {stages.data.map((s) => (
                <li key={s.id}>
                  <div className="grow">
                    <b>{s.position}. {s.name}</b>
                    <small>
                      {s.startedOn ? `Started ${shortDate(s.startedOn)}` : 'Not started'}
                      {s.completedOn ? ` · Completed ${shortDate(s.completedOn)}` : ''}
                    </small>
                  </div>
                  <select className="ad-in" style={{ width: 150 }} aria-label={`Status of ${s.name}`} value={s.status} disabled={busy} onChange={(e) => void changeStage(s.id, e.target.value)}>
                    {STAGE_STATUSES.map((x) => <option key={x} value={x}>{humanize(x)}</option>)}
                  </select>
                </li>
              ))}
            </ul>
          )}
        </section>

        <section className="ad-card" aria-labelledby="insp-h">
          <div className="ad-card-h">
            <h2 id="insp-h">Inspections</h2>
            <Link className="ad-link" to={`/admin/inspections?project=${p.id}`}>Manage</Link>
          </div>
          {inspections.status === 'loading' && <Skeleton rows={5} />}
          {inspections.status === 'error' && <ErrorState error={inspections.error} onRetry={inspections.reload} />}
          {inspections.status === 'success' && insp.length === 0 && <div className="ad-empty"><b>No inspections</b>None have been created for this project.</div>}
          {insp.length > 0 && (
            <ul className="ad-list">
              {insp.map((i) => (
                <li key={i.id}>
                  <div className="grow">
                    <b>{INSPECTION_LABELS[i.stage]}</b>
                    <small>{i.inspectionDate ? `${shortDate(i.inspectionDate)}${i.inspectedBy ? ` · ${i.inspectedBy}` : ''}` : 'Not inspected yet'}</small>
                  </div>
                  <StatusBadge status={i.status} />
                </li>
              ))}
            </ul>
          )}
          <div className="ad-actions" style={{ marginTop: 14 }}>
            <Link className="ad-btn ghost sm" to={`/admin/photos?project=${p.id}`}>Photos</Link>
            <Link className="ad-btn ghost sm" to={`/admin/reports?project=${p.id}`}>Reports</Link>
          </div>
        </section>
      </div>

      {editing && (
        <ProjectFormModal
          project={p}
          onClose={() => setEditing(false)}
          onSaved={() => {
            setEditing(false);
            toast.success('Project updated.');
            project.reload();
          }}
        />
      )}
    </>
  );
}
