import type { ReactNode } from 'react';
import { friendlyMessage } from '../api/errors';

export type IconName =
  | 'home' | 'cctv' | 'camera' | 'report' | 'shield' | 'eye' | 'cal' | 'award' | 'chat' | 'phone' | 'check'
  | 'arrow' | 'x' | 'left' | 'right' | 'max' | 'clock' | 'pin' | 'user' | 'building' | 'ruler' | 'users';

export function Icon({ name, style }: { name: IconName; style?: React.CSSProperties }) {
  return (
    <svg className="i" style={style} aria-hidden="true">
      <use href={`#i-${name}`} />
    </svg>
  );
}

/** Navy chevron section label with the green edge (pamphlet style). */
export function Tag({ children, full, id }: { children: ReactNode; full?: boolean; id?: string }) {
  return (
    <div className={full ? 'tag full' : 'tag'} id={id}>
      {children}
    </div>
  );
}

/** Light blue kicker + heavy title + lead, used at the top of every inner screen. */
export function PageTitle({ title, lead }: { title: string; lead: string }) {
  return (
    <>
      <div className="kick">LIVE VIEW</div>
      <h1 className="h1">{title}</h1>
      <p className="lead">{lead}</p>
    </>
  );
}

export function CheckItem({ children, variant = 'done' }: { children: ReactNode; variant?: 'done' | 'next' | 'pending' }) {
  const cls = variant === 'done' ? 'c' : `c ${variant}`;
  return (
    <div className="ck">
      <span className={cls} aria-hidden="true">
        <Icon name={variant === 'next' ? 'arrow' : 'check'} />
      </span>
      <span>
        {variant === 'pending' && <span className="sr-only">Not yet done: </span>}
        {children}
      </span>
    </div>
  );
}

export function ProgressBar({ label, value }: { label: string; value: number }) {
  const v = Math.max(0, Math.min(100, Math.round(value)));
  return (
    <div className="prog">
      <div className="row">
        {label}
        <span>{v}%</span>
      </div>
      <div className="pb" role="progressbar" aria-label={label} aria-valuenow={v} aria-valuemin={0} aria-valuemax={100}>
        <i style={{ width: `${v}%` }} />
      </div>
    </div>
  );
}

export function Loading({ label = 'Loading…' }: { label?: string }) {
  return (
    <div className="loading" role="status">
      <span className="spin" aria-hidden="true" />
      {label}
    </div>
  );
}

export function PageLoading() {
  return (
    <div className="page-loading">
      <Loading />
    </div>
  );
}

export function EmptyState({ icon = 'clock', title, children }: { icon?: IconName; title: string; children?: ReactNode }) {
  return (
    <div className="state">
      <span className="ic muted">
        <Icon name={icon} />
      </span>
      <div>
        <b>{title}</b>
        {children && <p>{children}</p>}
      </div>
    </div>
  );
}

export function ErrorState({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  return (
    <div className="state err" role="alert">
      <span className="ic">
        <Icon name="x" />
      </span>
      <div>
        <b>Couldn’t load this information</b>
        <p>{friendlyMessage(error)}</p>
        {onRetry && (
          <button className="btn ghost" onClick={onRetry}>
            Try again
          </button>
        )}
      </div>
    </div>
  );
}
