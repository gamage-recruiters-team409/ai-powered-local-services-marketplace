// @vitest-environment jsdom

import { act, cleanup, fireEvent, screen, waitFor, within } from '@testing-library/react'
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
}))

import { ProviderAvailabilityPage } from '../pages/ProviderAvailabilityPage'
import { ProviderBookingDetailsPage } from '../pages/ProviderBookingDetailsPage'
import { ProviderBookingsPage } from '../pages/ProviderBookingsPage'
import * as api from '../services/providerBookingApi'
import * as bookingApi from '../services/bookingApi'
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
  api.getSeries.mockResolvedValue({ seriesId: 's1', totalVisits: 2 })
  api.getCalendar.mockResolvedValue({ days: [], events: [] })
})

afterEach(() => {
  vi.useRealTimers()
})

describe('Booking Requests (provider)', () => {
  beforeEach(() => {
    // Series and deadline come with the list rows (no detail call per request).
    api.listProviderBookings.mockResolvedValue(
      page([
        item('r1', { responseDeadline: '2026-12-01T05:30:00Z' }),
        item('r2', { localDate: '2026-12-09', slotStart: '2026-12-09T04:30:00Z', seriesId: 's1' }),
        item('r3', { localDate: '2026-12-02', slotStart: '2026-12-02T03:30:00Z', localStart: '09:00', seriesId: 's1' }),
      ]),
    )
  })

  it('shows single requests and one card per recurring series, soonest deadline first', async () => {
    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    const cards = within(list).getAllByRole('listitem')
    expect(cards).toHaveLength(2)
    expect(within(cards[0]).getByText('Deadline soon')).toBeTruthy()
    expect(within(cards[0]).getByText('Respond in 1h 00m')).toBeTruthy()
    expect(within(cards[0]).getByText('Customer r1 · Colombo · BK-r1')).toBeTruthy()
    expect(within(cards[1]).getByText('Recurring request · 2 visits (accept or decline all)')).toBeTruthy()
    expect(within(cards[1]).getByText(/From Wed, 2 Dec · 9:00 AM/)).toBeTruthy()
    expect(api.listProviderBookings).toHaveBeenCalledWith(
      { statuses: ['PENDING_PROVIDER'], page: 0, size: 50 },
      expect.anything(),
    )
    expect(bookingApi.getBooking).not.toHaveBeenCalled()

    fireEvent.click(screen.getByRole('button', { name: /Series/ }))
    expect(within(screen.getByRole('list', { name: 'Booking requests' })).getAllByRole('listitem')).toHaveLength(1)
  })

  it('accepts a recurring request as a whole series and reloads', async () => {
    api.acceptSeries.mockResolvedValue({ seriesId: 's1', paymentDueAt: '2026-12-02T04:30:00Z' })
    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    fireEvent.click(within(within(list).getAllByRole('listitem')[1]).getByRole('button', { name: 'Accept' }))

    await waitFor(() => expect(api.acceptSeries).toHaveBeenCalledWith('s1'))
    expect(api.acceptBooking).not.toHaveBeenCalled()
    expect(await screen.findByText(/Request accepted\. The customer has until Wed, 2 Dec, 10:00 AM to pay\./)).toBeTruthy()
    await waitFor(() => expect(api.listProviderBookings).toHaveBeenCalledTimes(2))
  })

  it('explains why a request cannot be accepted', async () => {
    api.acceptBooking.mockRejectedValue({ response: { status: 409, data: { error: 'TOO_LATE_TO_ACCEPT' } } })
    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    fireEvent.click(within(within(list).getAllByRole('listitem')[0]).getByRole('button', { name: 'Accept' }))

    expect(
      await screen.findByText('Too late to accept: the customer would not have time to pay before the start.'),
    ).toBeTruthy()
  })

  it('declines with a required reason; "Other" needs a note', async () => {
    api.declineBooking.mockResolvedValue({ id: 'r1', status: 'DECLINED' })
    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    fireEvent.click(within(within(list).getAllByRole('listitem')[0]).getByRole('button', { name: 'Decline' }))
    const dialog = within(document.querySelector('dialog'))

    fireEvent.click(dialog.getByRole('button', { name: 'Decline request' }))
    expect(await dialog.findByText('Please choose a reason')).toBeTruthy()

    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'OTHER' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Decline request' }))
    expect(await dialog.findByText('Please add a short note')).toBeTruthy()

    fireEvent.change(dialog.getByPlaceholderText('A short note for the customer…'), { target: { value: 'Van is broken' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Decline request' }))

    await waitFor(() => expect(api.declineBooking).toHaveBeenCalledWith('r1', { reason: 'OTHER', note: 'Van is broken' }))
    expect(await screen.findByText('Request declined. The customer has been told.')).toBeTruthy()
  })
})

// ---- PR #86 review (F1–F4) ----------------------------------------------------------------------------------------

/** n pending single requests r0..r(n-1), deadlines 1 h apart starting at 20:00 today, slots on later days. */
function manyRequests(n) {
  return Array.from({ length: n }, (_, i) =>
    item(`r${i}`, {
      slotStart: new Date(Date.UTC(2026, 11, 3 + (i % 20), 4, 30) + i * 1000).toISOString(),
      responseDeadline: new Date(Date.UTC(2026, 11, 1, 14, 30) + i * 60_000).toISOString(),
    }),
  )
}

/** The list API, 50 per page, over the given rows (in the order given = the API's order). */
function pagedApi(rows) {
  api.listProviderBookings.mockImplementation(async ({ page: p = 0, size = 10 }) => ({
    content: rows.slice(p * size, (p + 1) * size),
    page: p,
    size,
    totalElements: rows.length,
    totalPages: Math.ceil(rows.length / size),
  }))
}

describe('Booking Requests – all pages (F1)', () => {
  it('loads more than 50 requests and puts an urgent request from page 2 first', async () => {
    const rows = manyRequests(120)
    // The urgent one sits on the last page in the API order (the API sorts by slot, not by deadline).
    rows[110] = item('urgent', { responseDeadline: '2026-12-01T04:45:00Z', slotStart: '2026-12-30T04:30:00Z' })
    pagedApi(rows)

    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    const cards = within(list).getAllByRole('listitem')
    expect(cards).toHaveLength(120)
    expect(within(cards[0]).getByText('Customer urgent · Colombo · BK-urgent')).toBeTruthy()
    expect(api.listProviderBookings).toHaveBeenCalledTimes(3)
    expect(api.listProviderBookings.mock.calls.map(([q]) => q.page)).toEqual([0, 1, 2])
    // Names are read in chunks of 50 (the endpoint limit).
    expect(api.getCustomerNames.mock.calls.map(([ids]) => ids.length)).toEqual([50, 50, 20])
  })

  it('shows a recurring request that spans a page boundary as one card with all its visits', async () => {
    const rows = manyRequests(60)
    rows[49] = item('s-a', { seriesId: 'ser', slotStart: '2026-12-10T04:30:00Z', localDate: '2026-12-10' })
    rows[50] = item('s-b', { seriesId: 'ser', slotStart: '2026-12-03T04:30:00Z', localDate: '2026-12-03', responseDeadline: '2026-12-01T05:00:00Z' })
    rows[51] = item('s-c', { seriesId: 'ser', slotStart: '2026-12-17T04:30:00Z', localDate: '2026-12-17' })
    pagedApi(rows)
    api.acceptSeries.mockResolvedValue({ seriesId: 'ser' })

    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    const cards = within(list).getAllByRole('listitem')
    expect(cards).toHaveLength(58)
    // Earliest deadline of the series (from page 2) puts it first; earliest visit is shown.
    expect(within(cards[0]).getByText('Recurring request · 3 visits (accept or decline all)')).toBeTruthy()
    expect(within(cards[0]).getByText(/From Thu, 3 Dec/)).toBeTruthy()

    fireEvent.click(within(cards[0]).getByRole('button', { name: 'Accept' }))
    await waitFor(() => expect(api.acceptSeries).toHaveBeenCalledWith('ser'))
    expect(api.acceptBooking).not.toHaveBeenCalled()
  })

  it('shows the error state, not a partial list, when a later page fails', async () => {
    const rows = manyRequests(60)
    api.listProviderBookings.mockImplementation(async ({ page: p, size }) => {
      if (p === 1) throw { response: { status: 503, data: { error: 'SERVICE_UNAVAILABLE', message: 'Try later' } } }
      return { content: rows.slice(0, size), page: 0, size, totalElements: 60, totalPages: 2 }
    })

    renderRoutes(ROUTES, '/provider/bookings')

    expect(await screen.findByText('Requests could not be loaded')).toBeTruthy()
    expect(screen.queryByRole('list', { name: 'Booking requests' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Accept' })).toBeNull()
  })
})

describe('Booking Requests – no unsafe single-booking decision (F2)', () => {
  it('keeps a request without series information visible but undecidable, and Retry restores the series', async () => {
    const withoutSeries = { ...item('v1', { slotStart: '2026-12-03T04:30:00Z' }) }
    delete withoutSeries.seriesId
    api.listProviderBookings
      .mockResolvedValueOnce(page([withoutSeries]))
      .mockResolvedValue(
        page([
          item('v1', { slotStart: '2026-12-03T04:30:00Z', seriesId: 's9' }),
          item('v2', { slotStart: '2026-12-10T04:30:00Z', seriesId: 's9' }),
        ]),
      )
    api.acceptSeries.mockResolvedValue({ seriesId: 's9' })

    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    const card = within(list).getByRole('listitem')
    expect(within(card).getByText('Details unavailable')).toBeTruthy()
    expect(within(card).queryByRole('button', { name: 'Accept' })).toBeNull()
    expect(within(card).queryByRole('button', { name: 'Decline' })).toBeNull()

    fireEvent.click(within(card).getByRole('button', { name: 'Retry' }))

    expect(await screen.findByText('Recurring request · 2 visits (accept or decline all)')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Accept' }))
    await waitFor(() => expect(api.acceptSeries).toHaveBeenCalledWith('s9'))
    expect(api.acceptBooking).not.toHaveBeenCalled()
    expect(bookingApi.getBooking).not.toHaveBeenCalled()
  })
})

describe('Response deadline countdown (F4)', () => {
  beforeEach(() => {
    vi.useFakeTimers({ toFake: ['Date', 'setInterval', 'clearInterval'] })
    vi.setSystemTime(NOW)
  })

  it('Requests: counts down and disables Accept/Decline when the deadline passes', async () => {
    api.listProviderBookings.mockResolvedValue(page([item('d1', { responseDeadline: '2026-12-01T04:31:00Z' })]))

    renderRoutes(ROUTES, '/provider/bookings')

    const card = within(await screen.findByRole('list', { name: 'Booking requests' })).getByRole('listitem')
    expect(within(card).getByText('Respond in 1m')).toBeTruthy()
    expect(within(card).getByRole('button', { name: 'Accept' })).toBeTruthy()

    act(() => {
      vi.advanceTimersByTime(60_000)
    })

    expect(within(card).getByText('Response time has passed')).toBeTruthy()
    expect(within(card).queryByRole('button', { name: 'Accept' })).toBeNull()
    expect(within(card).queryByRole('button', { name: 'Decline' })).toBeNull()

    fireEvent.click(within(card).getByRole('button', { name: 'Refresh' }))
    await waitFor(() => expect(api.listProviderBookings).toHaveBeenCalledTimes(2))
  })

  it('Request details: hides the decision when the deadline passes and offers a refresh', async () => {
    bookingApi.getBooking.mockResolvedValue({
      ...item('d2'),
      viewerRole: 'PROVIDER',
      durationMinutes: 180,
      addressVisible: false,
      address: { district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      responseDeadline: '2026-12-01T04:32:00Z',
      timeline: [],
    })

    renderRoutes(ROUTES, '/provider/bookings/d2')

    expect(await screen.findByRole('button', { name: 'Accept request' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Message customer' }).getAttribute('href')).toBe('/provider/messages/d2')
    expect(screen.getByText(/2m left/)).toBeTruthy()

    act(() => {
      vi.advanceTimersByTime(60_000)
    })
    expect(screen.getByText(/1m left/)).toBeTruthy()

    act(() => {
      vi.advanceTimersByTime(60_000)
    })
    expect(screen.getByText('Response time has passed')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Accept request' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Decline' })).toBeNull()

    fireEvent.click(screen.getByRole('button', { name: 'Refresh' }))
    await waitFor(() => expect(bookingApi.getBooking).toHaveBeenCalledTimes(2))
  })

  // F1-R1: a visit without a deadline must never replace a real deadline of the same series (either order).
  it.each([
    ['valid deadline first', ['valid', 'missing']],
    ['missing deadline first', ['missing', 'valid']],
  ])('keeps the earliest valid deadline of a series with a missing one (%s) and removes decisions on expiry', async (_, order) => {
    const visits = {
      valid: item('sv', { seriesId: 's7', slotStart: '2026-12-10T04:30:00Z', responseDeadline: '2026-12-01T04:32:00Z' }),
      missing: item('sm', { seriesId: 's7', slotStart: '2026-12-03T04:30:00Z', localDate: '2026-12-03', responseDeadline: null }),
    }
    api.listProviderBookings.mockResolvedValue(
      page([item('later', { responseDeadline: '2026-12-01T10:00:00Z' }), ...order.map((k) => visits[k])]),
    )

    renderRoutes(ROUTES, '/provider/bookings')

    const list = await screen.findByRole('list', { name: 'Booking requests' })
    const cards = within(list).getAllByRole('listitem')
    // The series keeps the 10:02 deadline, so it comes before the 15:30 single request.
    const series = cards[0]
    expect(within(series).getByText('Recurring request · 2 visits (accept or decline all)')).toBeTruthy()
    expect(within(series).getByText(/From Thu, 3 Dec/)).toBeTruthy()
    expect(within(series).getByText('Respond in 2m')).toBeTruthy()
    expect(within(series).getByRole('button', { name: 'Accept' })).toBeTruthy()

    act(() => {
      vi.advanceTimersByTime(120_000)
    })

    expect(within(series).getByText('Response time has passed')).toBeTruthy()
    expect(within(series).queryByRole('button', { name: 'Accept' })).toBeNull()
    expect(within(series).queryByRole('button', { name: 'Decline' })).toBeNull()
    expect(within(cards[1]).getByRole('button', { name: 'Accept' })).toBeTruthy()
  })

  it('stops the clock when the page is left (no timer after unmount)', async () => {
    api.listProviderBookings.mockResolvedValue(page([item('d3')]))
    renderRoutes(ROUTES, '/provider/bookings')
    await screen.findByRole('list', { name: 'Booking requests' })
    expect(vi.getTimerCount()).toBeGreaterThan(0)

    cleanup()

    expect(vi.getTimerCount()).toBe(0)
  })
})

describe('My bookings and calendar (provider)', () => {
  it('lists bookings with customer names and filters through the URL', async () => {
    api.listProviderBookings.mockResolvedValue(page([item('b1', { status: 'CONFIRMED' })]))
    api.getProviderBookingCounts.mockResolvedValue({ CONFIRMED: 1 })

    const router = renderRoutes(ROUTES, '/provider/bookings?view=list')

    expect(await screen.findByText('Customer b1')).toBeTruthy()
    expect(screen.getAllByText('Confirmed').length).toBeGreaterThan(0)
    fireEvent.click(screen.getByRole('button', { name: /^Upcoming/ }))
    await waitFor(() => expect(router.state.location.search).toBe('?view=list&filter=upcoming'))
    await waitFor(() =>
      expect(api.listProviderBookings).toHaveBeenLastCalledWith(
        { statuses: ['CONFIRMED'], sort: 'priority', from: null, to: null, q: null, page: 0, size: 10 },
        expect.anything(),
      ),
    )
  })

  it('shows chip counts, splits Cancelled by status, searches and sorts through the URL', async () => {
    api.listProviderBookings.mockResolvedValue(page([item('b1', { status: 'EXPIRED' })]))
    api.getProviderBookingCounts.mockResolvedValue({ CONFIRMED: 2, EXPIRED: 3, CANCELLED_BY_CUSTOMER: 1 })

    const router = renderRoutes(ROUTES, '/provider/bookings?view=list&filter=cancelled')

    expect(await screen.findByRole('button', { name: 'All 6' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Cancelled 4' })).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Expired 3' }))
    await waitFor(() => expect(router.state.location.search).toBe('?view=list&filter=cancelled&sub=expired'))
    await waitFor(() =>
      expect(api.listProviderBookings).toHaveBeenLastCalledWith(
        expect.objectContaining({ statuses: ['EXPIRED'], sort: 'priority' }),
        expect.anything(),
      ),
    )

    fireEvent.change(screen.getByLabelText('Search bookings'), { target: { value: 'BK-1' } })
    fireEvent.click(screen.getByRole('button', { name: 'Search' }))
    await waitFor(() => expect(router.state.location.search).toBe('?view=list&filter=cancelled&sub=expired&q=BK-1'))
    fireEvent.change(screen.getByLabelText('Sort'), { target: { value: 'date_desc' } })
    await waitFor(() =>
      expect(api.listProviderBookings).toHaveBeenLastCalledWith(
        expect.objectContaining({ statuses: ['EXPIRED'], sort: 'date_desc', q: 'BK-1' }),
        expect.anything(),
      ),
    )
    expect(api.getProviderBookingCounts).toHaveBeenLastCalledWith({ from: null, to: null, q: 'BK-1' }, expect.anything())
  })

  it('marks a paid booking whose start time has passed', async () => {
    api.listProviderBookings.mockResolvedValue(
      page([item('b1', { status: 'CONFIRMED', slotStart: '2026-11-28T04:30:00Z', localDate: '2026-11-28' })]),
    )
    api.getProviderBookingCounts.mockResolvedValue({ CONFIRMED: 1 })

    renderRoutes(ROUTES, '/provider/bookings?view=list')

    expect(await screen.findByText('Start time passed')).toBeTruthy()
  })

  it('shows the week with bookings, blocked days and days off', async () => {
    api.getCalendar.mockResolvedValue({
      days: [
        { date: '2026-11-30', working: true, startTime: '08:00', endTime: '17:00', blocked: false },
        { date: '2026-12-01', working: true, startTime: '08:00', endTime: '17:00', blocked: false },
        { date: '2026-12-02', working: true, startTime: '08:00', endTime: '17:00', blocked: false },
        { date: '2026-12-03', working: true, startTime: '08:00', endTime: '17:00', blocked: false },
        { date: '2026-12-04', working: true, startTime: '08:00', endTime: '17:00', blocked: false },
        { date: '2026-12-05', working: false, blocked: true, blockedReason: 'HOLIDAY' },
        { date: '2026-12-06', working: false, blocked: false },
      ],
      events: [
        { bookingId: 'b1', status: 'CONFIRMED', serviceTitle: 'Sofa Cleaning', localDate: '2026-12-01', localStart: '10:00', localEnd: '12:00' },
      ],
    })

    renderRoutes(ROUTES, '/provider/bookings?view=calendar')

    const event = await screen.findByRole('link', { name: /Sofa Cleaning/ })
    expect(event.getAttribute('href')).toBe('/provider/bookings/b1')
    expect(within(event).getByText('Customer b1 · 10:00 AM')).toBeTruthy()
    expect(screen.getByText('Blocked · Holiday')).toBeTruthy()
    expect(screen.getByText('Day off')).toBeTruthy()
    expect(api.getCalendar).toHaveBeenCalledWith({ from: '2026-11-30', to: '2026-12-06' }, expect.anything())

    fireEvent.click(screen.getByRole('button', { name: 'Next week' }))
    await waitFor(() =>
      expect(api.getCalendar).toHaveBeenLastCalledWith({ from: '2026-12-07', to: '2026-12-13' }, expect.anything()),
    )
  })
})

describe('Booking request details (provider)', () => {
  it('shows the deadline, only the area before payment, your day, and accepts', async () => {
    bookingApi.getBooking.mockResolvedValue({
      ...item('r1'),
      viewerRole: 'PROVIDER',
      durationMinutes: 180,
      addressVisible: false,
      address: { district: 'Colombo' },
      notes: 'Bring a ladder',
      price: { totalPrice: 6500, currency: 'LKR' },
      responseDeadline: '2026-12-01T05:30:00Z',
      timeline: [],
    })
    api.getCalendar.mockResolvedValue({
      days: [{ date: '2026-12-02', working: true }],
      events: [{ bookingId: 'x', status: 'CONFIRMED', serviceTitle: 'Sofa Cleaning', localStart: '12:00', localEnd: '14:00' }],
    })
    api.acceptBooking.mockResolvedValue({ id: 'r1', paymentDueAt: '2026-12-02T03:30:00Z' })

    renderRoutes(ROUTES, '/provider/bookings/r1')

    expect(await screen.findByText('Deadline soon')).toBeTruthy()
    expect(screen.getByText('Area')).toBeTruthy()
    expect(screen.getByText('The full address is shown after the customer pays.')).toBeTruthy()
    expect(await screen.findByText('Customer r1')).toBeTruthy()
    expect(await screen.findByText('Overlaps with 1 other booking')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Accept request' }))
    await waitFor(() => expect(api.acceptBooking).toHaveBeenCalledWith('r1'))
  })

  it('mounts the WP08 Service Completion card as PROVIDER for a confirmed booking', async () => {
    bookingApi.getBooking.mockResolvedValue({
      ...item('b5', { status: 'CONFIRMED' }),
      viewerRole: 'PROVIDER',
      slotEnd: '2026-12-02T07:30:00Z',
      durationMinutes: 180,
      addressVisible: true,
      address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      timeline: [
        { fromStatus: null, toStatus: 'PENDING_PROVIDER', changedAt: '2026-11-30T03:30:00Z' },
        { fromStatus: 'PENDING_PROVIDER', toStatus: 'AWAITING_PAYMENT', changedAt: '2026-11-30T05:00:00Z' },
        { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-30T06:00:00Z' },
      ],
    })

    renderRoutes(ROUTES, '/provider/bookings/b5')

    expect((await screen.findByTestId('completion-card')).textContent).toBe(
      'PROVIDER b5 CONFIRMED 2026-12-02T04:30:00Z 2026-12-02T07:30:00Z',
    )
  })

  it('cancels a paid booking as provider: shows the full refund and the penalty first', async () => {
    const confirmed = {
      ...item('b7', { status: 'CONFIRMED' }),
      viewerRole: 'PROVIDER',
      slotEnd: '2026-12-02T07:30:00Z',
      durationMinutes: 180,
      addressVisible: true,
      address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      timeline: [
        { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-30T06:00:00Z' },
      ],
    }
    bookingApi.getBooking.mockResolvedValue(confirmed)
    const paid = { basisAmount: 6500, currency: 'LKR', refundPercent: 100, refundAmount: 6500, penaltyPercent: 30, penaltyAmount: 1950, afterStart: false, termsId: 'terms-p30' }
    bookingApi.getCancellationPreview.mockResolvedValue({
      bookingId: 'b7',
      party: 'PROVIDER',
      canCancel: true,
      withdraw: false,
      countsTowardsLimit: true,
      cancellationsInWindow: 0,
      windowDays: 30,
      warningThreshold: 3,
      reasons: [{ code: 'EMERGENCY', label: 'Emergency', noteRequired: false }],
      paid,
    })
    bookingApi.cancelBooking.mockResolvedValue({ bookingId: 'b7', status: 'CANCELLED_BY_PROVIDER', paid })

    renderRoutes(ROUTES, '/provider/bookings/b7')
    expect(await screen.findByText('A penalty applies – shown before you confirm')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Cancel booking' }))

    const dialog = within(await screen.findByRole('dialog'))
    expect(await dialog.findByText('Penalty for you')).toBeTruthy()
    expect(dialog.getByText('LKR 6,500 (100%)')).toBeTruthy()
    expect(dialog.getByText('LKR 1,950 (30%)')).toBeTruthy()
    expect(dialog.queryByText('100% refund')).toBeNull()

    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'EMERGENCY' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel booking' }))

    await waitFor(() => expect(bookingApi.cancelBooking).toHaveBeenCalledWith('b7', { reason: 'EMERGENCY', note: null, paidTermsId: 'terms-p30' }))
    expect(
      await screen.findByText('Booking cancelled. The customer gets a full refund; LKR 1,950 will be deducted from your earnings.'),
    ).toBeTruthy()
  })

  it('shows a booking cancelled after payment as paid, not as unpaid', async () => {
    bookingApi.getBooking.mockResolvedValue({
      ...item('b6', { status: 'CANCELLED_BY_CUSTOMER' }),
      viewerRole: 'PROVIDER',
      durationMinutes: 180,
      addressVisible: false,
      address: { district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      timeline: [
        { fromStatus: null, toStatus: 'PENDING_PROVIDER', changedAt: '2026-11-30T03:30:00Z' },
        { fromStatus: 'PENDING_PROVIDER', toStatus: 'AWAITING_PAYMENT', changedAt: '2026-11-30T05:00:00Z' },
        { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-30T06:00:00Z' },
        { fromStatus: 'CONFIRMED', toStatus: 'CANCELLED_BY_CUSTOMER', changedAt: '2026-11-30T08:00:00Z', reason: 'Change of plans' },
      ],
    })

    renderRoutes(ROUTES, '/provider/bookings/b6')

    expect(await screen.findByText('Paid – refund being processed')).toBeTruthy()
    expect(screen.queryByText(/^Not paid/)).toBeNull()
  })
})

describe('Availability (provider)', () => {
  const week = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'].map((d, i) => ({
    dayOfWeek: d,
    enabled: i < 5,
    startTime: '08:00',
    endTime: '17:00',
  }))

  it('saves the weekly hours and buffer for all 7 days', async () => {
    api.getAvailability.mockResolvedValue({ weeklyHours: week, bufferMinutes: 30 })
    api.updateAvailability.mockImplementation(async (body) => body)

    renderRoutes(ROUTES, '/provider/availability')

    const save = await screen.findByRole('button', { name: 'Save changes' })
    expect(save.disabled).toBe(true)
    fireEvent.click(screen.getByRole('switch', { name: 'Saturday working' }))
    fireEvent.change(screen.getByLabelText('Saturday end'), { target: { value: '13:00' } })
    fireEvent.click(save)

    await waitFor(() => expect(api.updateAvailability).toHaveBeenCalled())
    const body = api.updateAvailability.mock.calls[0][0]
    expect(body.bufferMinutes).toBe(30)
    expect(body.weeklyHours).toHaveLength(7)
    expect(body.weeklyHours[5]).toEqual({ dayOfWeek: 'SATURDAY', enabled: true, startTime: '08:00', endTime: '13:00' })
    expect(body.weeklyHours[6]).toEqual({ dayOfWeek: 'SUNDAY', enabled: false, startTime: null, endTime: null })
    expect(await screen.findByText('Availability saved. New bookings use these hours.')).toBeTruthy()
  })

  it('does not allow an end time before the start time', async () => {
    api.getAvailability.mockResolvedValue({ weeklyHours: week, bufferMinutes: 30 })
    renderRoutes(ROUTES, '/provider/availability')

    fireEvent.change(await screen.findByLabelText('Monday end'), { target: { value: '07:00' } })
    expect(await screen.findByText('End time must be after the start time')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Save changes' }).disabled).toBe(true)
  })

  it('blocks a date only after a decision for each confirmed booking', async () => {
    api.getBlockedDates.mockResolvedValue([{ id: 'x1', date: '2026-12-25', reason: 'HOLIDAY' }])
    api.getBlockDateImpact.mockResolvedValue({
      date: '2026-12-10',
      confirmedBookings: [
        { bookingId: 'b1', ref: 'BK-1', status: 'CONFIRMED', serviceTitle: 'Sofa Cleaning', localStart: '09:00', localEnd: '11:00', canRequestNewTime: true },
      ],
      pendingRequests: [{ bookingId: 'r9' }],
      awaitingPayment: [],
      canBlock: true,
    })
    api.blockDate.mockResolvedValue({ declinedBookingIds: ['r9'] })

    renderRoutes(ROUTES, '/provider/availability?tab=blocked')

    expect(await screen.findByText('Fri, 25 Dec 2026')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Thu, 10 Dec 2026' }))

    expect(await screen.findByText(/1 pending request on this date will be/)).toBeTruthy()
    const block = screen.getByRole('button', { name: 'Block Thu, 10 Dec' })
    expect(block.disabled).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: 'Keep' }))
    expect(block.disabled).toBe(false)
    fireEvent.change(screen.getByLabelText('Note'), { target: { value: 'Family function' } })
    fireEvent.click(block)

    await waitFor(() =>
      expect(api.blockDate).toHaveBeenCalledWith({
        date: '2026-12-10',
        reason: 'PERSONAL',
        note: 'Family function',
        decisions: [{ bookingId: 'b1', action: 'KEEP', newSlotStart: null }],
      }),
    )
    expect(await screen.findByText('Thu, 10 Dec is blocked. 1 pending request was declined.')).toBeTruthy()
  })

  it('clears decisions after a failed block; a reschedule no longer allowed cannot be resent (F3)', async () => {
    api.getBlockedDates.mockResolvedValue([])
    const booking = { bookingId: 'b1', ref: 'BK-1', status: 'CONFIRMED', serviceTitle: 'Sofa Cleaning', localStart: '09:00', localEnd: '11:00' }
    api.getBlockDateImpact
      .mockResolvedValueOnce({ confirmedBookings: [{ ...booking, canRequestNewTime: true }], pendingRequests: [], awaitingPayment: [] })
      .mockResolvedValue({ confirmedBookings: [{ ...booking, canRequestNewTime: false }], pendingRequests: [], awaitingPayment: [] })
    api.getRescheduleSlots.mockResolvedValue({ slots: [{ start: '2026-12-11T03:30:00Z', localStart: '09:00' }] })
    api.blockDate.mockRejectedValue({ response: { status: 409, data: { error: 'DECISION_REQUIRED' } } })

    renderRoutes(ROUTES, '/provider/availability?tab=blocked')

    fireEvent.click(await screen.findByRole('button', { name: 'Thu, 10 Dec 2026' }))
    fireEvent.click(await screen.findByRole('button', { name: 'Request new time' }))
    fireEvent.click(within(screen.getByRole('region', { name: 'New date' })).getByRole('button', { name: 'Fri, 11 Dec 2026' }))
    await waitFor(() => expect(screen.getByLabelText('New time').disabled).toBe(false))
    fireEvent.change(screen.getByLabelText('New time'), { target: { value: '2026-12-11T03:30:00Z' } })
    const block = screen.getByRole('button', { name: 'Block Thu, 10 Dec' })
    expect(block.disabled).toBe(false)

    fireEvent.click(block)

    // A conflict: the date is checked again and the reschedule is no longer allowed.
    expect(await screen.findByText('Something changed on this date. Choose again for each booking.')).toBeTruthy()
    expect(await screen.findByText('Choose again')).toBeTruthy()
    expect(api.getBlockDateImpact).toHaveBeenCalledTimes(2)
    expect(screen.getByRole('button', { name: 'Request new time' }).disabled).toBe(true)
    expect(screen.getByRole('button', { name: 'Request new time' }).getAttribute('aria-pressed')).toBe('false')
    expect(screen.queryByLabelText('New time')).toBeNull()
    expect(screen.getByRole('button', { name: 'Block Thu, 10 Dec' }).disabled).toBe(true)

    // The provider must choose again; only the new choice is sent.
    fireEvent.click(screen.getByRole('button', { name: 'Keep' }))
    fireEvent.click(screen.getByRole('button', { name: 'Block Thu, 10 Dec' }))
    await waitFor(() => expect(api.blockDate).toHaveBeenCalledTimes(2))
    expect(api.blockDate.mock.calls[1][0].decisions).toEqual([{ bookingId: 'b1', action: 'KEEP', newSlotStart: null }])
  })

  it('cannot block while a payment is in progress, and can unblock a date', async () => {
    api.getBlockedDates.mockResolvedValue([{ id: 'x1', date: '2026-12-25', reason: 'HOLIDAY' }])
    api.getBlockDateImpact.mockResolvedValue({
      confirmedBookings: [],
      pendingRequests: [],
      awaitingPayment: [{ bookingId: 'b2', serviceTitle: 'Sofa Cleaning', localStart: '09:00', localEnd: '11:00' }],
    })
    api.deleteBlockedDate.mockResolvedValue(undefined)

    renderRoutes(ROUTES, '/provider/availability?tab=blocked')

    fireEvent.click(await screen.findByRole('button', { name: 'Thu, 10 Dec 2026' }))
    expect(await screen.findByText('A payment is in progress on this date')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Block Thu, 10 Dec' }).disabled).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: 'Remove' }))
    fireEvent.click(within(document.querySelector('dialog[open]')).getByRole('button', { name: 'Unblock' }))
    await waitFor(() => expect(api.deleteBlockedDate).toHaveBeenCalledWith('x1'))
  })
})
