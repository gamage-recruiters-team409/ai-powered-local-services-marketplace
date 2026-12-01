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
}))

import { BOOKING_PAGE_ROUTES } from '../routes/bookingRoutes'
import * as api from '../services/bookingApi'
import { LISTING, PROVIDER, renderRoutes, slot } from './testUtils'

// "Today" is Mon 30 Nov 2026, 08:00 in Sri Lanka.
const NOW = new Date('2026-11-30T02:30:00Z')

function slotsResponse(date, times) {
  return { providerId: 'p1', date, dayStatus: times.length ? 'WORKING' : 'DAY_OFF', slots: times.map((t) => slot(date, t)) }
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
})

afterEach(() => {
  vi.useRealTimers()
  window.sessionStorage.clear()
})

describe('Select Slot (step 1)', () => {
  it('opens on the first date with free times, groups them, and continues with the chosen slot', async () => {
    api.getAvailableSlots.mockImplementation(async ({ date }) =>
      date === '2026-12-01' ? slotsResponse(date, ['09:00', '13:00', '17:00']) : slotsResponse(date, []),
    )

    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1')

    expect(await screen.findByRole('heading', { name: 'Choose a date & time' })).toBeTruthy()
    // Two availability look-ups run one after another (30 Nov is empty), so allow more time on a busy machine.
    expect(await screen.findByRole('button', { name: '9:00 AM' }, { timeout: 5000 })).toBeTruthy()
    expect(router.state.location.search).toBe('?date=2026-12-01')
    expect(screen.getByText('Morning')).toBeTruthy()
    expect(screen.getByText('Afternoon')).toBeTruthy()
    expect(screen.getByText('Evening')).toBeTruthy()
    expect(api.getAvailableSlots).toHaveBeenCalledWith(
      { providerId: 'p1', date: '2026-11-30', durationMinutes: 180 },
      expect.anything(),
    )

    const continueButton = screen.getByRole('button', { name: 'Continue' })
    expect(continueButton.disabled).toBe(true)

    fireEvent.click(screen.getByRole('button', { name: '1:00 PM' }))
    expect(screen.getByText('1:00 PM – 4:00 PM')).toBeTruthy()
    fireEvent.click(continueButton)

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/book/l1/details'))
    expect(new URLSearchParams(router.state.location.search).get('slot')).toBe(slot('2026-12-01', '13:00').start)
  })

  it('shows the day-off message and jumps to the next available date', async () => {
    api.getAvailableSlots.mockImplementation(async ({ date }) =>
      date === '2026-12-07' ? slotsResponse(date, ['10:00']) : slotsResponse(date, []),
    )

    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-05')

    expect(await screen.findByText('No times available on Sat, 5 Dec')).toBeTruthy()
    expect(screen.getByText("The provider isn't working on this date.")).toBeTruthy()
    fireEvent.click(await screen.findByRole('button', { name: 'See next available: Mon, 7 Dec' }))

    expect(await screen.findByRole('button', { name: '10:00 AM' })).toBeTruthy()
    expect(router.state.location.search).toBe('?date=2026-12-07')
  })

  it('does not allow past dates and explains when the listing is not bookable', async () => {
    api.getListing.mockResolvedValueOnce({ ...LISTING, status: 'PAUSED' })

    renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1')

    expect(await screen.findByText('This service is not taking bookings right now')).toBeTruthy()
    expect(api.getAvailableSlots).not.toHaveBeenCalled()
  })

  it('disables days before today in the calendar', async () => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-11-30', ['15:00']))

    renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-11-30')

    expect((await screen.findByRole('button', { name: 'Sun, 29 Nov 2026' })).disabled).toBe(true)
    expect(screen.getByRole('button', { name: 'Mon, 30 Nov 2026' }).disabled).toBe(false)
  })
})

describe('Booking Form (step 2)', () => {
  const chosen = slot('2026-12-01', '10:00')
  const path = `/customer/book/l1/details?slot=${encodeURIComponent(chosen.start)}`

  beforeEach(() => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['10:00', '14:00']))
  })

  it('reloads the chosen time, fills the default saved address and requires the policy agreement', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, path)

    expect(await screen.findByText('Tue, 1 Dec 2026 · 10:00 AM – 1:00 PM')).toBeTruthy()
    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    expect(screen.getByLabelText(/^City/).value).toBe('Colombo 07')

    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    expect(await screen.findByText('Please agree to the cancellation policy to continue')).toBeTruthy()
    expect(api.createBooking).not.toHaveBeenCalled()
  })

  it('shows field errors for a missing address', async () => {
    api.getSavedAddresses.mockResolvedValueOnce([])
    renderRoutes(BOOKING_PAGE_ROUTES, path)

    await screen.findByText('Tue, 1 Dec 2026 · 10:00 AM – 1:00 PM')
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    expect(await screen.findByText('Please enter your address')).toBeTruthy()
    expect(screen.getByText('Please enter your city')).toBeTruthy()
    expect(screen.getByText('Please choose your district')).toBeTruthy()
    expect(api.createBooking).not.toHaveBeenCalled()
  })

  it('warns (but still allows) a district outside the provider service area', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, path)

    const district = await screen.findByLabelText(/^District/)
    await waitFor(() => expect(district.value).toBe('Colombo'))
    fireEvent.change(district, { target: { value: 'Kandy' } })

    expect(await screen.findByText("Outside the provider's usual service area")).toBeTruthy()
  })

  it('sends the request and opens Request Sent', async () => {
    api.createBooking.mockResolvedValueOnce({ id: 'b9', ref: 'BK-1', status: 'PENDING_PROVIDER' })
    api.getBooking.mockResolvedValue({
      id: 'b9',
      ref: 'BK-20261130-ABC123',
      status: 'PENDING_PROVIDER',
      listingId: 'l1',
      serviceTitle: 'Deep House Cleaning',
      providerId: 'p1',
      localDate: '2026-12-01',
      localStart: '10:00',
      localEnd: '13:00',
      durationMinutes: 180,
      address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
      price: { totalPrice: 6500, currency: 'LKR' },
      responseDeadline: '2026-11-30T14:30:00Z',
      timeline: [],
    })

    const router = renderRoutes(BOOKING_PAGE_ROUTES, path)
    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    fireEvent.change(screen.getByPlaceholderText(/3-bedroom house/), { target: { value: 'Bring a ladder' } })
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/bookings/b9/request-sent'))
    expect(api.createBooking).toHaveBeenCalledWith({
      providerId: 'p1',
      listingId: 'l1',
      slotStart: chosen.start,
      address: { line1: '12, Flower Road', line2: null, city: 'Colombo 07', district: 'Colombo', postalCode: null },
      notes: 'Bring a ladder',
    })
    expect(await screen.findByRole('heading', { name: 'Booking request sent!' })).toBeTruthy()
    expect(screen.getByText('BK-20261130-ABC123')).toBeTruthy()
    expect(screen.getByText('Mon, 30 Nov, 8:00 PM')).toBeTruthy()
  })

  it('keeps the details and offers another time when the slot was just taken (409)', async () => {
    api.createBooking.mockRejectedValueOnce({
      response: { status: 409, data: { error: 'SLOT_UNAVAILABLE', message: 'That time is no longer available' } },
    })
    const router = renderRoutes(BOOKING_PAGE_ROUTES, path)
    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    expect(await screen.findByText('This time was just booked')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Choose another time' }))
    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/book/l1'))
    expect(router.state.location.search).toBe('?date=2026-12-01')
    const saved = JSON.parse(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1'))
    expect(saved).toMatchObject({ customerId: 'c1', listingId: 'l1' })
    expect(saved.form.line1).toBe('12, Flower Road')
  })

  it('explains the pending-request limit for a restricted customer', async () => {
    api.createBooking.mockRejectedValueOnce({
      response: { status: 409, data: { error: 'BOOKING_LIMIT_REACHED', message: 'You can have only 1 pending request' } },
    })
    renderRoutes(BOOKING_PAGE_ROUTES, path)
    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    const alert = await screen.findByText('You already have a pending request')
    expect(within(alert.closest('div').parentElement).getByText('You can have only 1 pending request')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'View pending request' }).getAttribute('href')).toBe(
      '/customer/bookings?tab=pending',
    )
    expect(screen.getByRole('button', { name: 'Send booking request' }).disabled).toBe(true)
  })

  it('shows "just booked" when the time in the link is no longer free', async () => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['14:00']))
    renderRoutes(BOOKING_PAGE_ROUTES, path)

    expect(await screen.findByText('This time was just booked')).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Send booking request' }).disabled).toBe(true)
  })
})
