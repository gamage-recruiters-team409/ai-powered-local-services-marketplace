// @vitest-environment jsdom

import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../services/bookingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  getListing: vi.fn(),
  getProviderSummary: vi.fn(),
  getAvailableSlots: vi.fn(),
  getClosedDays: vi.fn(),
  createBooking: vi.fn(),
  getSavedAddresses: vi.fn(),
  getDistricts: vi.fn(),
  getBooking: vi.fn(),
  getCancellationPreview: vi.fn(),
}))

vi.mock('../services/schedulingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  getSeriesDetails: vi.fn(),
  getNewTimeSlots: vi.fn(),
  getCalendarSubscription: vi.fn(async () => ({ active: false })),
}))

vi.mock('../../completion-reviews', () => ({ ServiceCompletionCard: () => null }))

import { BOOKING_ACCOUNT_ROUTES, BOOKING_PAGE_ROUTES } from '../routes/bookingRoutes'
import * as api from '../services/bookingApi'
import * as sched from '../services/schedulingApi'
import { formatDay } from '../utils/format'
import { LISTING, PROVIDER, renderRoutes, slot } from './testUtils'

// Mon 30 Nov 2026, 08:00 in Sri Lanka.
const NOW = new Date('2026-11-30T02:30:00Z')

function slotsResponse(date, times) {
  return { providerId: 'p1', date, dayStatus: times.length ? 'WORKING' : 'DAY_OFF', slots: times.map((t) => slot(date, t)) }
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  api.getListing.mockResolvedValue({ ...LISTING, categoryId: 'cat-1' })
  api.getProviderSummary.mockResolvedValue({ ...PROVIDER })
  api.getClosedDays.mockResolvedValue({ daysOff: ['2026-12-06'], blockedDates: ['2026-12-16'] })
  api.getSavedAddresses.mockResolvedValue([])
  api.getDistricts.mockResolvedValue(['Colombo'])
})

afterEach(() => {
  vi.useRealTimers()
  window.sessionStorage.clear()
})

describe('Choose a date & time – links, closed days and the kept time', () => {
  it('links the breadcrumbs and the service card to the category and the provider profile and reviews', async () => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00']))

    renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')

    const crumbs = within(await screen.findByRole('navigation', { name: 'Breadcrumb' }))
    expect(crumbs.getByRole('link', { name: 'Cleaning' }).getAttribute('href')).toBe('/search?category=cat-1&q=Cleaning')
    expect(crumbs.getByRole('link', { name: 'Deep House Cleaning' }).getAttribute('href')).toBe('/providers/p1')
    expect(await screen.findByRole('link', { name: 'View profile' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'View profile' }).getAttribute('href')).toBe('/providers/p1')
    expect(screen.getByRole('link', { name: '4.8 stars – read reviews' }).getAttribute('href')).toBe('/providers/p1?tab=reviews')
  })

  it('greys out the provider’s days off and blocked dates for the shown month', async () => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00']))

    renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')

    const dayOff = await screen.findByRole('button', { name: `${formatDay('2026-12-06')} – The provider doesn't work on this day` })
    expect(dayOff.disabled).toBe(true)
    expect(screen.getByRole('button', { name: `${formatDay('2026-12-16')} – The provider is not available on this date` }).disabled).toBe(true)
    expect(screen.getByRole('button', { name: formatDay('2026-12-07') }).disabled).toBe(false)
    expect(api.getClosedDays).toHaveBeenCalledWith({ providerId: 'p1', from: '2026-12-01', to: '2026-12-31' }, expect.anything())
  })

  it('keeps the chosen time selected when the customer comes back with "Change"', async () => {
    const chosen = slot('2026-12-01', '14:00')
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00', '14:00']))

    renderRoutes(BOOKING_PAGE_ROUTES, `/customer/book/l1?date=2026-12-01&slot=${encodeURIComponent(chosen.start)}`)

    const time = await screen.findByRole('button', { name: '2:00 PM' })
    await waitFor(() => expect(time.getAttribute('aria-pressed')).toBe('true'))
    expect(screen.getByRole('button', { name: 'Continue' }).disabled).toBe(false)
  })
})

describe('Booking details form – Change and the agreement', () => {
  const chosen = slot('2026-12-01', '10:00')
  const path = `/customer/book/l1/details?slot=${encodeURIComponent(chosen.start)}`

  beforeEach(() => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00']))
  })

  it('"Change" goes back with the date and the chosen time', async () => {
    const router = renderRoutes(BOOKING_PAGE_ROUTES, path)

    fireEvent.click(await screen.findByRole('button', { name: 'Change' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/book/l1'))
    const params = new URLSearchParams(router.state.location.search)
    expect(params.get('date')).toBe('2026-12-01')
    expect(params.get('slot')).toBe(chosen.start)
  })

  it('explains next to the send button why the request was not sent', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, path)

    await screen.findByText('Tue, 1 Dec 2026 · 10:00 AM – 1:00 PM')
    fireEvent.change(screen.getByLabelText(/^Address line 1/), { target: { value: '12, Flower Road' } })
    fireEvent.change(screen.getByLabelText(/^City/), { target: { value: 'Colombo 07' } })
    fireEvent.change(screen.getByLabelText(/^District/), { target: { value: 'Colombo' } })
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    expect(
      await screen.findByText(/Please tick "I agree to the cancellation policy and Terms"/),
    ).toBeTruthy()
    expect(api.createBooking).not.toHaveBeenCalled()

    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    expect(screen.queryByText(/Please tick "I agree/)).toBeNull()
  })
})

describe('Request sent – recurring booking', () => {
  it('shows every visit, the total for all visits and a link to the recurring booking', async () => {
    api.getBooking.mockResolvedValue({
      id: 'v1',
      ref: 'BK-V1',
      status: 'PENDING_PROVIDER',
      viewerRole: 'CUSTOMER',
      listingId: 'l1',
      serviceTitle: 'Deep House Cleaning',
      providerId: 'p1',
      seriesId: 's1',
      localDate: '2026-12-01',
      localStart: '10:00',
      localEnd: '13:00',
      durationMinutes: 180,
      address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      responseDeadline: '2026-11-30T14:30:00Z',
      timeline: [],
    })
    sched.getSeriesDetails.mockResolvedValue({
      seriesId: 's1',
      ref: 'SR-1',
      frequency: 'WEEKLY',
      visits: [
        { index: 1, bookingId: 'v1', ref: 'BK-V1', localDate: '2026-12-01', localStart: '10:00', status: 'PENDING_PROVIDER' },
        { index: 2, bookingId: 'v2', ref: 'BK-V2', localDate: '2026-12-08', localStart: '10:00', status: 'PENDING_PROVIDER' },
      ],
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES.concat(BOOKING_PAGE_ROUTES), '/customer/bookings/v1/request-sent')

    expect(await screen.findByText('Recurring booking request sent!')).toBeTruthy()
    expect(screen.getByText('SR-1')).toBeTruthy()
    const visits = within(screen.getByRole('list', { name: 'Visits' })).getAllByRole('listitem')
    expect(visits).toHaveLength(2)
    expect(within(visits[1]).getByText('Visit 2 · Tue, 8 Dec · 10:00 AM')).toBeTruthy()
    expect(screen.getByText('Total for all visits')).toBeTruthy()
    expect(screen.getByText('LKR 13,000')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'View recurring booking' }).getAttribute('href')).toBe('/customer/bookings/series/s1')
  })
})

describe('Request sent – recurring booking without the visit list', () => {
  it('shows the price per visit, never as the total of the series', async () => {
    api.getBooking.mockResolvedValue({
      id: 'v1',
      ref: 'BK-V1',
      status: 'PENDING_PROVIDER',
      viewerRole: 'CUSTOMER',
      listingId: 'l1',
      serviceTitle: 'Deep House Cleaning',
      providerId: 'p1',
      seriesId: 's1',
      localDate: '2026-12-01',
      localStart: '10:00',
      localEnd: '13:00',
      durationMinutes: 180,
      address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      responseDeadline: '2026-11-30T14:30:00Z',
      timeline: [],
    })
    sched.getSeriesDetails.mockRejectedValue(new Error('network'))

    renderRoutes(BOOKING_ACCOUNT_ROUTES.concat(BOOKING_PAGE_ROUTES), '/customer/bookings/v1/request-sent')

    expect(await screen.findByText('Recurring booking request sent!')).toBeTruthy()
    expect(screen.getByText('Price per visit')).toBeTruthy()
    expect(screen.queryByText('Total for all visits')).toBeNull()
    expect(screen.getByRole('link', { name: 'View recurring booking' })).toBeTruthy()
  })
})

describe('Booking details – one place for each action', () => {
  const pending = {
    id: 'b1',
    ref: 'BK-1',
    status: 'PENDING_PROVIDER',
    viewerRole: 'CUSTOMER',
    listingId: 'l1',
    serviceTitle: 'Deep House Cleaning',
    providerId: 'p1',
    localDate: '2026-12-02',
    localStart: '10:00',
    localEnd: '13:00',
    slotStart: '2026-12-02T04:30:00Z',
    durationMinutes: 180,
    price: { totalPrice: 6500, currency: 'LKR' },
    responseDeadline: '2026-11-30T14:30:00Z',
    timeline: [],
    remainingReschedules: 2,
  }

  it('shows Withdraw request once (in Actions) and no Get help link', async () => {
    api.getBooking.mockResolvedValue(pending)

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    expect(await screen.findByRole('heading', { name: 'Actions' })).toBeTruthy()
    expect(screen.getAllByRole('button', { name: 'Withdraw request' })).toHaveLength(1)
    expect(screen.queryByText('Get help')).toBeNull()
  })

  it('hides the Actions card when there is nothing to do', async () => {
    api.getBooking.mockResolvedValue({ ...pending, status: 'COMPLETED' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    expect(await screen.findByRole('heading', { name: 'Booking information' })).toBeTruthy()
    expect(screen.queryByRole('heading', { name: 'Actions' })).toBeNull()
  })

  it('a paid booking whose start time passed says so instead of looking upcoming', async () => {
    api.getBooking.mockResolvedValue({
      ...pending,
      status: 'CONFIRMED',
      slotStart: '2026-11-29T04:30:00Z',
      localDate: '2026-11-29',
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    expect(await screen.findByText('The start time has passed')).toBeTruthy()
    expect(screen.getByText(/A new time can only be requested before the visit starts/)).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Request new time' })).toBeNull()
  })

  it('"Request a new time" picks the date in a calendar and explains a day without times', async () => {
    api.getBooking.mockResolvedValue({
      ...pending,
      status: 'CONFIRMED',
      timeline: [{ fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-29T06:00:00Z' }],
    })
    sched.getNewTimeSlots.mockResolvedValue({ date: '2026-12-05', dayStatus: 'DAY_OFF', slots: [] })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b1')

    fireEvent.click(await screen.findByRole('button', { name: 'Request new time' }))
    const dialog = within(document.querySelector('dialog[open]'))
    expect(dialog.queryByLabelText('New date', { selector: 'input' })).toBeNull()
    expect((await dialog.findByRole('button', { name: /^Sun, 6 Dec 2026 – / })).disabled).toBe(true)
    fireEvent.click(dialog.getByRole('button', { name: formatDay('2026-12-05') }))

    expect(await dialog.findByText("The provider doesn't work on this day.")).toBeTruthy()
  })
})
