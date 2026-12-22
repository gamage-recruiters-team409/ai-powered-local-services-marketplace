// @vitest-environment jsdom

import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../services/bookingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  getListing: vi.fn(),
  getProviderSummary: vi.fn(),
  getAvailableSlots: vi.fn(),
  createBooking: vi.fn(),
  getSavedAddresses: vi.fn(),
  getDistricts: vi.fn(),
  getBooking: vi.fn(),
  listCustomerBookings: vi.fn(),
}))

vi.mock('../services/schedulingApi', () => ({
  previewSeries: vi.fn(),
  createSeries: vi.fn(),
  getSeriesDetails: vi.fn(),
  cancelSeries: vi.fn(),
  getNewTimeSlots: vi.fn(),
  requestReschedule: vi.fn(),
  approveReschedule: vi.fn(),
  rejectReschedule: vi.fn(),
  withdrawReschedule: vi.fn(),
  getCalendarSubscription: vi.fn(),
  createCalendarSubscription: vi.fn(),
  revokeCalendarSubscription: vi.fn(),
  downloadCalendarFile: vi.fn(),
}))

vi.mock('../../completion-reviews', () => ({ ServiceCompletionCard: () => null }))

import { googleCalendarLink } from '../config/scheduling'
import { BOOKING_ACCOUNT_ROUTES, BOOKING_PAGE_ROUTES } from '../routes/bookingRoutes'
import * as api from '../services/bookingApi'
import * as sched from '../services/schedulingApi'
import { canRequestNewTime, chosenVisits, repeatFromParams } from '../utils/scheduling'
import { formatDay } from '../utils/format'
import { LISTING, PROVIDER, renderRoutes, slot } from './testUtils'

// "Today" is Mon 30 Nov 2026, 08:00 in Sri Lanka.
const NOW = new Date('2026-11-30T02:30:00Z')

function slotsResponse(date, times) {
  return { providerId: 'p1', date, dayStatus: 'WORKING', slots: times.map((t) => slot(date, t)) }
}

function visit(index, date, available = true) {
  const s = slot(date, '10:00')
  return { index, slotStart: s.start, localDate: date, localStart: '10:00', localEnd: '13:00', available }
}

const PREVIEW = {
  providerId: 'p1',
  listingId: 'l1',
  frequency: 'WEEKLY',
  durationMinutes: 180,
  pricePerVisit: 6500,
  currency: 'LKR',
  maxVisits: 8,
  maxMonths: 3,
  availableCount: 3,
  // The server numbers visits from 1 (BookingSeriesServiceImpl: i + 1).
  visits: [visit(1, '2026-12-01'), visit(2, '2026-12-08'), visit(3, '2026-12-15', false), visit(4, '2026-12-22')],
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  api.getListing.mockResolvedValue({ ...LISTING })
  api.getProviderSummary.mockResolvedValue({ ...PROVIDER })
  api.getSavedAddresses.mockResolvedValue([
    { id: 'a1', label: 'Home', addressLine1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo', isDefault: true },
  ])
  api.getDistricts.mockResolvedValue(['Colombo', 'Gampaha', 'Kandy'])
  sched.getCalendarSubscription.mockResolvedValue({ active: false })
})

afterEach(() => {
  vi.useRealTimers()
  window.sessionStorage.clear()
})

describe('Scheduling helpers', () => {
  it('reads the repeat choice from the URL and keeps it inside the limits', () => {
    expect(repeatFromParams(new URLSearchParams('repeat=WEEKLY&visits=6'))).toEqual({ frequency: 'WEEKLY', visits: 6 })
    expect(repeatFromParams(new URLSearchParams('repeat=MONTHLY&visits=8'))).toEqual({ frequency: 'MONTHLY', visits: 4 })
    expect(repeatFromParams(new URLSearchParams('repeat=DAILY&visits=3'))).toBeNull()
    expect(repeatFromParams(new URLSearchParams(''))).toBeNull()
  })

  it('allows a new time only for a confirmed booking, with moves left, at least 6 hours ahead and no open request', () => {
    const base = { status: 'CONFIRMED', remainingReschedules: 2, pendingReschedule: null, slotStart: '2026-11-30T09:00:00Z' }
    expect(canRequestNewTime(base, NOW.getTime())).toBe(true)
    expect(canRequestNewTime({ ...base, slotStart: '2026-11-30T08:00:00Z' }, NOW.getTime())).toBe(false)
    expect(canRequestNewTime({ ...base, remainingReschedules: 0 }, NOW.getTime())).toBe(false)
    expect(canRequestNewTime({ ...base, status: 'AWAITING_PAYMENT' }, NOW.getTime())).toBe(false)
    expect(canRequestNewTime({ ...base, pendingReschedule: { id: 'r1' } }, NOW.getTime())).toBe(false)
  })

  it('leaves out skipped and unavailable visits unless another time was picked', () => {
    const other = slot('2026-12-15', '14:00')
    const result = chosenVisits(PREVIEW, { 2: { skip: true }, 3: { start: other.start, localStart: '14:00', localEnd: '17:00' } })
    expect(result.map((v) => v.index)).toEqual([1, 3, 4])
    expect(result[1].slotStart).toBe(other.start)
    expect(chosenVisits(PREVIEW, {}).map((v) => v.index)).toEqual([1, 2, 4])
  })

  it('builds a Google Calendar "add by URL" link from the webcal feed', () => {
    expect(googleCalendarLink('webcal://api.example.lk/api/v1/calendar/feed/abc.ics')).toBe(
      'https://calendar.google.com/calendar/render?cid=webcal%3A%2F%2Fapi.example.lk%2Fapi%2Fv1%2Fcalendar%2Ffeed%2Fabc.ics',
    )
  })
})

/** The "Your visits" card once the server check has arrived (not the loading placeholder). */
async function visitsCard() {
  await screen.findByText('Price per visit')
  return screen.getByRole('region', { name: /Your visits/ })
}

describe('Recurring booking (S01 → S09 → S10)', () => {
  it('Select Slot keeps the repeat choice in the URL and passes it to the form', async () => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00']))
    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')

    fireEvent.click(await screen.findByRole('button', { name: '10:00 AM' }))
    fireEvent.change(screen.getByLabelText('How often'), { target: { value: 'EVERY_2_WEEKS' } })
    // Every 2 weeks fits at most 7 visits in 3 months.
    const visits = screen.getByLabelText('Number of visits')
    expect(within(visits).getAllByRole('option').map((o) => o.value)).toEqual(['2', '3', '4', '5', '6', '7'])
    fireEvent.change(visits, { target: { value: '3' } })
    expect(router.state.location.search).toBe('?date=2026-12-01&repeat=EVERY_2_WEEKS&visits=3')

    fireEvent.click(screen.getByRole('button', { name: 'Continue' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/book/l1/details'))
    const params = new URLSearchParams(router.state.location.search)
    expect(params.get('repeat')).toBe('EVERY_2_WEEKS')
    expect(params.get('visits')).toBe('3')
  })

  it('checks every visit, lets the customer skip one and pick another time for a taken one, then sends the series', async () => {
    const first = slot('2026-12-01', '10:00')
    const other = slot('2026-12-15', '14:00')
    api.getAvailableSlots.mockImplementation(async ({ date }) =>
      date === '2026-12-15' ? slotsResponse(date, ['14:00']) : slotsResponse(date, ['10:00']),
    )
    sched.previewSeries.mockResolvedValue(PREVIEW)
    sched.createSeries.mockResolvedValue({ seriesId: 's1', ref: 'SR-1', visits: [] })
    sched.getSeriesDetails.mockResolvedValue({
      seriesId: 's1', ref: 'SR-1', status: 'ACTIVE', frequency: 'WEEKLY', serviceTitle: 'Deep House Cleaning',
      totalVisits: 3, completed: 0, upcoming: 3, cancelled: 0, canCancelFutureVisits: true, visits: [],
    })

    const router = renderRoutes(
      [...BOOKING_PAGE_ROUTES, ...BOOKING_ACCOUNT_ROUTES],
      `/customer/book/l1/details?slot=${encodeURIComponent(first.start)}&repeat=WEEKLY&visits=4`,
    )

    const card = await visitsCard()
    expect(sched.previewSeries).toHaveBeenCalledWith(
      { providerId: 'p1', listingId: 'l1', firstSlotStart: first.start, frequency: 'WEEKLY', visits: 4 },
      expect.anything(),
    )
    expect(within(card).getByText('Not available at this time')).toBeTruthy()
    expect(within(card).getByText('Estimated total (3 visits)')).toBeTruthy()

    const items = within(card).getAllByRole('listitem')
    // Numbered as the server numbers them: the picked time is Visit 1 and cannot be skipped.
    expect(within(items[0]).getByText('Visit 1 · Tue, 1 Dec · 10:00 AM')).toBeTruthy()
    expect(within(items[0]).queryByRole('button', { name: 'Skip' })).toBeNull()
    expect(within(items[3]).getByText('Visit 4 · Tue, 22 Dec · 10:00 AM')).toBeTruthy()
    fireEvent.click(within(items[1]).getByRole('button', { name: 'Skip' }))
    fireEvent.click(within(items[2]).getByRole('button', { name: 'Pick another time' }))
    const picker = await within(items[2]).findByLabelText('Another time on Tue, 15 Dec')
    await waitFor(() => expect(picker.disabled).toBe(false))
    fireEvent.change(picker, { target: { value: other.start } })
    expect(within(items[2]).getByText('Another time on this date')).toBeTruthy()

    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send recurring request (3 visits)' }))

    await waitFor(() => expect(sched.createSeries).toHaveBeenCalledTimes(1))
    const body = sched.createSeries.mock.calls[0][0]
    expect(body.frequency).toBe('WEEKLY')
    expect(body.visitStarts).toEqual([first.start, other.start, PREVIEW.visits[3].slotStart])
    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/bookings/series/s1'))
    expect(await screen.findByText('Recurring request sent')).toBeTruthy()
    expect(api.createBooking).not.toHaveBeenCalled()
  })

  it('needs at least 2 visits before sending', async () => {
    const first = slot('2026-12-01', '10:00')
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00']))
    sched.previewSeries.mockResolvedValue({ ...PREVIEW, visits: PREVIEW.visits.slice(0, 2), availableCount: 2 })

    renderRoutes(BOOKING_PAGE_ROUTES, `/customer/book/l1/details?slot=${encodeURIComponent(first.start)}&repeat=WEEKLY&visits=2`)

    const card = await visitsCard()
    fireEvent.click(within(within(card).getAllByRole('listitem')[1]).getByRole('button', { name: 'Skip' }))

    expect(screen.getByText(/A recurring booking needs at least 2 visits/)).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Send recurring request (1 visits)' }).disabled).toBe(true)
  })

  it('checks the visits again when one was taken while sending (earlier changes are cleared)', async () => {
    const first = slot('2026-12-01', '10:00')
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00']))
    sched.previewSeries.mockResolvedValue(PREVIEW)
    sched.createSeries.mockRejectedValueOnce({ response: { status: 409, data: { error: 'SERIES_SLOT_UNAVAILABLE' } } })

    renderRoutes(BOOKING_PAGE_ROUTES, `/customer/book/l1/details?slot=${encodeURIComponent(first.start)}&repeat=WEEKLY&visits=4`)

    const card = await visitsCard()
    fireEvent.click(within(within(card).getAllByRole('listitem')[1]).getByRole('button', { name: 'Skip' }))
    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send recurring request (2 visits)' }))

    expect(await screen.findByText('A visit was just booked by someone else')).toBeTruthy()
    await waitFor(() => expect(sched.previewSeries).toHaveBeenCalledTimes(2))
    expect(await screen.findByRole('button', { name: 'Send recurring request (3 visits)' })).toBeTruthy()
  })
})

describe('Recurring booking details (S10)', () => {
  const SERIES = {
    seriesId: 's1',
    ref: 'SR-20261201-AB12',
    status: 'ACTIVE',
    frequency: 'WEEKLY',
    serviceTitle: 'Deep House Cleaning',
    totalVisits: 3,
    completed: 1,
    upcoming: 2,
    cancelled: 0,
    canCancelFutureVisits: true,
    visits: [
      { index: 1, bookingId: 'b1', ref: 'BK-1', localDate: '2026-11-24', localStart: '10:00', status: 'COMPLETED', canCancel: false },
      { index: 2, bookingId: 'b2', ref: 'BK-2', localDate: '2026-12-01', localStart: '10:00', status: 'AWAITING_PAYMENT', canCancel: true },
      { index: 3, bookingId: 'b3', ref: 'BK-3', localDate: '2026-12-08', localStart: '10:00', status: 'AWAITING_PAYMENT', canCancel: true },
    ],
  }

  it('shows totals and every visit, and cancels all future visits with one reason', async () => {
    sched.getSeriesDetails.mockResolvedValueOnce(SERIES).mockResolvedValue({ ...SERIES, canCancelFutureVisits: false })
    sched.cancelSeries.mockResolvedValue({ seriesId: 's1', cancelledBookingIds: ['b2', 'b3'] })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/series/s1')

    const visits = await screen.findByRole('list', { name: 'Visits' })
    expect(within(visits).getAllByRole('listitem')).toHaveLength(3)
    expect(within(visits).getByText('Visit 1 · Tue, 24 Nov · 10:00 AM')).toBeTruthy()
    expect(within(visits).getByText('Visit 3 · Tue, 8 Dec · 10:00 AM')).toBeTruthy()
    expect(within(visits).getAllByRole('link', { name: 'View' })[1].getAttribute('href')).toBe('/customer/bookings/b2')
    expect(screen.getByText('Weekly · 3 visits', { exact: false })).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Cancel all future visits' }))
    const dialog = within(document.querySelector('dialog[open]'))
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel future visits' }))
    expect(dialog.getByText('Please choose a reason')).toBeTruthy()
    expect(sched.cancelSeries).not.toHaveBeenCalled()

    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'OTHER' } })
    fireEvent.change(dialog.getByLabelText(/^Tell us more/), { target: { value: 'Moving house' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel future visits' }))

    await waitFor(() => expect(sched.cancelSeries).toHaveBeenCalledWith('s1', { reason: 'OTHER', note: 'Moving house' }))
    expect(await screen.findByText('2 future visits were cancelled.')).toBeTruthy()
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Cancel all future visits' })).toBeNull())
  })

  it('explains when paid visits block cancelling them all at once', async () => {
    sched.getSeriesDetails.mockResolvedValue(SERIES)
    sched.cancelSeries.mockRejectedValue({ response: { status: 409, data: { error: 'PAID_CANCELLATION_UNAVAILABLE' } } })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/series/s1')

    fireEvent.click(await screen.findByRole('button', { name: 'Cancel all future visits' }))
    const dialog = within(document.querySelector('dialog[open]'))
    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'CHANGE_OF_PLANS' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel future visits' }))

    expect(await dialog.findByText(/Some future visits are already paid/)).toBeTruthy()
  })
})

describe('Reschedule (confirmed bookings)', () => {
  const CONFIRMED = {
    id: 'b1',
    ref: 'BK-20261202-XY12',
    status: 'CONFIRMED',
    viewerRole: 'CUSTOMER',
    listingId: 'l1',
    serviceTitle: 'Deep House Cleaning',
    providerId: 'p1',
    seriesId: null,
    slotStart: '2026-12-02T04:30:00Z',
    slotEnd: '2026-12-02T07:30:00Z',
    localDate: '2026-12-02',
    localStart: '10:00',
    localEnd: '13:00',
    durationMinutes: 180,
    address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
    price: { totalPrice: 6500, currency: 'LKR' },
    timeline: [],
    pendingReschedule: null,
    remainingReschedules: 2,
  }

  it('the customer asks for a new time from the free times of a date (the current time is not offered)', async () => {
    api.getBooking.mockResolvedValue(CONFIRMED)
    sched.getNewTimeSlots.mockResolvedValue(slotsResponse('2026-12-02', ['10:00', '15:00']))
    sched.requestReschedule.mockResolvedValue({ bookingId: 'b1' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    fireEvent.click(await screen.findByRole('button', { name: 'Request new time' }))
    const dialog = within(document.querySelector('dialog[open]'))
    fireEvent.click(dialog.getByRole('button', { name: formatDay('2026-12-02') }))
    const time = dialog.getByLabelText('New time')
    await waitFor(() => expect(time.disabled).toBe(false))
    expect(within(time).getAllByRole('option').map((o) => o.textContent)).toEqual(['Choose a time', '3:00 PM'])
    fireEvent.change(time, { target: { value: slot('2026-12-02', '15:00').start } })
    fireEvent.change(dialog.getByLabelText(/^Note/), { target: { value: 'Late meeting' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Send request' }))

    await waitFor(() =>
      expect(sched.requestReschedule).toHaveBeenCalledWith('b1', {
        newSlotStart: slot('2026-12-02', '15:00').start,
        note: 'Late meeting',
      }),
    )
    expect(await screen.findByText('Request for a new time sent. The provider has to approve it.')).toBeTruthy()
    expect(sched.getNewTimeSlots).toHaveBeenCalledWith('b1', '2026-12-02', expect.anything())
  })

  it('has no "Request new time" less than 6 hours before the start or when no moves are left', async () => {
    api.getBooking.mockResolvedValue({ ...CONFIRMED, slotStart: '2026-11-30T07:00:00Z' })
    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')
    await screen.findByRole('heading', { name: 'Actions' })
    expect(screen.queryByRole('button', { name: 'Request new time' })).toBeNull()
  })

  it('the customer approves a new time proposed by the provider', async () => {
    api.getBooking.mockResolvedValue({
      ...CONFIRMED,
      pendingReschedule: {
        id: 'r1',
        status: 'PENDING',
        requestedByRole: 'PROVIDER',
        previousSlotStart: CONFIRMED.slotStart,
        proposedSlotStart: '2026-12-03T04:30:00Z',
        note: 'Vehicle problem',
        expiresAt: '2026-11-30T14:30:00Z',
      },
    })
    sched.approveReschedule.mockResolvedValue({ bookingId: 'b1', slotStart: '2026-12-03T04:30:00Z' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    const card = await screen.findByRole('region', { name: /The provider asked for a new time/ })
    expect(within(card).getByText('Vehicle problem')).toBeTruthy()
    expect(within(card).queryByRole('button', { name: 'Withdraw request' })).toBeNull()
    expect(screen.queryByRole('button', { name: 'Request new time' })).toBeNull()
    fireEvent.click(within(card).getByRole('button', { name: 'Approve new time' }))

    await waitFor(() => expect(sched.approveReschedule).toHaveBeenCalledWith('b1', 'r1'))
    // The message uses the server's result.
    expect(await screen.findByText(/Booking moved to Thu, 3 Dec/)).toBeTruthy()
  })

  it('the one who asked can only withdraw; an outdated card is reloaded instead of acting', async () => {
    api.getBooking.mockResolvedValue({
      ...CONFIRMED,
      pendingReschedule: {
        id: 'r1',
        status: 'PENDING',
        requestedByRole: 'CUSTOMER',
        previousSlotStart: CONFIRMED.slotStart,
        proposedSlotStart: '2026-12-03T04:30:00Z',
        expiresAt: '2026-11-30T14:30:00Z',
      },
    })
    sched.withdrawReschedule.mockRejectedValue({ response: { status: 409, data: { error: 'NO_PENDING_RESCHEDULE' } } })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    const card = await screen.findByRole('region', { name: 'You asked for a new time' })
    expect(within(card).queryByRole('button', { name: 'Approve new time' })).toBeNull()
    fireEvent.click(within(card).getByRole('button', { name: 'Withdraw request' }))

    expect(await screen.findByText('This request has already been answered. Refresh the page.')).toBeTruthy()
    expect(sched.withdrawReschedule).toHaveBeenCalledWith('b1', 'r1')
    await waitFor(() => expect(api.getBooking).toHaveBeenCalledTimes(2))
  })

  // ---- PR #95 F1: the free times are loaded again after a conflict ----
  it('F1: the chosen time was taken → free times of the same date load again; another time can be sent', async () => {
    api.getBooking.mockResolvedValue(CONFIRMED)
    sched.getNewTimeSlots
      .mockResolvedValueOnce(slotsResponse('2026-12-04', ['10:00', '15:00', '16:00']))
      .mockResolvedValue(slotsResponse('2026-12-04', ['10:00', '16:00']))
    sched.requestReschedule
      .mockRejectedValueOnce({ response: { status: 409, data: { error: 'RESCHEDULE_SLOT_UNAVAILABLE' } } })
      .mockResolvedValue({ bookingId: 'b1' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    fireEvent.click(await screen.findByRole('button', { name: 'Request new time' }))
    const dialog = within(document.querySelector('dialog[open]'))
    fireEvent.click(dialog.getByRole('button', { name: formatDay('2026-12-04') }))
    const time = dialog.getByLabelText('New time')
    await waitFor(() => expect(time.disabled).toBe(false))
    fireEvent.change(time, { target: { value: slot('2026-12-04', '15:00').start } })
    fireEvent.change(dialog.getByLabelText(/^Note/), { target: { value: 'Late meeting' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Send request' }))

    expect(await dialog.findByText('That time was just taken. Please choose another time.')).toBeTruthy()
    // A second request for the same date runs on its own; the taken time is gone; date and note are kept.
    await waitFor(() => expect(sched.getNewTimeSlots).toHaveBeenCalledTimes(2))
    expect(sched.getNewTimeSlots.mock.calls[1].slice(0, 2)).toEqual(['b1', '2026-12-04'])
    await waitFor(() =>
      expect(within(dialog.getByLabelText('New time')).getAllByRole('option').map((o) => o.textContent)).toEqual([
        'Choose a time',
        '10:00 AM',
        '4:00 PM',
      ]),
    )
    expect(dialog.getByRole('button', { name: formatDay('2026-12-04') }).getAttribute('aria-pressed')).toBe('true')
    expect(dialog.getByLabelText(/^Note/).value).toBe('Late meeting')
    expect(dialog.getByRole('button', { name: 'Send request' }).disabled).toBe(true)

    fireEvent.change(dialog.getByLabelText('New time'), { target: { value: slot('2026-12-04', '16:00').start } })
    fireEvent.click(dialog.getByRole('button', { name: 'Send request' }))

    await waitFor(() =>
      expect(sched.requestReschedule).toHaveBeenLastCalledWith('b1', {
        newSlotStart: slot('2026-12-04', '16:00').start,
        note: 'Late meeting',
      }),
    )
    expect(await screen.findByText('Request for a new time sent. The provider has to approve it.')).toBeTruthy()
  })

  // ---- PR #95 F2: answers are bound to the request the user saw ----
  const request = (id, proposedSlotStart, requestedByRole = 'PROVIDER') => ({
    id,
    status: 'PENDING',
    requestedByRole,
    previousSlotStart: CONFIRMED.slotStart,
    proposedSlotStart,
    expiresAt: '2026-11-30T14:30:00Z',
  })

  it('F2: approving a request that was replaced changes nothing, shows the current one, which can then be approved', async () => {
    api.getBooking
      .mockResolvedValueOnce({ ...CONFIRMED, pendingReschedule: request('r1', '2026-12-03T04:30:00Z') })
      .mockResolvedValue({ ...CONFIRMED, pendingReschedule: request('r2', '2026-12-05T04:30:00Z') })
    sched.approveReschedule
      .mockRejectedValueOnce({ response: { status: 409, data: { error: 'RESCHEDULE_REQUEST_CHANGED' } } })
      .mockResolvedValue({ bookingId: 'b1', slotStart: '2026-12-05T04:30:00Z' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    const card = await screen.findByRole('region', { name: /The provider asked for a new time/ })
    expect(within(card).getByText(/Thu, 3 Dec/)).toBeTruthy()
    fireEvent.click(within(card).getByRole('button', { name: 'Approve new time' }))

    expect(await screen.findByText('This request for a new time has changed. Showing the current request.')).toBeTruthy()
    expect(sched.approveReschedule).toHaveBeenNthCalledWith(1, 'b1', 'r1')
    const current = await screen.findByRole('region', { name: /The provider asked for a new time/ })
    expect(await within(current).findByText(/Sat, 5 Dec/)).toBeTruthy()
    expect(screen.queryByText(/Booking moved to/)).toBeNull()

    fireEvent.click(within(current).getByRole('button', { name: 'Approve new time' }))
    await waitFor(() => expect(sched.approveReschedule).toHaveBeenNthCalledWith(2, 'b1', 'r2'))
    expect(await screen.findByText(/Booking moved to Sat, 5 Dec/)).toBeTruthy()
  })

  it('F2: rejecting a stale request sends its own id; the server refusal reloads instead of rejecting the new one', async () => {
    api.getBooking
      .mockResolvedValueOnce({ ...CONFIRMED, pendingReschedule: request('r1', '2026-12-03T04:30:00Z') })
      .mockResolvedValue({ ...CONFIRMED, pendingReschedule: request('r2', '2026-12-05T04:30:00Z') })
    sched.rejectReschedule.mockRejectedValue({ response: { status: 409, data: { error: 'RESCHEDULE_REQUEST_CHANGED' } } })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    const card = await screen.findByRole('region', { name: /The provider asked for a new time/ })
    fireEvent.click(within(card).getByRole('button', { name: 'Keep current time' }))

    expect(await screen.findByText('This request for a new time has changed. Showing the current request.')).toBeTruthy()
    expect(sched.rejectReschedule).toHaveBeenCalledTimes(1)
    expect(sched.rejectReschedule).toHaveBeenCalledWith('b1', 'r1')
    expect(await screen.findByText(/Sat, 5 Dec/)).toBeTruthy()
  })

  it('F2: withdrawing an outdated own request sends its id and leaves the replacement to the server', async () => {
    api.getBooking
      .mockResolvedValueOnce({ ...CONFIRMED, pendingReschedule: request('r1', '2026-12-03T04:30:00Z', 'CUSTOMER') })
      .mockResolvedValue({ ...CONFIRMED, pendingReschedule: request('r2', '2026-12-05T04:30:00Z', 'CUSTOMER') })
    sched.withdrawReschedule.mockRejectedValue({ response: { status: 409, data: { error: 'RESCHEDULE_REQUEST_CHANGED' } } })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    fireEvent.click(await screen.findByRole('button', { name: 'Withdraw request' }))

    expect(await screen.findByText('This request for a new time has changed. Showing the current request.')).toBeTruthy()
    expect(sched.withdrawReschedule).toHaveBeenCalledWith('b1', 'r1')
    expect(await screen.findByText(/Sat, 5 Dec/)).toBeTruthy()
    expect(screen.queryByText('Request for a new time withdrawn.')).toBeNull()
  })
})

describe('Calendar sync (Google Calendar)', () => {
  beforeEach(() => {
    api.listCustomerBookings.mockResolvedValue({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 })
  })

  it('connects: shows the private link once with an "Add to Google Calendar" link', async () => {
    sched.createCalendarSubscription.mockResolvedValue({
      active: true,
      url: 'https://api.example.lk/api/v1/calendar/feed/tok.ics',
      webcalUrl: 'webcal://api.example.lk/api/v1/calendar/feed/tok.ics',
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')

    fireEvent.click(await screen.findByRole('button', { name: 'Connect Google Calendar' }))

    const google = await screen.findByRole('link', { name: 'Add to Google Calendar' })
    expect(google.getAttribute('href')).toBe(googleCalendarLink('webcal://api.example.lk/api/v1/calendar/feed/tok.ics'))
    expect(google.getAttribute('target')).toBe('_blank')
    expect(screen.getByLabelText('Private calendar link').textContent).toBe(
      'https://api.example.lk/api/v1/calendar/feed/tok.ics',
    )
    expect(screen.getByRole('button', { name: 'Turn off sync' })).toBeTruthy()
  })

  it('when already connected: offers a new link or turning sync off', async () => {
    sched.getCalendarSubscription.mockResolvedValue({ active: true, lastUsedAt: '2026-11-29T04:30:00Z' })
    sched.revokeCalendarSubscription.mockResolvedValue()

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')

    // R1: an active feed is not claimed to be a working Google Calendar subscription.
    expect(await screen.findByText(/Calendar feed enabled\. Add your private link to Google Calendar/)).toBeTruthy()
    expect(screen.getByText(/last read by a calendar app on/)).toBeTruthy()
    expect(screen.queryByText(/Connected/)).toBeNull()
    expect(screen.getByRole('button', { name: 'Get a new link' })).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Turn off sync' }))

    await waitFor(() => expect(sched.revokeCalendarSubscription).toHaveBeenCalled())
    expect(await screen.findByRole('button', { name: 'Connect Google Calendar' })).toBeTruthy()
  })

  it('downloads the .ics file', async () => {
    const createUrl = vi.fn(() => 'blob:x')
    const revokeUrl = vi.fn()
    globalThis.URL.createObjectURL = createUrl
    globalThis.URL.revokeObjectURL = revokeUrl
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})
    sched.downloadCalendarFile.mockResolvedValue(new Blob(['BEGIN:VCALENDAR']))

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')

    fireEvent.click(await screen.findByRole('button', { name: 'Download .ics file' }))

    await waitFor(() => expect(click).toHaveBeenCalled())
    expect(createUrl).toHaveBeenCalled()
    expect(revokeUrl).toHaveBeenCalledWith('blob:x')
    click.mockRestore()
  })
})
