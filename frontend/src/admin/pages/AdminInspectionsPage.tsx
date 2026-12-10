import { useState, type FormEvent } from 'react';
import { Link, useSearchParams } from 'react-router-dom';
import { friendlyMessage, isApiError } from '../../api/errors';
import { ErrorState, Icon } from '../../components/ui';
import { INSPECTION_LABELS, shortDate } from '../../lib/time';
import { useAsync } from '../../lib/useAsync';
import { PageHeader } from '../AdminLayout';
import { useAdminApi } from '../adminApi';
import { Field, ProjectSelect, Skeleton, StatusBadge, formError, humanize } from '../ui/Controls';
import { useConfirm, useToast } from '../ui/Feedback';
import { PhotoUploader } from '../ui/PhotoUploader';
import { INSPECTION_STAGES, STAGE_STATUSES, type AuditRow, type Inspection, type StageStatus } from '../types';
import { formatWhen } from './DashboardPage';

/** Short, readable line for one audit entry about an inspection. */
export function describeInspectionChange(r: AuditRow): string {
  const d = r.details;
  switch (r.action) {
    case 'INSPECTION_UPDATED':
      return `Status ${humanize(String(d.from ?? '?'))} → ${humanize(String(d.to ?? '?'))}`;
    case 'INSPECTION_CREATED':
      return 'Inspection created';
    case 'CHECKLIST_CHANGED':
      return `Checklist item ${String(d.change ?? 'changed')}`;
    case 'INSPECTION_PHOTO_UPLOADED':
      return 'Photo uploaded';
    case 'INSPECTION_PHOTO_DELETED':
      return 'Photo deleted';
    default:
      return humanize(r.action);
  }
}

function Editor({ insp, onSaved }: { insp: Inspection; onSaved(): void }) {
  const api = useAdminApi();
  const toast = useToast();
  const [status, setStatus] = useState<StageStatus>(insp.status);
  const [date, setDate] = useState(insp.inspectionDate ?? '');
  const [who, setWho] = useState(insp.inspectedBy ?? '');
  const [notes, setNotes] = useState(insp.remarks ?? '');
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (status === 'COMPLETED' && !date) local.inspectionDate = 'Record the inspection date to mark it completed.';
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;
    setBusy(true);
    try {
      await api.updateInspection(insp.id, { status, inspectionDate: date || null, inspectedBy: who.trim() || null, remarks: notes.trim() || null });
      toast.success('Inspection saved.');
      onSaved();
    } catch (err) {
      const f = formError(err);
      setFields(f.fields);
      setGeneral(f.general);
    } finally {
      setBusy(false);
    }
  };

  return (
    <form className="ad-form" onSubmit={submit} noValidate aria-label="Update inspection">
      {general && <div className="alert bad full" role="alert"><Icon name="x" /><span>{general}</span></div>}
      <Field label="Status" error={fields.status}>
        {(p) => (
          <select className="ad-in" {...p} value={status} onChange={(e) => setStatus(e.target.value as StageStatus)}>
            {STAGE_STATUSES.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
          </select>
        )}
      </Field>
      <Field label="Inspection date" error={fields.inspectionDate}>
        {(p) => <input className="ad-in" {...p} type="date" value={date} onChange={(e) => setDate(e.target.value)} />}
      </Field>
      <Field label="Inspected by" error={fields.inspectedBy} className="full">
        {(p) => <input className="ad-in" {...p} value={who} maxLength={120} onChange={(e) => setWho(e.target.value)} placeholder="Site engineer" />}
      </Field>
      <Field label="Inspection notes" error={fields.remarks} className="full">
        {(p) => <textarea className="ad-in" {...p} value={notes} maxLength={2000} onChange={(e) => setNotes(e.target.value)} />}
      </Field>
      <div className="full"><button className="ad-btn" type="submit" disabled={busy}>{busy ? 'Saving…' : 'Save inspection'}</button></div>
    </form>
  );
}

function Checklist({ insp, onChanged }: { insp: Inspection; onChanged(): void }) {
  const api = useAdminApi();
  const toast = useToast();
  const [text, setText] = useState('');
  const [busy, setBusy] = useState(false);

  const run = async (fn: () => Promise<unknown>) => {
    setBusy(true);
    try {
      await fn();
      onChanged();
    } catch (e) {
      toast.error(friendlyMessage(e));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div>
      {insp.checklist.length === 0 && <p className="ad-hint" style={{ marginBottom: 8 }}>No checklist items yet.</p>}
      <ul className="ad-list">
        {insp.checklist.map((c) => (
          <li key={c.id}>
            <label className="ad-check grow">
              <input type="checkbox" checked={c.isCompleted} disabled={busy}
                onChange={() => void run(() => api.updateChecklistItem(c.id, { item: c.item, isCompleted: !c.isCompleted, remarks: c.remarks }))} />
              <span style={{ textDecoration: c.isCompleted ? 'line-through' : 'none' }}>{c.item}</span>
            </label>
            <button className="ad-icon-btn" aria-label={`Remove checklist item: ${c.item}`} disabled={busy} onClick={() => void run(() => api.deleteChecklistItem(c.id))}><Icon name="x" /></button>
          </li>
        ))}
      </ul>
      <form
        className="ad-rowf"
        style={{ marginTop: 10 }}
        onSubmit={(e) => {
          e.preventDefault();
          const value = text.trim();
          if (!value) return;
          setText(''); // clear at once so nothing typed while saving is lost; put it back if saving fails
          void run(async () => {
            try {
              await api.addChecklistItem(insp.id, { item: value, isCompleted: false, remarks: null });
            } catch (err) {
              setText(value);
              throw err;
            }
          });
        }}
      >
        <input className="ad-in" aria-label="New checklist item" placeholder="Add a checklist item" maxLength={200} value={text} onChange={(e) => setText(e.target.value)} />
        <button className="ad-btn ghost" type="submit" disabled={busy || !text.trim()}>Add</button>
      </form>
    </div>
  );
}

function PhotoTile({ url, caption, onDelete }: { url: string; caption: string | null; onDelete(): void }) {
  const [broken, setBroken] = useState(false);
  return (
    <li className="ad-ph" style={{ listStyle: 'none' }}>
      {broken ? <div className="gone" role="status"><span>This link has expired. Reload the page.</span></div> : <img src={url} alt={caption ?? 'Inspection photo'} loading="lazy" onError={() => setBroken(true)} />}
      <button className="del" aria-label={`Delete inspection photo${caption ? `: ${caption}` : ''}`} onClick={onDelete}><Icon name="x" /></button>
      {caption && <div className="cap">{caption}</div>}
    </li>
  );
}

export function AdminInspectionsPage() {
  const api = useAdminApi();
  const toast = useToast();
  const confirm = useConfirm();
  const [params, setParams] = useSearchParams();
  const projectId = params.get('project') ?? '';
  const [statusFilter, setStatusFilter] = useState<StageStatus | ''>('');
  const [selected, setSelected] = useState('');
  const [busy, setBusy] = useState(false);

  const project = useAsync(() => (projectId ? api.getProject(projectId) : Promise.resolve(null)), [api, projectId], { keepPrevious: true });
  const list = useAsync(() => (projectId ? api.listInspections(projectId) : Promise.resolve([] as Inspection[])), [api, projectId], { keepPrevious: true });
  const audit = useAsync(() => (projectId ? api.listAudit({ projectId, limit: 200 }) : Promise.resolve([] as AuditRow[])), [api, projectId], { keepPrevious: true });
  const all = list.data ?? [];
  const byStage = new Map(all.map((i) => [i.stage, i]));
  const rows = INSPECTION_STAGES.map((s) => ({ stage: s, insp: byStage.get(s) })).filter((r) => !statusFilter || r.insp?.status === statusFilter);
  const current = all.find((i) => i.id === selected);

  const refresh = () => {
    list.reload();
    audit.reload();
  };

  const create = async (stage: (typeof INSPECTION_STAGES)[number]) => {
    setBusy(true);
    try {
      const created = await api.createInspection(projectId, stage);
      toast.success(`${INSPECTION_LABELS[stage]} created.`);
      setSelected(created.id);
      refresh();
    } catch (e) {
      toast.error(isApiError(e, 'CONFLICT') ? 'This inspection already exists.' : friendlyMessage(e));
    } finally {
      setBusy(false);
    }
  };

  const removePhoto = async (photoId: string) => {
    const ok = await confirm({ title: 'Delete this inspection photo?', message: 'It will be removed permanently and customers will no longer see it.', confirmLabel: 'Delete photo', danger: true });
    if (!ok) return;
    try {
      await api.deleteInspectionPhoto(photoId);
      toast.success('Photo deleted.');
      refresh();
    } catch (e) {
      toast.error(friendlyMessage(e));
    }
  };

  const history = (audit.data ?? []).filter((r) => current && r.entityId === current.id && r.entityType === 'inspection');

  return (
    <>
      <PageHeader title="Inspections" lead="Stage-wise quality inspections: status, notes, checklist and photographs." />
      <div className="ad-filters">
        <ProjectSelect value={projectId} onChange={(id) => { setParams(id ? { project: id } : {}, { replace: true }); setSelected(''); }} />
        <Field label="Status">
          {(p) => (
            <select className="ad-in" {...p} value={statusFilter} onChange={(e) => setStatusFilter(e.target.value as StageStatus | '')}>
              <option value="">All statuses</option>
              {STAGE_STATUSES.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
            </select>
          )}
        </Field>
      </div>

      {!projectId && <div className="ad-empty"><b>Choose a project</b>Inspections are managed one project at a time.</div>}
      {projectId && list.status === 'loading' && <Skeleton rows={6} tall />}
      {projectId && list.status === 'error' && <ErrorState error={list.error} onRetry={list.reload} />}

      {projectId && list.status === 'success' && (
        <div className="ad-split">
          <div>
            {rows.length === 0 && <div className="ad-empty"><b>No inspections with this status</b>Choose another status.</div>}
            <ul className="ad-pick" aria-label="Inspections" style={{ listStyle: 'none', padding: 0 }}>
              {rows.map(({ stage, insp }) => (
                <li key={stage}>
                  {insp ? (
                    <button aria-pressed={insp.id === selected} onClick={() => setSelected(insp.id)}>
                      <b>{INSPECTION_LABELS[stage]}</b>
                      <span><StatusBadge status={insp.status} /></span>
                      <span className="ad-sub">{insp.inspectionDate ? `${shortDate(insp.inspectionDate)}${insp.inspectedBy ? ` · ${insp.inspectedBy}` : ''}` : 'Not inspected yet'}</span>
                    </button>
                  ) : (
                    <div className="ad-card" style={{ borderStyle: 'dashed' }}>
                      <b>{INSPECTION_LABELS[stage]}</b>
                      <span className="ad-sub">Not created for this project</span>
                      <button className="ad-btn ghost sm" style={{ marginTop: 8 }} disabled={busy} onClick={() => void create(stage)}>Create</button>
                    </div>
                  )}
                </li>
              ))}
            </ul>
          </div>

          <div>
            {!current && <div className="ad-empty"><b>Select an inspection</b>Its details, checklist, photos and history appear here.</div>}
            {current && (
              <div style={{ display: 'grid', gap: 18 }}>
                <section className="ad-card" aria-labelledby="ins-h">
                  <div className="ad-card-h"><h2 id="ins-h">{INSPECTION_LABELS[current.stage]}</h2><StatusBadge status={current.status} /></div>
                  <Editor key={current.id + current.status + (current.inspectionDate ?? '') + (current.remarks ?? '')} insp={current} onSaved={refresh} />
                </section>

                <section className="ad-card" aria-labelledby="chk-h">
                  <div className="ad-card-h"><h2 id="chk-h">Checklist</h2></div>
                  <Checklist insp={current} onChanged={refresh} />
                </section>

                <section className="ad-card" aria-labelledby="iph-h">
                  <div className="ad-card-h"><h2 id="iph-h">Photos</h2></div>
                  {current.photos.length === 0 && <p className="ad-hint" style={{ marginBottom: 10 }}>No photos yet.</p>}
                  {current.photos.length > 0 && (
                    <ul className="ad-gal" style={{ padding: 0, marginBottom: 14 }} aria-label="Inspection photos">
                      {current.photos.map((p) => <PhotoTile key={p.id + p.url} url={p.url} caption={p.caption} onDelete={() => void removePhoto(p.id)} />)}
                    </ul>
                  )}
                  <PhotoUploader label="Inspection photos" upload={(files, captions, onProgress) => api.uploadInspectionPhotos(current.id, files, captions, onProgress)} onDone={refresh} />
                </section>

                <section className="ad-card" aria-labelledby="his-h">
                  <div className="ad-card-h"><h2 id="his-h">Change history</h2></div>
                  {audit.status === 'loading' && <Skeleton rows={3} />}
                  {audit.status === 'error' && <ErrorState error={audit.error} onRetry={audit.reload} />}
                  {audit.status === 'success' && history.length === 0 && <p className="ad-hint">No recorded changes yet.</p>}
                  {history.length > 0 && (
                    <ul className="ad-history" style={{ listStyle: 'none' }} aria-label="Change history">
                      {history.map((r) => (
                        <li key={r.id}>
                          <b>{describeInspectionChange(r)}</b>
                          <span style={{ color: 'var(--muted)' }}>{formatWhen(r.createdAt)} · {r.actorRole ? humanize(r.actorRole) : 'System'}</span>
                        </li>
                      ))}
                    </ul>
                  )}
                  <p className="ad-hint" style={{ marginTop: 8 }}>History comes from the audit log. A dedicated history table needs a database change that is waiting for approval.</p>
                </section>
              </div>
            )}
          </div>
        </div>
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
