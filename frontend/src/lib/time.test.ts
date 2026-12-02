import { describe, expect, it } from 'vitest';
import { dayLabel, formatClock, formatDate, isWithinViewingHours, longDate, todayIn } from './time';

const IST = { start: '09:00', end: '17:00', timezone: 'Asia/Kolkata' };

describe('calendar dates', () => {
  it('formats YYYY-MM-DD without shifting the day in any viewer time zone', () => {
    expect(formatDate('2026-12-02', { day: '2-digit', month: 'short' })).toBe('02 Dec');
    expect(longDate('2026-01-01')).toBe('Thursday, 1 January 2026');
  });

  it('labels today and yesterday relative to the project time zone', () => {
    // 20:00 UTC on 1 Dec is already 2 Dec in India.
    const at = new Date('2026-12-01T20:00:00Z');
    expect(todayIn('Asia/Kolkata', at)).toBe('2026-12-02');
    expect(dayLabel('2026-12-02', 'Asia/Kolkata', at)).toBe('Today');
    expect(dayLabel('2026-12-01', 'Asia/Kolkata', at)).toBe('Yesterday');
    expect(dayLabel('2026-11-29', 'Asia/Kolkata', at)).toBe('Sun');
  });
});

describe('clock formatting', () => {
  it('turns 24-hour times into 12-hour labels', () => {
    expect(formatClock('09:00')).toBe('9:00 AM');
    expect(formatClock('17:00')).toBe('5:00 PM');
    expect(formatClock('12:30')).toBe('12:30 PM');
    expect(formatClock('00:05')).toBe('12:05 AM');
  });
});

describe('viewing hours (evaluated in the project time zone)', () => {
  it('is closed one minute before opening (08:59 IST)', () => {
    expect(isWithinViewingHours(IST, new Date('2026-12-02T03:29:00Z'))).toBe(false);
  });
  it('opens exactly at 09:00 IST', () => {
    expect(isWithinViewingHours(IST, new Date('2026-12-02T03:30:00Z'))).toBe(true);
  });
  it('is open at 16:59 IST', () => {
    expect(isWithinViewingHours(IST, new Date('2026-12-02T11:29:00Z'))).toBe(true);
  });
  it('closes exactly at 17:00 IST', () => {
    expect(isWithinViewingHours(IST, new Date('2026-12-02T11:30:00Z'))).toBe(false);
  });
  it('is closed at night', () => {
    expect(isWithinViewingHours(IST, new Date('2026-12-02T16:00:00Z'))).toBe(false);
  });
});
