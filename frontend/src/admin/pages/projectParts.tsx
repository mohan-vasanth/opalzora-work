import { useState, type FormEvent } from 'react';
import { Icon } from '../../components/ui';
import { useAdminApi } from '../adminApi';
import { CustomerSelect, Field, formError, humanize } from '../ui/Controls';
import { Modal } from '../ui/Modal';
import type { AdminProject, ProjectInput, ProjectStatus } from '../types';
import { PROJECT_STATUSES } from '../types';

/** Create (no `project`) or edit a project, including assigning it to a customer. */
export function ProjectFormModal({
  project,
  initialCustomerId,
  onClose,
  onSaved,
}: {
  project?: AdminProject;
  initialCustomerId?: string;
  onClose(): void;
  onSaved(p: AdminProject): void;
}) {
  const api = useAdminApi();
  const [customerId, setCustomerId] = useState(project?.customerId ?? initialCustomerId ?? '');
  const [name, setName] = useState(project?.projectName ?? '');
  const [location, setLocation] = useState(project?.projectLocation ?? '');
  const [type, setType] = useState(project?.projectType ?? '');
  const [area, setArea] = useState(project?.builtUpAreaSqft ? String(project.builtUpAreaSqft) : '');
  const [start, setStart] = useState(project?.startDate ?? '');
  const [expected, setExpected] = useState(project?.expectedCompletionDate ?? '');
  const [status, setStatus] = useState<ProjectStatus>(project?.status ?? 'ACTIVE');
  const [progress, setProgress] = useState(String(project?.progressPercentage ?? 0));
  const [vStart, setVStart] = useState(project?.viewingHours.start ?? '09:00');
  const [vEnd, setVEnd] = useState(project?.viewingHours.end ?? '17:00');
  const [tz, setTz] = useState(project?.viewingHours.timezone ?? 'Asia/Kolkata');
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    if (!customerId) local.customerId = 'Choose the customer.';
    if (!name.trim()) local.projectName = 'Enter the project name.';
    if (!location.trim()) local.projectLocation = 'Enter the project location.';
    if (area && (!/^\d+$/.test(area) || Number(area) <= 0)) local.builtUpAreaSqft = 'Enter a positive whole number.';
    const pr = Number(progress);
    if (progress === '' || !Number.isInteger(pr) || pr < 0 || pr > 100) local.progressPercentage = 'Use 0 to 100.';
    if (start && expected && expected < start) local.expectedCompletionDate = 'The expected completion cannot be before the start date.';
    if (vEnd <= vStart) local.viewingEnd = 'The viewing end must be after the start.';
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;

    const body: ProjectInput = {
      customerId,
      projectName: name.trim(),
      projectLocation: location.trim(),
      projectType: type.trim() || null,
      builtUpAreaSqft: area ? Number(area) : null,
      startDate: start || null,
      expectedCompletionDate: expected || null,
      status,
      progressPercentage: pr,
      viewingStart: vStart,
      viewingEnd: vEnd,
      timezone: tz.trim() || 'Asia/Kolkata',
    };
    setBusy(true);
    try {
      onSaved(project ? await api.updateProject(project.id, body) : await api.createProject(body));
    } catch (err) {
      const f = formError(err);
      setFields(f.fields);
      setGeneral(f.general);
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={project ? 'Edit project' : 'New project'}
      wide
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>Cancel</button>
          <button type="submit" form="project-form" className="ad-btn" disabled={busy}>
            {busy ? 'Saving…' : project ? 'Save changes' : 'Create project'}
          </button>
        </>
      }
    >
      <form id="project-form" className="ad-form" onSubmit={submit} noValidate>
        {general && (
          <div className="alert bad full" role="alert">
            <Icon name="x" />
            <span>{general}</span>
          </div>
        )}
        <div className="full">
          <CustomerSelect value={customerId} onChange={setCustomerId} error={fields.customerId} activeOnly currentId={project?.customerId} />
        </div>
        <Field label="Project name" error={fields.projectName}>
          {(p) => <input className="ad-in" {...p} value={name} onChange={(e) => setName(e.target.value)} maxLength={150} autoComplete="off" />}
        </Field>
        <Field label="Location" error={fields.projectLocation}>
          {(p) => <input className="ad-in" {...p} value={location} onChange={(e) => setLocation(e.target.value)} maxLength={200} autoComplete="off" />}
        </Field>
        <Field label="Project type (optional)" error={fields.projectType}>
          {(p) => <input className="ad-in" {...p} value={type} onChange={(e) => setType(e.target.value)} placeholder="Residential · G+1" maxLength={80} />}
        </Field>
        <Field label="Built-up area, sq ft (optional)" error={fields.builtUpAreaSqft}>
          {(p) => <input className="ad-in" {...p} inputMode="numeric" value={area} onChange={(e) => setArea(e.target.value)} />}
        </Field>
        <Field label="Start date" error={fields.startDate}>
          {(p) => <input className="ad-in" {...p} type="date" value={start} onChange={(e) => setStart(e.target.value)} />}
        </Field>
        <Field label="Expected completion" error={fields.expectedCompletionDate}>
          {(p) => <input className="ad-in" {...p} type="date" value={expected} onChange={(e) => setExpected(e.target.value)} />}
        </Field>
        <Field label="Status" error={fields.status}>
          {(p) => (
            <select className="ad-in" {...p} value={status} onChange={(e) => setStatus(e.target.value as ProjectStatus)}>
              {PROJECT_STATUSES.map((s) => <option key={s} value={s}>{humanize(s)}</option>)}
            </select>
          )}
        </Field>
        <Field label="Overall progress %" error={fields.progressPercentage}>
          {(p) => <input className="ad-in" {...p} inputMode="numeric" value={progress} onChange={(e) => setProgress(e.target.value)} />}
        </Field>
        <Field label="Live view opens" error={fields.viewingStart}>
          {(p) => <input className="ad-in" {...p} type="time" value={vStart} onChange={(e) => setVStart(e.target.value)} />}
        </Field>
        <Field label="Live view closes" error={fields.viewingEnd}>
          {(p) => <input className="ad-in" {...p} type="time" value={vEnd} onChange={(e) => setVEnd(e.target.value)} />}
        </Field>
        <Field label="Time zone" error={fields.timezone} className="full">
          {(p) => <input className="ad-in" {...p} value={tz} onChange={(e) => setTz(e.target.value)} />}
        </Field>
        {!project && <p className="ad-hint full">The project is created with the 5 default construction stages and the 6 inspection records.</p>}
      </form>
    </Modal>
  );
}
