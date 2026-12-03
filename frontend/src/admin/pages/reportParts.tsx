import { useState, type FormEvent } from 'react';
import { isApiError } from '../../api/errors';
import { Icon } from '../../components/ui';
import { todayIn } from '../../lib/time';
import { useAdminApi } from '../adminApi';
import { Field, formError } from '../ui/Controls';
import { ManpowerEditor, MaterialsEditor, StringListEditor, type ManpowerRow, type MaterialRow } from '../ui/Editors';
import { Modal } from '../ui/Modal';
import type { Report, ReportInput } from '../types';

/** Create or edit a daily report. The date is chosen when creating and cannot be changed afterwards. */
export function ReportFormModal({
  projectId,
  report,
  defaultProgress,
  onClose,
  onSaved,
}: {
  projectId: string;
  report?: Report;
  defaultProgress: number;
  onClose(): void;
  onSaved(r: Report): void;
}) {
  const api = useAdminApi();
  const [date, setDate] = useState(report?.reportDate ?? todayIn('Asia/Kolkata'));
  const [work, setWork] = useState<string[]>(report?.workCompleted.length ? report.workCompleted : ['']);
  const [manpower, setManpower] = useState<ManpowerRow[]>(report?.manpower.map((m) => ({ role: m.role, headcount: String(m.headcount) })) ?? []);
  const [materials, setMaterials] = useState<MaterialRow[]>(report?.materials.map((m) => ({ material: m.material, quantity: String(m.quantity), unit: m.unit })) ?? []);
  const [summary, setSummary] = useState(report?.siteProgressSummary ?? '');
  const [progress, setProgress] = useState(String(report?.progressPercentage ?? defaultProgress));
  const [plan, setPlan] = useState<string[]>(report?.nextDayPlan.length ? report.nextDayPlan : ['']);
  const [remarks, setRemarks] = useState(report?.remarks ?? '');
  const [busy, setBusy] = useState(false);
  const [fields, setFields] = useState<Record<string, string>>({});
  const [general, setGeneral] = useState<string | null>(null);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    const local: Record<string, string> = {};
    const workItems = work.map((w) => w.trim()).filter(Boolean);
    if (!report && !date) local.reportDate = 'Choose the report date.';
    if (workItems.length === 0) local.workCompleted = 'Add at least one item of work completed.';
    const pr = Number(progress);
    if (progress === '' || !Number.isInteger(pr) || pr < 0 || pr > 100) local.progressPercentage = 'Use 0 to 100.';

    const mp = manpower.filter((m) => m.role.trim() || m.headcount.trim());
    for (const m of mp) {
      const n = Number(m.headcount);
      if (!m.role.trim() || m.headcount.trim() === '' || !Number.isInteger(n) || n < 0 || n > 500) local.manpower = 'Each role needs a name and a head count from 0 to 500.';
    }
    const mt = materials.filter((m) => m.material.trim() || m.quantity.trim() || m.unit.trim());
    for (const m of mt) {
      const q = Number(m.quantity);
      if (!m.material.trim() || !m.unit.trim() || m.quantity.trim() === '' || !Number.isFinite(q) || q < 0) local.materials = 'Each material needs a name, a quantity of 0 or more, and a unit.';
    }
    setFields(local);
    setGeneral(null);
    if (Object.keys(local).length) return;

    const body: ReportInput = {
      reportDate: report ? undefined : date,
      workCompleted: workItems,
      manpower: mp.map((m) => ({ role: m.role.trim(), headcount: Number(m.headcount) })),
      materials: mt.map((m) => ({ material: m.material.trim(), quantity: Number(m.quantity), unit: m.unit.trim() })),
      siteProgressSummary: summary.trim() || null,
      progressPercentage: pr,
      nextDayPlan: plan.map((p) => p.trim()).filter(Boolean),
      remarks: remarks.trim() || null,
    };
    setBusy(true);
    try {
      onSaved(report ? await api.updateReport(report.id, body) : await api.createReport(projectId, body));
    } catch (err) {
      if (isApiError(err, 'CONFLICT')) {
        setFields({ reportDate: 'A report for this date already exists. Open it from the list and edit it instead.' });
      } else {
        const f = formError(err);
        setFields(f.fields);
        setGeneral(f.general);
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <Modal
      title={report ? `Edit report No. ${report.number}` : 'New daily report'}
      wide
      onClose={onClose}
      footer={
        <>
          <button type="button" className="ad-btn ghost" onClick={onClose}>Cancel</button>
          <button type="submit" form="report-form" className="ad-btn" disabled={busy}>{busy ? 'Saving…' : report ? 'Save changes' : 'Create report'}</button>
        </>
      }
    >
      <form id="report-form" className="ad-form" onSubmit={submit} noValidate>
        {general && <div className="alert bad full" role="alert"><Icon name="x" /><span>{general}</span></div>}
        <Field label="Report date" error={fields.reportDate} hint={report ? 'The date cannot be changed.' : undefined}>
          {(p) => <input className="ad-in" {...p} type="date" value={date} disabled={!!report} onChange={(e) => setDate(e.target.value)} />}
        </Field>
        <Field label="Overall project progress %" error={fields.progressPercentage} hint="Saving the latest report updates the project's progress.">
          {(p) => <input className="ad-in" {...p} inputMode="numeric" value={progress} onChange={(e) => setProgress(e.target.value)} />}
        </Field>
        <StringListEditor label="Work completed during the day" items={work} onChange={setWork} placeholder="What was done" error={fields.workCompleted} />
        <ManpowerEditor rows={manpower} onChange={setManpower} error={fields.manpower} />
        <MaterialsEditor rows={materials} onChange={setMaterials} error={fields.materials} />
        <Field label="Construction activities & site progress" error={fields.siteProgressSummary} className="full">
          {(p) => <textarea className="ad-in" {...p} value={summary} maxLength={1000} onChange={(e) => setSummary(e.target.value)} />}
        </Field>
        <StringListEditor label="Planned activities for the next day" items={plan} onChange={setPlan} placeholder="Planned activity" error={fields.nextDayPlan} />
        <Field label="Additional remarks (optional)" error={fields.remarks} className="full">
          {(p) => <textarea className="ad-in" {...p} value={remarks} maxLength={2000} onChange={(e) => setRemarks(e.target.value)} />}
        </Field>
      </form>
    </Modal>
  );
}
