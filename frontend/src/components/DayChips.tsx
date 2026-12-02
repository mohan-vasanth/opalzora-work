import { dayLabel, formatDate } from '../lib/time';

export const ALL = 'all';

/** Date chips (TODAY / 02 / DEC) from the approved design. `dates` are YYYY-MM-DD, newest first. */
export function DayChips({
  dates,
  selected,
  onSelect,
  tz,
  label,
  allowAll,
}: {
  dates: string[];
  selected: string;
  onSelect(date: string): void;
  tz: string;
  label: string;
  allowAll?: boolean;
}) {
  return (
    <div className="chips" role="group" aria-label={label}>
      {dates.map((d) => (
        <button key={d} className="chip" aria-pressed={selected === d} onClick={() => onSelect(d)} aria-label={formatDate(d, { day: 'numeric', month: 'long', year: 'numeric' })}>
          <span>{dayLabel(d, tz)}</span>
          <b>{formatDate(d, { day: '2-digit' })}</b>
          <span>{formatDate(d, { month: 'short' })}</span>
        </button>
      ))}
      {allowAll && (
        <button className="chip" aria-pressed={selected === ALL} onClick={() => onSelect(ALL)} aria-label="All dates">
          <span>Every</span>
          <b>All</b>
          <span>dates</span>
        </button>
      )}
    </div>
  );
}
