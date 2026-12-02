import { useState } from 'react';
import type { Report } from '../api/types';
import { useApi } from '../app/ApiContext';
import { useCurrentProject } from '../app/ProjectContext';
import { DayChips } from '../components/DayChips';
import { CheckItem, EmptyState, ErrorState, Icon, Loading, PageTitle, ProgressBar, Tag } from '../components/ui';
import { longDate } from '../lib/time';
import { useAsync } from '../lib/useAsync';

const qty = (n: number) => n.toLocaleString('en-IN', { maximumFractionDigits: 2 });

export function ReportsPage() {
  const api = useApi();
  const project = useCurrentProject();
  const list = useAsync(() => api.listReports(project.id), [api, project.id]);
  const stages = useAsync(() => api.getStages(project.id), [api, project.id]);
  const [picked, setPicked] = useState<string | null>(null);

  const dates = (list.data ?? []).map((r) => r.reportDate);
  const date = picked && dates.includes(picked) ? picked : (dates[0] ?? null);
  const report = useAsync(() => (date ? api.getReport(project.id, date) : Promise.resolve(null)), [api, project.id, date]);
  const stageName = stages.data?.find((s) => s.status === 'IN_PROGRESS')?.name ?? null;

  return (
    <section className="wrap" data-view="reports">
      <PageTitle title="Daily Progress Report" lead="Work completed, manpower, materials, site progress and the plan for the next day, shared every day." />
      {list.status === 'loading' && <Loading label="Loading reports…" />}
      {list.status === 'error' && <ErrorState error={list.error} onRetry={list.reload} />}
      {list.status === 'success' && dates.length === 0 && (
        <EmptyState icon="report" title="No daily reports yet">
          Daily progress reports will appear here once the Opalzora site team starts sharing them.
        </EmptyState>
      )}
      {date && (
        <>
          <div className="sec">
            <DayChips dates={dates} selected={date} onSelect={setPicked} tz={project.timezone} label="Choose a report date" />
          </div>
          {report.status === 'loading' && <Loading label="Loading report…" />}
          {report.status === 'error' && <ErrorState error={report.error} onRetry={report.reload} />}
          {report.status === 'success' && report.data && <ReportDoc r={report.data} stageName={stageName} />}
        </>
      )}
    </section>
  );
}

function ReportDoc({ r, stageName }: { r: Report; stageName: string | null }) {
  const total = r.manpower.reduce((a, m) => a + m.headcount, 0);
  return (
    <article className="doc" aria-label={`Daily progress report for ${longDate(r.reportDate)}`}>
      <div className="dh">
        <div>
          <i>DAILY PROGRESS REPORT · No. {r.number}</i>
          <b>{longDate(r.reportDate)}</b>
        </div>
        <div className="m">
          {stageName && (
            <>
              Stage: {stageName}
              <br />
            </>
          )}
          Shared by the Opalzora site team
        </div>
      </div>
      <div className="db">
        <div className="sec">
          <Tag full>Work completed during the day</Tag>
          {r.workCompleted.map((w, i) => (
            <CheckItem key={i}>{w}</CheckItem>
          ))}
        </div>

        <div className="sec">
          <Tag full>Manpower deployed</Tag>
          {r.manpower.length ? (
            <div className="men">
              {r.manpower.map((m) => (
                <div className="card" key={m.role}>
                  <b>{m.headcount}</b>
                  <span>{m.role}</span>
                </div>
              ))}
              <div className="card tot">
                <b>{total}</b>
                <span>Total on site</span>
              </div>
            </div>
          ) : (
            <p className="lead">No manpower recorded.</p>
          )}
        </div>

        <div className="sec">
          <Tag full>Materials received</Tag>
          {r.materials.length ? (
            <table className="mat">
              <thead>
                <tr>
                  <th>Material</th>
                  <th>Quantity</th>
                </tr>
              </thead>
              <tbody>
                {r.materials.map((m, i) => (
                  <tr key={i}>
                    <td>{m.material}</td>
                    <td>
                      {qty(m.quantity)} {m.unit}
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          ) : (
            <p className="lead">No materials received on this day.</p>
          )}
        </div>

        <div className="sec">
          <Tag full>Construction activities &amp; site progress</Tag>
          {r.siteProgressSummary && <p style={{ fontSize: 14 }}>{r.siteProgressSummary}</p>}
          <ProgressBar label="Overall project progress" value={r.progressPercentage} />
        </div>

        <div className="sec wide">
          <Tag full>Planned activities for the next day</Tag>
          {r.nextDayPlan.length ? r.nextDayPlan.map((w, i) => <CheckItem key={i} variant="next">{w}</CheckItem>) : <p className="lead">No plan recorded.</p>}
        </div>

        {r.remarks && (
          <div className="sec wide">
            <Tag full>Additional remarks</Tag>
            <p className="remarks">{r.remarks}</p>
          </div>
        )}

        {r.attachments.length > 0 && (
          <div className="sec wide">
            <Tag full>Attachments</Tag>
            <div className="attach">
              {r.attachments.map((a) => (
                <a key={a.id} href={a.url} target="_blank" rel="noopener noreferrer">
                  <Icon name="report" /> {a.fileName}
                </a>
              ))}
            </div>
          </div>
        )}
      </div>
    </article>
  );
}
