import { useState } from 'react';
import type { Inspection, InspectionStage } from '../api/types';
import { useApi } from '../app/ApiContext';
import { useCurrentProject } from '../app/ProjectContext';
import { Lightbox, PhotoCard } from '../components/Photos';
import { CheckItem, EmptyState, ErrorState, Icon, Loading, PageTitle } from '../components/ui';
import { INSPECTION_LABELS, INSPECTION_WHEN, longDate, shortDate } from '../lib/time';
import { useAsync } from '../lib/useAsync';

const ORDER: InspectionStage[] = ['FOUNDATION', 'REINFORCEMENT', 'CONCRETE_WORK', 'MASONRY', 'PLUMBING', 'ELECTRICAL'];

export function InspectionsPage() {
  const api = useApi();
  const project = useCurrentProject();
  const q = useAsync(() => api.listInspections(project.id), [api, project.id]);

  return (
    <section className="wrap" data-view="inspections">
      <PageTitle title="Stage-wise Quality Inspections" lead="Updates and photographs of quality inspections at every major construction stage." />
      {q.status === 'loading' && <Loading label="Loading inspections…" />}
      {q.status === 'error' && <ErrorState error={q.error} onRetry={q.reload} />}
      {q.status === 'success' && q.data && q.data.length === 0 && (
        <EmptyState icon="shield" title="No inspections scheduled yet">
          Stage-wise quality inspections will appear here as construction progresses.
        </EmptyState>
      )}
      {q.status === 'success' && q.data && q.data.length > 0 && <InspectionList items={q.data} />}
    </section>
  );
}

function InspectionList({ items }: { items: Inspection[] }) {
  const sorted = [...items].sort((a, b) => ORDER.indexOf(a.stage) - ORDER.indexOf(b.stage));
  const latest = [...sorted]
    .filter((x) => x.status !== 'UPCOMING')
    .sort((a, b) => (b.inspectionDate ?? '').localeCompare(a.inspectionDate ?? ''))[0];
  const [openId, setOpenId] = useState<string | null>(latest?.id ?? null);
  const [viewer, setViewer] = useState<{ insp: Inspection; index: number } | null>(null);

  const count = (s: Inspection['status']) => sorted.filter((x) => x.status === s).length;
  const summary = [
    { icon: 'shield', n: count('COMPLETED'), label: 'Completed' },
    { icon: 'clock', n: count('IN_PROGRESS'), label: 'In progress' },
    { icon: 'cal', n: count('UPCOMING'), label: 'Upcoming' },
  ] as const;

  return (
    <>
      <div className="sum">
        {summary.map((s) => (
          <div className="card" key={s.label}>
            <span className="ic">
              <Icon name={s.icon} />
            </span>
            <div>
              <b>{s.n}</b>
              <span>{s.label}</span>
            </div>
          </div>
        ))}
      </div>

      <div className="acc">
        {sorted.map((x) => {
          const canOpen = x.status !== 'UPCOMING';
          const open = canOpen && openId === x.id;
          const bodyId = `insp-${x.id}`;
          const sub =
            x.status === 'COMPLETED' && x.inspectionDate
              ? `Inspected on ${shortDate(x.inspectionDate)}${x.inspectedBy ? ` · ${x.inspectedBy}` : ''}`
              : x.status === 'IN_PROGRESS'
                ? `In progress${x.inspectionDate ? ` · last update ${shortDate(x.inspectionDate)}` : ''}`
                : INSPECTION_WHEN[x.stage];
          return (
            <div className={`acc-i ${open ? 'open' : ''}`} key={x.id}>
              <button
                className="acc-h"
                aria-expanded={canOpen ? open : undefined}
                aria-controls={canOpen ? bodyId : undefined}
                disabled={!canOpen}
                onClick={() => setOpenId(open ? null : x.id)}
              >
                <span className={`ic ${x.status === 'COMPLETED' ? 'done' : x.status === 'IN_PROGRESS' ? 'prog' : 'up'}`}>
                  <Icon name={x.status === 'COMPLETED' ? 'check' : 'clock'} />
                </span>
                <span className="nm">
                  <b>{INSPECTION_LABELS[x.stage]}</b>
                  <span>{sub}</span>
                </span>
                <span className={`pill-s ${x.status === 'COMPLETED' ? 'ok' : x.status === 'IN_PROGRESS' ? 'prog' : 'up'}`}>
                  {x.status === 'COMPLETED' ? 'Completed' : x.status === 'IN_PROGRESS' ? 'In progress' : 'Upcoming'}
                </span>
                {canOpen && (
                  <span className="chev">
                    <Icon name="right" />
                  </span>
                )}
              </button>
              {open && (
                <div className="acc-b" id={bodyId}>
                  <div>
                    {x.checklist.length ? (
                      x.checklist.map((c) => (
                        <CheckItem key={c.id} variant={c.isCompleted ? 'done' : 'pending'}>
                          {c.item}
                          {c.remarks ? ` — ${c.remarks}` : ''}
                        </CheckItem>
                      ))
                    ) : (
                      <p className="lead">Checklist will be shared after the inspection.</p>
                    )}
                  </div>
                  <div className="ph2">
                    {x.photos.map((ph, i) => (
                      <PhotoCard key={ph.id} url={ph.url} caption={ph.caption ?? INSPECTION_LABELS[x.stage]} onOpen={() => setViewer({ insp: x, index: i })} />
                    ))}
                  </div>
                  {x.remarks && (
                    <div className="rm">
                      <b>Remarks:</b> {x.remarks}
                    </div>
                  )}
                </div>
              )}
            </div>
          );
        })}
      </div>

      {viewer && (
        <Lightbox
          items={viewer.insp.photos.map((ph) => ({
            url: ph.url,
            caption: ph.caption ?? INSPECTION_LABELS[viewer.insp.stage],
            sub: [INSPECTION_LABELS[viewer.insp.stage], viewer.insp.inspectionDate ? longDate(viewer.insp.inspectionDate) : null].filter(Boolean).join(' · '),
          }))}
          index={viewer.index}
          onIndex={(i) => setViewer({ insp: viewer.insp, index: i })}
          onClose={() => setViewer(null)}
        />
      )}
    </>
  );
}
