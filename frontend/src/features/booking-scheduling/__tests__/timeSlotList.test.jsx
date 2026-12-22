// @vitest-environment jsdom

import { render, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { TimeSlotList } from '../components/SlotPicker'

// Mon 30 Nov 2026, 19:30 in Sri Lanka: no start 3 hours ahead fits today any more.
const NOW = new Date('2026-11-30T14:00:00Z')

function renderList(dateKey, dayStatus = 'WORKING') {
  render(
    <TimeSlotList
      dateKey={dateKey}
      result={{ loading: false, error: null, data: { dayStatus, slots: [] } }}
      selectedStart={null}
      onSelect={() => {}}
      nextAvailable={null}
      onShowNext={() => {}}
      searching={false}
    />,
  )
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
})

afterEach(() => {
  vi.useRealTimers()
})

describe('TimeSlotList - working day without free times (WP05-DEF-005)', () => {
  it('today: explains the 3-hour notice and never says "fully booked"', () => {
    renderList('2026-11-30')

    expect(screen.getByText('No times available on Mon, 30 Nov')).toBeTruthy()
    expect(screen.getByText("No times left today. Bookings need at least 3 hours' notice.")).toBeTruthy()
    expect(screen.queryByText(/fully booked/i)).toBeNull()
  })

  it('another working day: a neutral message', () => {
    renderList('2026-12-02')

    expect(screen.getByText('There are no free times on this date.')).toBeTruthy()
    expect(screen.queryByText(/fully booked/i)).toBeNull()
  })

  it('day off and blocked date keep their own messages', () => {
    renderList('2026-12-06', 'DAY_OFF')
    expect(screen.getByText("The provider isn't working on this date.")).toBeTruthy()
  })
})
