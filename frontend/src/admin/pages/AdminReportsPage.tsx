import { useState } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { CheckItem, ErrorState, Icon, Tag } from '../../components/ui';
import { longDate, shortDate } from '../../lib/time';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { Field, ProgressMeter, ProjectSelect, Skeleton } from '../ui/Controls';
import { useToast } from '../ui/Feedback';
import { ReportFormModal } from './reportParts';
import type { Report } from '../types';

const qty = (n: number) => n.toLocaleString('en-IN', { maximumFractionDigits: 2 });

function ReportView({ r }: { r: Report }) {
  const total = r.manpower.reduce((a, m) => a + m.headcount, 0);
  return (
    <article className="ad-card" aria-label={`Report for ${longDate(r.reportDate)}`}>
      <div className="ad-card-h"><h2>Report No. {r.number} · {longDate(r.reportDate)}</h2></div>
      <Tag full>Work completed</Tag>
      <div style={{ margin: '10px 0 16px' }}>{r.workCompleted.map((w, i) => <CheckItem key={i}>{w}</CheckItem>)}</div>
      <Tag full>Manpower deployed</Tag>
      <p style={{ margin: '10px 0 16px' }}>
        {r.manpower.length === 0 ? 'None recorded.' : <>{r.manpower.map((m) => `${m.role}: ${m.headcount}`).join(' · ')} — <b>{total} on site</b></>}
      </p>
      <Tag full>Materials received</Tag>
      <p style={{ margin: '10px 0 16px' }}>{r.materials.length === 0 ? 'None recorded.' : r.materials.map((m) => `${m.material}: ${qty(m.quantity)} ${m.unit}`).join(' · ')}</p>
      <Tag full>Site progress</Tag>
      <div style={{ margin: '10px 0 16px' }}>
        {r.siteProgressSummary && <p style={{ marginBottom: 8 }}>{r.siteProgressSummary}</p>}
        <ProgressMeter value={r.progressPercentage} />
      </div>
      <Tag full>Planned for the next day</Tag>
      <div style={{ margin: '10px 0 16px' }}>{r.nextDayPlan.length === 0 ? 'None recorded.' : r.nextDayPlan.map((w, i) => <CheckItem key={i} variant="next">{w}</CheckItem>)}</div>
      {r.remarks && (<><Tag full>Remarks</Tag><p style={{ marginTop: 10 }}>{r.remarks}</p></>)}
    </article>
  );
}

export function AdminReportsPage() {
  const api = useAdminApi();
  const toast = useToast();
  const [params, setParams] = useSearchParams();
  const projectId = params.get('project') ?? '';
  const [from, setFrom] = useState('');
  const [to, setTo] = useState('');
  const [selected, setSelected] = useState('');
  const [form, setForm] = useState<'new' | 'edit' | null>(null);

  const project = useAsync(() => (projectId ? api.getProject(projectId) : Promise.resolve(null)), [api, projectId], { keepPrevious: true });
  const list = useAsync(() => (projectId ? api.listReports(projectId) : Promise.resolve([])), [api, projectId], { keepPrevious: true });
  const reports = (list.data ?? []).filter((r) => (!from || r.reportDate >= from) && (!to || r.reportDate <= to));
  const open = selected && reports.some((r) => r.reportDate === selected) ? selected : (reports[0]?.reportDate ?? '');
  const detail = useAsync(() => (projectId && open ? api.getReport(projectId, open) : Promise.resolve(null)), [api, projectId, open], { keepPrevious: true });

  return (
    <>
      <PageHeader
        title="Reports"
        lead="Daily progress reports shared with customers."
        actions={projectId ? <button className="ad-btn" onClick={() => setForm('new')}>New report</button> : undefined}
      />
      <div className="ad-filters">
        <ProjectSelect value={projectId} onChange={(id) => { setParams(id ? { project: id } : {}, { replace: true }); setSelected(''); }} />
        <Field label="From date">{(p) => <input className="ad-in" {...p} type="date" value={from} onChange={(e) => setFrom(e.target.value)} />}</Field>
        <Field label="To date">{(p) => <input className="ad-in" {...p} type="date" value={to} onChange={(e) => setTo(e.target.value)} />}</Field>
      </div>

      {!projectId && <div className="ad-empty"><b>Choose a project</b>Reports are managed one project at a time.</div>}

      {projectId && project.data && (
        <section className="ad-card" style={{ marginBottom: 18 }} aria-label="Project progress">
          <div className="ad-card-h"><h2>{project.data.projectName}</h2><span className="ad-hint">Overall progress</span></div>
          <ProgressMeter value={project.data.progressPercentage} />
        </section>
      )}

      {projectId && list.status === 'loading' && <Skeleton rows={5} tall />}
      {projectId && list.status === 'error' && <ErrorState error={list.error} onRetry={list.reload} />}
      {projectId && list.status === 'success' && (list.data?.length ?? 0) === 0 && <div className="ad-empty"><b>No reports yet</b>Write the first daily report for this project.</div>}
      {projectId && list.status === 'success' && (list.data?.length ?? 0) > 0 && reports.length === 0 && <div className="ad-empty"><b>No reports in this date range</b>Change or clear the dates.</div>}

      {reports.length > 0 && (
        <div className="ad-split">
          <ul className="ad-pick" aria-label="Reports" style={{ listStyle: 'none', padding: 0 }}>
            {reports.map((r) => (
              <li key={r.id}>
                <button aria-pressed={r.reportDate === open} onClick={() => setSelected(r.reportDate)}>
                  <b>Report No. {r.number}</b>
                  <span className="ad-sub">{shortDate(r.reportDate)}</span>
                </button>
              </li>
            ))}
          </ul>
          <div>
            {detail.status === 'loading' && <Skeleton rows={8} />}
            {detail.status === 'error' && <ErrorState error={detail.error} onRetry={detail.reload} />}
            {detail.data && (
              <>
                <div className="ad-actions" style={{ marginBottom: 12 }}>
                  <button className="ad-btn ghost" onClick={() => setForm('edit')}>Edit this report</button>
                </div>
                <ReportView r={detail.data} />
              </>
            )}
          </div>
        </div>
      )}

      {form && projectId && (
        <ReportFormModal
          projectId={projectId}
          report={form === 'edit' ? (detail.data ?? undefined) : undefined}
          defaultProgress={project.data?.progressPercentage ?? 0}
          onClose={() => setForm(null)}
          onSaved={(r) => {
            setForm(null);
            toast.success(`Report No. ${r.number} saved.`);
            setSelected(r.reportDate);
            list.reload();
            detail.reload();
            project.reload();
          }}
        />
      )}

      {project.data && (
        <div className="ad-onb-nav">
          <Link className="ad-btn ghost" to={`/admin/onboarding/${project.data.customerId}`}>
            <Icon name="left" /> Back
          </Link>
          <Link className="ad-btn" to={`/admin/onboarding/${project.data.customerId}`}>
            Continue <Icon name="right" />
          </Link>
        </div>
      )}
    </>
  );
}
