// @vitest-environment jsdom

import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../services/providerBookingApi', () => ({
  listProviderBookings: vi.fn(),
  getProviderBookingCounts: vi.fn(),
  getCustomerNames: vi.fn(),
  acceptBooking: vi.fn(),
  declineBooking: vi.fn(),
  acceptSeries: vi.fn(),
  declineSeries: vi.fn(),
  getSeries: vi.fn(),
  getAvailability: vi.fn(),
  updateAvailability: vi.fn(),
  getBlockedDates: vi.fn(),
  deleteBlockedDate: vi.fn(),
  getBlockDateImpact: vi.fn(),
  blockDate: vi.fn(),
  getRescheduleSlots: vi.fn(),
  getCalendar: vi.fn(),
}))

vi.mock('../services/bookingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  getClosedDays: vi.fn(),
  getBooking: vi.fn(),
  getProviderSummary: vi.fn().mockResolvedValue(null),
  getCancellationPreview: vi.fn(),
  cancelBooking: vi.fn(),
}))

// WP08's card has its own tests; here we only check that the provider Booking Details mounts it with the right props.
vi.mock('../../completion-reviews', () => ({
  ServiceCompletionCard: ({ bookingId, status, role, slotStart, slotEnd }) => (
    <div data-testid="completion-card">{`${role} ${bookingId} ${status} ${slotStart} ${slotEnd}`}</div>
  ),
}))

// Calendar sync has its own tests (scheduling.test.jsx); here it stays off.
vi.mock('../services/schedulingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  getCalendarSubscription: vi.fn(async () => ({ active: false })),
  approveReschedule: vi.fn(),
}))

import { ProviderAvailabilityPage } from '../pages/ProviderAvailabilityPage'
import { ProviderBookingDetailsPage } from '../pages/ProviderBookingDetailsPage'
import { ProviderBookingsPage } from '../pages/ProviderBookingsPage'
import * as api from '../services/providerBookingApi'
import * as bookingApi from '../services/bookingApi'
import * as schedulingApi from '../services/schedulingApi'
import { renderRoutes } from './testUtils'

// Tue 1 Dec 2026, 10:00 in Sri Lanka.
const NOW = new Date('2026-12-01T04:30:00Z')

const ROUTES = [
  { path: '/provider/bookings', element: <ProviderBookingsPage /> },
  { path: '/provider/bookings/:bookingId', element: <ProviderBookingDetailsPage /> },
  { path: '/provider/availability', element: <ProviderAvailabilityPage /> },
]

function item(id, overrides = {}) {
  return {
    id,
    ref: `BK-${id}`,
    status: 'PENDING_PROVIDER',
    listingId: 'l1',
    serviceTitle: 'Deep House Cleaning',
    customerId: `c-${id}`,
    providerId: 'p1',
    localDate: '2026-12-02',
    localStart: '10:00',
    localEnd: '13:00',
    slotStart: '2026-12-02T04:30:00Z',
    totalPrice: 6500,
    currency: 'LKR',
    district: 'Colombo',
    seriesId: null,
    responseDeadline: '2026-12-01T14:00:00Z',
    ...overrides,
  }
}


function page(content) {
  return { content, page: 0, size: 10, totalElements: content.length, totalPages: 1 }
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  api.getCustomerNames.mockImplementation(async (ids) => Object.fromEntries(ids.map((id) => [id, `Customer ${id}`])))
  api.getCalendar.mockResolvedValue({ days: [], events: [] })
  bookingApi.getClosedDays.mockResolvedValue({ daysOff: ['2026-12-06'], blockedDates: [] })
})

afterEach(() => {
  vi.useRealTimers()
})

describe('Provider – recurring request shows every visit', () => {
  it('lists all dates and times of the series before Accept / Decline, marking the visit being viewed', async () => {
    bookingApi.getBooking.mockResolvedValue({
      ...item('v1', { seriesId: 's1' }),
      viewerRole: 'PROVIDER',
      durationMinutes: 180,
      addressVisible: false,
      address: { district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      timeline: [],
    })
    api.getSeries.mockResolvedValue({
      seriesId: 's1',
      ref: 'SR-1',
      totalVisits: 3,
      visits: [
        { index: 1, bookingId: 'v1', ref: 'BK-v1', localDate: '2026-12-02', localStart: '10:00', status: 'PENDING_PROVIDER' },
        { index: 2, bookingId: 'v2', ref: 'BK-v2', localDate: '2026-12-09', localStart: '10:00', status: 'PENDING_PROVIDER' },
        { index: 3, bookingId: 'v3', ref: 'BK-v3', localDate: '2026-12-16', localStart: '10:00', status: 'PENDING_PROVIDER' },
      ],
    })

    renderRoutes(ROUTES, '/provider/bookings/v1')

    expect(await screen.findByRole('heading', { name: /Visits in this request · 3/ })).toBeTruthy()
    const visits = within(screen.getByRole('list', { name: 'Visits' })).getAllByRole('listitem')
    expect(visits).toHaveLength(3)
    expect(within(visits[0]).getByText('Viewing')).toBeTruthy()
    expect(within(visits[2]).getByText('Visit 3 · Wed, 16 Dec · 10:00 AM')).toBeTruthy()
    expect(within(visits[2]).getByRole('link', { name: 'View' }).getAttribute('href')).toBe('/provider/bookings/v3')
    expect(screen.getByRole('button', { name: 'Accept all visits' })).toBeTruthy()
  })
})

describe('Provider – visit list stays current', () => {
  it('reloads the visit list after the provider approves a new time', async () => {
    const visit = {
      ...item('v1', { seriesId: 's1', status: 'CONFIRMED', slotStart: '2026-12-09T04:30:00Z', localDate: '2026-12-09' }),
      viewerRole: 'PROVIDER',
      durationMinutes: 180,
      addressVisible: true,
      address: { district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      timeline: [],
      remainingReschedules: 1,
    }
    bookingApi.getBooking
      .mockResolvedValueOnce({
        ...visit,
        pendingReschedule: {
          id: 'r1',
          requestedBy: 'CUSTOMER',
          newSlotStart: '2026-12-10T04:30:00Z',
          newLocalDate: '2026-12-10',
          newLocalStart: '10:00',
          newLocalEnd: '13:00',
          expiresAt: '2026-12-02T04:30:00Z',
        },
      })
      .mockResolvedValue({ ...visit, slotStart: '2026-12-10T04:30:00Z', localDate: '2026-12-10' })
    api.getSeries.mockResolvedValue({ seriesId: 's1', ref: 'SR-1', totalVisits: 1, visits: [] })
    schedulingApi.approveReschedule.mockResolvedValue({ slotStart: '2026-12-10T04:30:00Z' })

    renderRoutes(ROUTES, '/provider/bookings/v1')

    fireEvent.click(await screen.findByRole('button', { name: 'Approve new time' }))

    await waitFor(() => expect(schedulingApi.approveReschedule).toHaveBeenCalledWith('v1', 'r1'))
    await waitFor(() => expect(api.getSeries).toHaveBeenCalledTimes(2))
  })
})

describe('Provider – requests order and View button', () => {
  it('puts requests that can still be answered first and shows View as a button', async () => {
    api.listProviderBookings.mockResolvedValue(
      page([
        item('late', { responseDeadline: '2026-12-01T04:00:00Z' }),
        item('soon', { responseDeadline: '2026-12-01T06:00:00Z' }),
      ]),
    )

    renderRoutes(ROUTES, '/provider/bookings')

    const cards = within(await screen.findByRole('list', { name: 'Booking requests' })).getAllByRole('listitem')
    expect(within(cards[0]).getByText('BK-soon', { exact: false })).toBeTruthy()
    expect(within(cards[1]).getByText('Response time has passed')).toBeTruthy()
    expect(within(cards[0]).getByRole('link', { name: 'View' }).className).toContain('shared-btn')
  })
})

describe('Provider – blocking a date with bookings', () => {
  it('offers Keep, Request new time and Cancel booking; cancelling opens the cancel pop-up and checks the date again', async () => {
    api.getBlockedDates.mockResolvedValue([{ id: 'x1', date: '2026-12-25', reason: 'HOLIDAY' }])
    const booked = {
      bookingId: 'b1',
      ref: 'BK-1',
      status: 'CONFIRMED',
      serviceTitle: 'Sofa Cleaning',
      slotStart: '2026-12-10T03:30:00Z',
      localStart: '09:00',
      localEnd: '11:00',
      canRequestNewTime: true,
    }
    api.getBlockDateImpact
      .mockResolvedValueOnce({ confirmedBookings: [booked], pendingRequests: [], awaitingPayment: [] })
      .mockResolvedValue({ confirmedBookings: [], pendingRequests: [], awaitingPayment: [] })
    bookingApi.getCancellationPreview.mockResolvedValue({
      bookingId: 'b1',
      party: 'PROVIDER',
      canCancel: true,
      withdraw: false,
      countsTowardsLimit: false,
      reasons: [{ code: 'NOT_AVAILABLE', label: 'Not available', noteRequired: false }],
      paid: { basisAmount: 6500, currency: 'LKR', refundPercent: 100, refundAmount: 6500, penaltyPercent: 10, penaltyAmount: 650, afterStart: false, termsId: 't1' },
    })
    bookingApi.cancelBooking.mockResolvedValue({
      bookingId: 'b1',
      status: 'CANCELLED_BY_PROVIDER',
      paid: { currency: 'LKR', penaltyAmount: 650 },
    })

    renderRoutes(ROUTES, '/provider/availability?tab=blocked')

    // Days off are greyed out; blocked dates are marked but can still be opened.
    expect((await screen.findByRole('button', { name: /^Sun, 6 Dec 2026 – / })).disabled).toBe(true)
    expect(await screen.findByRole('button', { name: 'Fri, 25 Dec 2026 – Blocked – Holiday' })).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Thu, 10 Dec 2026' }))
    expect(await screen.findByRole('button', { name: 'Keep' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Request new time' })).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Cancel booking' }))

    const dialog = within(document.querySelector('dialog[open]'))
    fireEvent.change(await dialog.findByLabelText(/^Reason/), { target: { value: 'NOT_AVAILABLE' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel booking' }))

    await waitFor(() =>
      expect(bookingApi.cancelBooking).toHaveBeenCalledWith('b1', { reason: 'NOT_AVAILABLE', note: null, paidTermsId: 't1' }),
    )
    expect(await screen.findByText(/LKR 650 will be deducted from your earnings/)).toBeTruthy()
    await waitFor(() => expect(api.getBlockDateImpact).toHaveBeenCalledTimes(2))
    expect(await screen.findByText('No bookings on this day. You can block it straight away.')).toBeTruthy()
  })
})

// ---------- PR #109 review fixes ----------

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function pendingVisit(overrides = {}) {
  return {
    ...item('v1', { seriesId: 's1' }),
    viewerRole: 'PROVIDER',
    durationMinutes: 180,
    addressVisible: false,
    address: { district: 'Colombo' },
    price: { totalPrice: 6500, currency: 'LKR' },
    timeline: [],
    ...overrides,
  }
}

function seriesOf(dates) {
  return {
    seriesId: 's1',
    ref: 'SR-1',
    totalVisits: dates.length,
    visits: dates.map((date, i) => ({
      index: i + 1,
      bookingId: i === 0 ? 'v1' : `v${i + 1}`,
      ref: `BK-v${i + 1}`,
      localDate: date,
      localStart: '10:00',
      status: 'PENDING_PROVIDER',
    })),
  }
}

describe('F2 – recurring decision needs the loaded visit list', () => {
  it('while the visits load, Accept all visits is disabled; it becomes available once they are shown', async () => {
    bookingApi.getBooking.mockResolvedValue(pendingVisit())
    const slow = deferred()
    api.getSeries.mockReturnValue(slow.promise)

    renderRoutes(ROUTES, '/provider/bookings/v1')

    expect(await screen.findByText('Loading all visits…')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Accept all visits' }).disabled).toBe(true)
    expect(screen.getByText('Accept is available once all visits are shown.')).toBeTruthy()

    slow.resolve(seriesOf(['2026-12-02', '2026-12-09']))

    expect(await screen.findByText('Visit 2 · Wed, 9 Dec · 10:00 AM')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Accept all visits' }).disabled).toBe(false)
  })

  it('a failed load shows an error with Try again and keeps Accept disabled; a successful retry enables it', async () => {
    bookingApi.getBooking.mockResolvedValue(pendingVisit())
    api.getSeries.mockRejectedValueOnce(new Error('network')).mockResolvedValue(seriesOf(['2026-12-02', '2026-12-09']))

    renderRoutes(ROUTES, '/provider/bookings/v1')

    expect(await screen.findByText('The visits could not be loaded')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Accept all visits' }).disabled).toBe(true)
    expect(screen.getByText('Load the visits again to accept the whole series.')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))

    expect(await screen.findByText('Visit 2 · Wed, 9 Dec · 10:00 AM')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Accept all visits' }).disabled).toBe(false)
    expect(api.getSeries).toHaveBeenCalledTimes(2)
  })

  it('an empty or different series response counts as not loaded', async () => {
    bookingApi.getBooking.mockResolvedValue(pendingVisit())
    api.getSeries.mockResolvedValue({ seriesId: 'other', visits: [] })

    renderRoutes(ROUTES, '/provider/bookings/v1')

    expect(await screen.findByText('The visits could not be loaded')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Accept all visits' }).disabled).toBe(true)
  })

  it('a late answer for an older visit version never replaces the newer visit list', async () => {
    const visit = pendingVisit({ status: 'CONFIRMED', remainingReschedules: 1 })
    bookingApi.getBooking
      .mockResolvedValueOnce({
        ...visit,
        pendingReschedule: {
          id: 'r1',
          requestedBy: 'CUSTOMER',
          newSlotStart: '2026-12-10T04:30:00Z',
          newLocalDate: '2026-12-10',
          newLocalStart: '10:00',
          newLocalEnd: '13:00',
          expiresAt: '2026-12-02T04:30:00Z',
        },
      })
      .mockResolvedValue({ ...visit, slotStart: '2026-12-10T04:30:00Z', localDate: '2026-12-10' })
    const old = deferred()
    api.getSeries
      .mockReturnValueOnce(old.promise)
      .mockResolvedValue({ ...seriesOf(['2026-12-10']), visits: [{ ...seriesOf(['2026-12-10']).visits[0], status: 'CONFIRMED' }] })
    schedulingApi.approveReschedule.mockResolvedValue({ slotStart: '2026-12-10T04:30:00Z' })

    renderRoutes(ROUTES, '/provider/bookings/v1')
    fireEvent.click(await screen.findByRole('button', { name: 'Approve new time' }))

    expect(await screen.findByText('Visit 1 · Thu, 10 Dec · 10:00 AM')).toBeTruthy()
    old.resolve(seriesOf(['2026-12-02']))
    await old.promise
    await waitFor(() => expect(screen.getByText('Visit 1 · Thu, 10 Dec · 10:00 AM')).toBeTruthy())
    expect(screen.queryByText('Visit 1 · Wed, 2 Dec · 10:00 AM')).toBeNull()
  })

  it('a single booking request is not affected (no visit list, Accept request available)', async () => {
    bookingApi.getBooking.mockResolvedValue(pendingVisit({ seriesId: null }))

    renderRoutes(ROUTES, '/provider/bookings/v1')

    expect((await screen.findByRole('button', { name: 'Accept request' })).disabled).toBe(false)
    expect(screen.queryByText('Loading all visits…')).toBeNull()
    expect(api.getSeries).not.toHaveBeenCalled()
  })
})

describe('F3 – an existing block stays open on a weekly day off', () => {
  it('a blocked date that is also a day off can be opened and removed', async () => {
    api.getBlockedDates.mockResolvedValue([{ id: 'x6', date: '2026-12-06', reason: 'HOLIDAY' }])
    bookingApi.getClosedDays.mockResolvedValue({ daysOff: ['2026-12-06', '2026-12-13'], blockedDates: ['2026-12-06'] })
    api.deleteBlockedDate.mockResolvedValue(undefined)

    renderRoutes(ROUTES, '/provider/availability?tab=blocked')

    const blockedDayOff = await screen.findByRole('button', { name: 'Sun, 6 Dec 2026 – Blocked – Holiday' })
    expect(blockedDayOff.disabled).toBe(false)
    // A plain day off is still greyed out.
    expect((await screen.findByRole('button', { name: /^Sun, 13 Dec 2026 – / })).disabled).toBe(true)

    fireEvent.click(blockedDayOff)
    fireEvent.click(await screen.findByRole('button', { name: 'Remove' }))
    fireEvent.click(within(document.querySelector('dialog[open]')).getByRole('button', { name: 'Unblock' }))
    await waitFor(() => expect(api.deleteBlockedDate).toHaveBeenCalledWith('x6'))
  })

  it('after the weekly hours change, a block the list has not caught up with yet is still open', async () => {
    // The day became a day off and the blocked list is out of date; the closed-days answer still names the block.
    api.getBlockedDates.mockResolvedValue([])
    bookingApi.getClosedDays.mockResolvedValue({ daysOff: ['2026-12-08'], blockedDates: ['2026-12-08'] })

    renderRoutes(ROUTES, '/provider/availability?tab=blocked')

    const day = await screen.findByRole('button', { name: 'Tue, 8 Dec 2026 – Blocked' })
    expect(day.disabled).toBe(false)
  })
})
