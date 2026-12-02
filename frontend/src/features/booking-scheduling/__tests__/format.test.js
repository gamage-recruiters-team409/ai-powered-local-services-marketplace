import { describe, expect, it } from 'vitest'

import {
  addDays,
  dateKeyOf,
  formatAddress,
  formatClock,
  formatDateTime,
  formatDay,
  formatDuration,
  formatMoney,
  formatTimeRange,
  hoursUntil,
  initialsOf,
  monthGrid,
  partOfDay,
} from '../utils/format'

describe('booking format helpers (Sri Lanka time)', () => {
  it('formats 24-hour times as 12-hour clock times', () => {
    expect(formatClock('09:00')).toBe('9:00 AM')
    expect(formatClock('12:30')).toBe('12:30 PM')
    expect(formatClock('00:15')).toBe('12:15 AM')
    expect(formatTimeRange('10:00', '13:00')).toBe('10:00 AM – 1:00 PM')
    expect(formatClock(null)).toBe('')
  })

  it('formats a calendar day without shifting it in any time zone', () => {
    expect(formatDay('2026-10-23')).toBe('Fri, 23 Oct 2026')
    expect(formatDay('2026-10-23', { withYear: false })).toBe('Fri, 23 Oct')
    expect(formatDay('not-a-date')).toBe('')
  })

  it('uses the Colombo day for an instant (19:00 UTC is already the next day in Sri Lanka)', () => {
    expect(dateKeyOf('2026-10-22T19:00:00Z')).toBe('2026-10-23')
    expect(dateKeyOf('2026-10-22T18:00:00Z')).toBe('2026-10-22')
    expect(formatDateTime('2026-10-22T15:30:00Z')).toBe('Thu, 22 Oct, 9:00 PM')
  })

  it('adds days across month and year ends', () => {
    expect(addDays('2026-12-31', 1)).toBe('2027-01-01')
    expect(addDays('2026-03-01', -1)).toBe('2026-02-28')
  })

  it('builds a Monday-first month grid with empty cells outside the month', () => {
    const weeks = monthGrid(2026, 9) // October 2026 starts on a Thursday
    expect(weeks[0]).toEqual([null, null, null, '2026-10-01', '2026-10-02', '2026-10-03', '2026-10-04'])
    expect(weeks.flat().filter(Boolean)).toHaveLength(31)
    weeks.forEach((week) => expect(week).toHaveLength(7))
  })

  it('formats money, durations, parts of the day, addresses and initials', () => {
    expect(formatMoney(6500, 'LKR')).toBe('LKR 6,500')
    expect(formatMoney('3250.5', 'LKR')).toBe('LKR 3,250.50')
    expect(formatMoney(null)).toBe('')
    expect(formatDuration(180)).toBe('3 hours')
    expect(formatDuration(90)).toBe('1 hour 30 min')
    expect(partOfDay('11:59')).toBe('morning')
    expect(partOfDay('12:00')).toBe('afternoon')
    expect(partOfDay('17:00')).toBe('evening')
    expect(formatAddress({ line1: '12, Flower Rd', line2: ' ', city: 'Colombo 07', district: 'Colombo' })).toBe(
      '12, Flower Rd, Colombo 07, Colombo',
    )
    expect(initialsOf('Kamal Services')).toBe('KS')
    expect(initialsOf('')).toBe('?')
  })

  it('counts whole hours until a start time and never goes negative', () => {
    const now = Date.parse('2026-10-22T00:00:00Z')
    expect(hoursUntil('2026-10-22T18:30:00Z', now)).toBe(18)
    expect(hoursUntil('2026-10-21T00:00:00Z', now)).toBe(0)
  })
})
