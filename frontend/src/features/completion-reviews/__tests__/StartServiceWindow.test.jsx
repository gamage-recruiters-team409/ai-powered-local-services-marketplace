// @vitest-environment jsdom
// The provider can start a service only during the booked slot; before it starts or after it ends the button is disabled.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen } from '@testing-library/react'

import ServiceCompletionSection from '../components/ServiceCompletionSection'
import { startServiceWindow } from '../utils/completionUtils'

afterEach(() => cleanup())

const SLOT_START = '2026-11-11T04:30:00Z' // 10:00 in Colombo
const SLOT_END = '2026-11-11T06:30:00Z' // 12:00 in Colombo

const booking = (extra = {}) => ({
  id: 'b-1',
  ref: 'BK-2041',
  title: 'Home cleaning – 3 rooms',
  customerName: 'Nimal Perera',
  slotStart: SLOT_START,
  slotEnd: SLOT_END,
  status: 'CONFIRMED',
  ...extra,
})

const api = { getCompletion: vi.fn(), startService: vi.fn() }

function renderAt(now, extra) {
  render(<ServiceCompletionSection booking={booking(extra)} api={api} now={new Date(now)} />)
  return screen.getByRole('button', { name: 'Start Service' })
}

describe('startServiceWindow', () => {
  it('is open from the slot start (inclusive) until the slot end (exclusive)', () => {
    expect(startServiceWindow(SLOT_START, SLOT_END, new Date('2026-11-11T04:29:59Z'))).toBe('TOO_EARLY')
    expect(startServiceWindow(SLOT_START, SLOT_END, new Date(SLOT_START))).toBe('OPEN')
    expect(startServiceWindow(SLOT_START, SLOT_END, new Date('2026-11-11T06:29:59Z'))).toBe('OPEN')
    expect(startServiceWindow(SLOT_START, SLOT_END, new Date(SLOT_END))).toBe('ENDED')
    expect(startServiceWindow(null, SLOT_END, new Date(SLOT_START))).toBe('UNKNOWN')
  })
})

describe('Start Service button (provider, CONFIRMED)', () => {
  it('is enabled during the booked slot', () => {
    const button = renderAt('2026-11-11T05:00:00Z')
    expect(button.disabled).toBe(false)
    expect(screen.queryByRole('note')).toBeNull()
  })

  it('is disabled before the booked slot starts (future booking)', () => {
    const button = renderAt('2026-11-10T05:00:00Z')
    expect(button.disabled).toBe(true)
    expect(screen.getByRole('note').textContent).toMatch(/when the booked time begins/)
    expect(button.getAttribute('aria-describedby')).toBe('sc-start-hint')
  })

  it('is disabled after the booked slot has ended, and Report No-Show stays available', () => {
    const button = renderAt('2026-11-11T07:00:00Z')
    expect(button.disabled).toBe(true)
    expect(screen.getByRole('note').textContent).toMatch(/booked time has passed/)
    expect(screen.getByRole('button', { name: 'Report No-Show' }).disabled).toBe(false)
  })
})
