import { describe, expect, it } from 'vitest';

import { formatRelativeTime } from './formatRelativeTime';

const NOW = Date.parse('2026-11-27T12:00:00.000Z');

describe('formatRelativeTime', () => {
  it('formats recent timestamps as just now, minutes, hours, and days', () => {
    expect(formatRelativeTime('2026-11-27T11:59:30.000Z', NOW)).toBe('just now');
    expect(formatRelativeTime('2026-11-27T11:55:00.000Z', NOW)).toBe('5 min ago');
    expect(formatRelativeTime('2026-11-27T09:00:00.000Z', NOW)).toBe('3 h ago');
    expect(formatRelativeTime('2026-11-25T12:00:00.000Z', NOW)).toBe('2 d ago');
  });

  it('formats older timestamps as a short local date', () => {
    const value = '2026-11-10T12:00:00.000Z';
    expect(formatRelativeTime(value, NOW)).toBe(
      new Date(value).toLocaleDateString(undefined, { month: 'short', day: 'numeric' }),
    );
  });

  it('returns an empty string for null and invalid input', () => {
    expect(formatRelativeTime(null, NOW)).toBe('');
    expect(formatRelativeTime('not-a-date', NOW)).toBe('');
  });
});
