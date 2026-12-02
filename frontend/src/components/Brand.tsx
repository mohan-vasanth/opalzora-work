import type { ContactInfo, Stage } from '../api/types';
import { Icon } from './ui';

/** Gold headline badge from the brochure: "Your Home. Your Eyes. Your Peace of Mind." */
export function GoldBadge() {
  return (
    <div className="gold">
      <div className="md">
        <Icon name="eye" style={{ strokeWidth: 2.2 }} />
      </div>
      <b>Your Home. Your Eyes.</b>
      <b>Your Peace of Mind.</b>
    </div>
  );
}

export function TitleBlock({ tag }: { tag: string }) {
  return (
    <>
      <div className="phase">
        <div className="tag">{tag}</div>
        <div className="ln" />
      </div>
      <div className="ttl">
        <div className="l">OPALZORA</div>
        <div className="b">LIVE VIEW</div>
      </div>
    </>
  );
}

/** The four commitments from the approved brochure (company copy, not project data). */
export function CommitmentStrip() {
  const items = [
    { icon: 'eye', t: 'Transparency', s: 'At every stage' },
    { icon: 'cal', t: 'Regular updates', s: 'Construction progress updates' },
    { icon: 'award', t: 'Quality focus', s: 'Quality-focused execution' },
    { icon: 'chat', t: 'Confidence', s: 'Better communication and customer confidence' },
  ] as const;
  return (
    <div className="strip">
      {items.map((x) => (
        <div key={x.t}>
          <span className="ic">
            <Icon name={x.icon} />
          </span>
          <p>
            <b>{x.t}</b>
            <span>{x.s}</span>
          </p>
        </div>
      ))}
    </div>
  );
}

export function ClosingBanner({ contact }: { contact: ContactInfo }) {
  return (
    <div className="closing">
      <div className="tx">
        <div className="l1">We don’t just build your home.</div>
        <div className="l2">We keep you connected throughout its construction journey.</div>
        <div className="gl" />
        <div className="ph">
          <span className="ic">
            <Icon name="phone" />
          </span>
          <div>
            <i>CALL TO DISCUSS YOUR PROJECT</i>
            <b>{contact.phone}</b>
          </div>
        </div>
        <div className="ad">{contact.address}</div>
      </div>
      <div className="im" />
    </div>
  );
}

/** Construction stage tracker; works for any number of stages (approved layout showed five). */
export function StageTracker({ stages }: { stages: Stage[] }) {
  const sorted = [...stages].sort((a, b) => a.position - b.position);
  const n = sorted.length;
  const active = sorted.findIndex((s) => s.status === 'IN_PROGRESS');
  const done = sorted.filter((s) => s.status === 'COMPLETED').length;
  const reached = active >= 0 ? active : Math.max(0, done - 1);
  const edge = 50 / n;
  const width = n > 1 ? (reached / (n - 1)) * (100 - 2 * edge) : 0;
  const label = { COMPLETED: 'Completed', IN_PROGRESS: 'In progress', UPCOMING: 'Upcoming' } as const;

  return (
    <div
      className="stages"
      role="list"
      aria-label="Construction stages"
      style={{ gridTemplateColumns: `repeat(${n},minmax(0,1fr))`, ['--edge' as string]: `${edge}%` }}
    >
      <div className="bar" style={{ width: `${width}%` }} aria-hidden="true" />
      {sorted.map((s, i) => (
        <div
          key={s.id}
          role="listitem"
          className={`st ${s.status === 'COMPLETED' ? 'done' : s.status === 'IN_PROGRESS' ? 'now' : ''}`}
          aria-current={s.status === 'IN_PROGRESS' ? 'step' : undefined}
        >
          <div className="dot" aria-hidden="true">{s.status === 'COMPLETED' ? <Icon name="check" /> : i + 1}</div>
          <b>{s.name}</b>
          <span>{label[s.status]}</span>
        </div>
      ))}
    </div>
  );
}
