import { useEffect, useId, useState, type ReactNode } from 'react';
import { friendlyMessage, isApiError } from '../../api/errors';
import { Icon } from '../../components/ui';
import { useAsync } from '../../lib/useAsync';
import { useAdminApi } from '../adminApi';
import type { ProjectStatus } from '../types';

export function useDebounced<T>(value: T, ms = 300): T {
  const [v, setV] = useState(value);
  useEffect(() => {
    const t = window.setTimeout(() => setV(value), ms);
    return () => window.clearTimeout(t);
  }, [value, ms]);
  return v;
}

/** "ON_HOLD" → "On hold" */
export function humanize(s: string): string {
  const t = s.replace(/_/g, ' ').toLowerCase();
  return t.charAt(0).toUpperCase() + t.slice(1);
}

export function StatusBadge({ status }: { status: string }) {
  const cls: Record<string, string> = {
    PLANNED: 'plan', ACTIVE: 'active', ON_HOLD: 'hold', COMPLETED: 'done', UPCOMING: 'plan', IN_PROGRESS: 'hold',
    ACTIVE_CUSTOMER: 'active', INACTIVE_CUSTOMER: 'off',
  };
  const label = status === 'ACTIVE_CUSTOMER' ? 'Active' : status === 'INACTIVE_CUSTOMER' ? 'Inactive' : humanize(status);
  return <span className={`ad-badge ${cls[status] ?? 'plan'}`}>{label}</span>;
}

/** Label + control + error, wired for screen readers. Pass the id to the control as `id`. */
export function Field({
  label,
  error,
  hint,
  children,
  className,
}: {
  label: string;
  error?: string;
  hint?: string;
  children: (p: { id: string; 'aria-invalid': boolean; 'aria-describedby'?: string }) => ReactNode;
  className?: string;
}) {
  const id = useId();
  const msgId = `${id}-msg`;
  return (
    <div className={`ad-field ${className ?? ''}`}>
      <label htmlFor={id}>{label}</label>
      {children({ id, 'aria-invalid': !!error, 'aria-describedby': error || hint ? msgId : undefined })}
      {(error || hint) && (
        <span id={msgId} className={error ? 'ad-err' : 'ad-hint'}>
          {error ?? hint}
        </span>
      )}
    </div>
  );
}

/** Message for a failed save: field errors go beside the fields; anything else is shown once. */
export function formError(e: unknown): { fields: Record<string, string>; general: string | null } {
  if (isApiError(e) && Object.keys(e.fieldErrors).length > 0) return { fields: e.fieldErrors, general: null };
  return { fields: {}, general: friendlyMessage(e) };
}

export function Skeleton({ rows = 5, tall }: { rows?: number; tall?: boolean }) {
  return (
    <div className="ad-skel" role="status" aria-label="Loading">
      {Array.from({ length: rows }, (_, i) => (
        <div key={i} className={tall ? 'ad-skel-row tall' : 'ad-skel-row'} style={{ width: `${95 - ((i * 13) % 35)}%` }} />
      ))}
    </div>
  );
}

export function Pager({ page, size, total, onPage }: { page: number; size: number; total: number; onPage(p: number): void }) {
  const pages = Math.max(1, Math.ceil(total / size));
  if (total <= size) return <div className="ad-pager"><span>{total} {total === 1 ? 'result' : 'results'}</span></div>;
  return (
    <div className="ad-pager">
      <span>
        {page * size + 1}–{Math.min(total, (page + 1) * size)} of {total}
      </span>
      <div>
        <button className="ad-btn ghost sm" disabled={page <= 0} onClick={() => onPage(page - 1)}>
          <Icon name="left" /> Previous
        </button>
        <button className="ad-btn ghost sm" disabled={page + 1 >= pages} onClick={() => onPage(page + 1)}>
          Next <Icon name="right" />
        </button>
      </div>
    </div>
  );
}

export function ProgressMeter({ value }: { value: number }) {
  const v = Math.max(0, Math.min(100, Math.round(value)));
  return (
    <div className="ad-meter" role="progressbar" aria-valuenow={v} aria-valuemin={0} aria-valuemax={100} aria-label="Progress">
      <i style={{ width: `${v}%` }} />
      <span>{v}%</span>
    </div>
  );
}

/** Choose a project. Loads the 100 most recent projects (the API page limit). */
export function ProjectSelect({
  value,
  onChange,
  label = 'Project',
  allLabel,
}: {
  value: string;
  onChange(id: string): void;
  label?: string;
  allLabel?: string;
}) {
  const api = useAdminApi();
  const q = useAsync(() => api.listProjects({ size: 100 }), [api]);
  const items = q.data?.items ?? [];
  return (
    <Field label={label} error={q.status === 'error' ? 'Projects could not be loaded.' : undefined}>
      {(p) => (
        <select className="ad-in" {...p} value={value} onChange={(e) => onChange(e.target.value)} disabled={q.status !== 'success'}>
          <option value="">{q.status === 'loading' ? 'Loading…' : (allLabel ?? 'Choose a project')}</option>
          {items.map((pr) => (
            <option key={pr.id} value={pr.id}>
              {pr.projectName} — {pr.customerName}
            </option>
          ))}
        </select>
      )}
    </Field>
  );
}

/** Choose a customer. Loads the 100 most recent customers (the API page limit). */
export function CustomerSelect({
  value,
  onChange,
  error,
  allLabel,
  label = 'Customer',
  activeOnly,
  currentId,
}: {
  value: string;
  onChange(id: string): void;
  error?: string;
  allLabel?: string;
  label?: string;
  activeOnly?: boolean;
  currentId?: string;
}) {
  const api = useAdminApi();
  const q = useAsync(() => api.listCustomers({ size: 100 }), [api]);
  const items = (q.data?.items ?? []).filter((c) => !activeOnly || c.active || c.id === currentId);
  return (
    <Field label={label} error={error ?? (q.status === 'error' ? 'Customers could not be loaded.' : undefined)}>
      {(p) => (
        <select className="ad-in" {...p} value={value} onChange={(e) => onChange(e.target.value)} disabled={q.status !== 'success'}>
          <option value="">{q.status === 'loading' ? 'Loading…' : (allLabel ?? 'Choose a customer')}</option>
          {items.map((c) => (
            <option key={c.id} value={c.id}>
              {c.fullName} ({c.email})
            </option>
          ))}
        </select>
      )}
    </Field>
  );
}

export function StatusSelect({ value, onChange, allLabel }: { value: ProjectStatus | ''; onChange(v: ProjectStatus | ''): void; allLabel: string }) {
  return (
    <Field label="Status">
      {(p) => (
        <select className="ad-in" {...p} value={value} onChange={(e) => onChange(e.target.value as ProjectStatus | '')}>
          <option value="">{allLabel}</option>
          {(['PLANNED', 'ACTIVE', 'ON_HOLD', 'COMPLETED'] as const).map((s) => (
            <option key={s} value={s}>
              {humanize(s)}
            </option>
          ))}
        </select>
      )}
    </Field>
  );
}
