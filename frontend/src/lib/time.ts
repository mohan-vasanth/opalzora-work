import type { ViewingHours } from '../api/types';

const LOCALE = 'en-IN';

/** Parses a calendar date (YYYY-MM-DD) as UTC noon so formatting never shifts the day. */
function calendar(isoDate: string): Date {
  const [y, m, d] = isoDate.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d, 12));
}

/** Formats a calendar date, e.g. formatDate('2026-12-02', { day: 'numeric', month: 'short' }) → "2 Dec". */
export function formatDate(isoDate: string, opts: Intl.DateTimeFormatOptions): string {
  return new Intl.DateTimeFormat(LOCALE, { ...opts, timeZone: 'UTC' }).format(calendar(isoDate));
}

export const longDate = (isoDate: string) =>
  formatDate(isoDate, { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
export const shortDate = (isoDate: string) => formatDate(isoDate, { day: 'numeric', month: 'short', year: 'numeric' });

/** "09:00" → "9:00 AM". */
export function formatClock(hhmm: string): string {
  const [h, m] = hhmm.split(':').map(Number);
  const suffix = h < 12 ? 'AM' : 'PM';
  return `${((h + 11) % 12) + 1}:${String(m).padStart(2, '0')} ${suffix}`;
}

export const formatHours = (h: ViewingHours) => `${formatClock(h.start)} – ${formatClock(h.end)}`;

/** Wall-clock parts of `at` in time zone `tz`. */
function partsIn(tz: string, at: Date) {
  const parts = new Intl.DateTimeFormat('en-GB', {
    timeZone: tz,
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
    hourCycle: 'h23',
  }).formatToParts(at);
  const get = (t: string) => parts.find((p) => p.type === t)?.value ?? '00';
  return { date: `${get('year')}-${get('month')}-${get('day')}`, minutes: Number(get('hour')) * 60 + Number(get('minute')) };
}

/** Today's calendar date in the project's time zone. */
export const todayIn = (tz: string, at = new Date()) => partsIn(tz, at).date;

/**
 * Display helper only. The backend is the authority on viewing hours (Phase 3/6);
 * the demo fixture uses this to imitate that rule.
 */
export function isWithinViewingHours(h: ViewingHours, at: Date): boolean {
  const toMin = (s: string) => {
    const [hh, mm] = s.split(':').map(Number);
    return hh * 60 + mm;
  };
  const now = partsIn(h.timezone, at).minutes;
  return now >= toMin(h.start) && now < toMin(h.end);
}

/** "Today" / "Yesterday" / short weekday, relative to today in the project's time zone. */
export function dayLabel(isoDate: string, tz: string, at = new Date()): string {
  const today = todayIn(tz, at);
  const diff = Math.round((calendar(today).getTime() - calendar(isoDate).getTime()) / 86_400_000);
  if (diff === 0) return 'Today';
  if (diff === 1) return 'Yesterday';
  return formatDate(isoDate, { weekday: 'short' });
}

/** Running stamp for the camera frame, in the project's time zone, e.g. "02 Dec 2026 · 03:51:37 pm". */
export function stamp(tz: string, at = new Date()): string {
  const date = new Intl.DateTimeFormat(LOCALE, { timeZone: tz, day: '2-digit', month: 'short', year: 'numeric' }).format(at);
  const time = new Intl.DateTimeFormat(LOCALE, { timeZone: tz, hour: '2-digit', minute: '2-digit', second: '2-digit' }).format(at);
  return `${date} · ${time}`;
}

export const INSPECTION_LABELS: Record<string, string> = {
  FOUNDATION: 'Foundation inspection',
  REINFORCEMENT: 'Reinforcement inspection',
  CONCRETE_WORK: 'Concrete work inspection',
  MASONRY: 'Masonry inspection',
  PLUMBING: 'Plumbing inspection',
  ELECTRICAL: 'Electrical inspection',
};

export const INSPECTION_WHEN: Record<string, string> = {
  FOUNDATION: 'At the foundation stage',
  REINFORCEMENT: 'At the reinforcement stage',
  CONCRETE_WORK: 'At the concrete work stage',
  MASONRY: 'At the masonry stage',
  PLUMBING: 'At the plumbing stage',
  ELECTRICAL: 'At the electrical stage',
};
