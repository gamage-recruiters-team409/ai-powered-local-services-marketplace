// @vitest-environment jsdom

import { act, cleanup, fireEvent, screen, waitFor } from '@testing-library/react'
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

import { notifySessionExpired } from '../../../shared/services/apiClient'
import { BOOKING_PAGE_ROUTES } from '../routes/bookingRoutes'
import * as api from '../services/bookingApi'
import { CUSTOMER, LISTING, PROVIDER, renderRoutes, slot } from './testUtils'

/*
 * Regression tests for the Team Lead review of PR #81 (F1, F2, F3, F5, R2).
 * "Today" is Mon 30 Nov 2026, 08:00 in Sri Lanka.
 */
const NOW = new Date('2026-11-30T02:30:00Z')
const OTHER_CUSTOMER = Object.freeze({ id: 'c2', role: 'CUSTOMER', name: 'Sunil Silva' })
const LISTING_2 = Object.freeze({ ...LISTING, id: 'l2', title: 'Garden Care' })

function slotsResponse(date, times) {
  return { providerId: 'p1', date, dayStatus: times.length ? 'WORKING' : 'DAY_OFF', slots: times.map((t) => slot(date, t)) }
}

const chosen = slot('2026-12-01', '10:00')
const formPath = (listingId = 'l1') => `/customer/book/${listingId}/details?slot=${encodeURIComponent(chosen.start)}`

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

async function waitForForm() {
  await screen.findByText('Tue, 1 Dec 2026 · 10:00 AM – 1:00 PM')
}

function notesBox() {
  return screen.getByPlaceholderText(/3-bedroom house/)
}

beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] })
  vi.setSystemTime(NOW)
  api.getListing.mockImplementation(async (id) => (id === 'l2' ? { ...LISTING_2 } : { ...LISTING }))
  api.getProviderSummary.mockResolvedValue({ ...PROVIDER })
  api.getSavedAddresses.mockResolvedValue([])
  api.getDistricts.mockResolvedValue(['Colombo', 'Gampaha', 'Kandy'])
  api.getAvailableSlots.mockImplementation(async ({ date }) => slotsResponse(date, ['10:00', '14:00']))
})

afterEach(() => {
  vi.useRealTimers()
  vi.clearAllMocks()
  window.sessionStorage.clear()
})

describe('F1 – booking drafts belong to one customer and one listing', () => {
  it('does not show customer A’s address and notes to customer B in the same tab', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    fireEvent.change(screen.getByLabelText(/Address line 1/), { target: { value: '7, Lake Drive' } })
    fireEvent.change(notesBox(), { target: { value: 'Gate code 1234' } })
    await waitFor(() => expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toContain('Gate code 1234'))
    cleanup()

    renderRoutes(BOOKING_PAGE_ROUTES, formPath(), { user: OTHER_CUSTOMER })
    await waitForForm()

    expect(screen.getByLabelText(/Address line 1/).value).toBe('')
    expect(notesBox().value).toBe('')
    expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toBeNull()
  })

  it('clears every draft on logout and on session expiry, so the next login starts empty', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    fireEvent.change(notesBox(), { target: { value: 'Gate code 1234' } })
    await waitFor(() => expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).not.toBeNull())
    cleanup()

    // The auth module announces logout on the "auth" BroadcastChannel.
    const authChannel = new BroadcastChannel('auth')
    authChannel.postMessage({ type: 'logout' })
    await waitFor(() => expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toBeNull())
    authChannel.close()

    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    expect(notesBox().value).toBe('')
    fireEvent.change(notesBox(), { target: { value: 'Second visit' } })
    await waitFor(() => expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).not.toBeNull())

    act(() => notifySessionExpired())
    expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toBeNull()
  })

  it('does not carry the form of one listing to another listing', async () => {
    const router = renderRoutes(BOOKING_PAGE_ROUTES, formPath('l1'))
    await waitForForm()
    fireEvent.change(notesBox(), { target: { value: 'For the house cleaning' } })
    await waitFor(() => expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).not.toBeNull())

    await act(() => router.navigate(formPath('l2')))
    await screen.findByRole('link', { name: 'Garden Care' })
    await waitForForm()

    expect(notesBox().value).toBe('')
    expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l2') ?? '').not.toContain('For the house cleaning')
    expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toContain('For the house cleaning')
  })

  it('restores the draft for the same customer after a refresh', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    fireEvent.change(screen.getByLabelText(/Address line 1/), { target: { value: '7, Lake Drive' } })
    fireEvent.change(notesBox(), { target: { value: 'Gate code 1234' } })
    await waitFor(() => expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toContain('Gate code 1234'))
    cleanup()

    renderRoutes(BOOKING_PAGE_ROUTES, formPath(), { user: CUSTOMER })
    await waitForForm()

    expect(screen.getByLabelText(/Address line 1/).value).toBe('7, Lake Drive')
    expect(notesBox().value).toBe('Gate code 1234')
  })

  it('removes the draft after the request is sent', async () => {
    api.createBooking.mockResolvedValueOnce({ id: 'b9', ref: 'BK-1', status: 'PENDING_PROVIDER' })
    api.getBooking.mockResolvedValue({ id: 'b9', ref: 'BK-1', status: 'PENDING_PROVIDER', price: {}, timeline: [] })
    const router = renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    fireEvent.change(screen.getByLabelText(/Address line 1/), { target: { value: '7, Lake Drive' } })
    fireEvent.change(screen.getByLabelText(/^City/), { target: { value: 'Kandy' } })
    fireEvent.change(screen.getByLabelText(/^District/), { target: { value: 'Kandy' } })
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/bookings/b9/request-sent'))
    expect(window.sessionStorage.getItem('wp05.bookingDraft.v2.c1.l1')).toBeNull()
  })
})

describe('F2 – the summary never shows an hourly rate as the total', () => {
  it('shows the fixed price as the estimated total', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()

    expect(screen.getByText('Service price (3 hours)')).toBeTruthy()
    expect(screen.getByText('Estimated total')).toBeTruthy()
    expect(screen.getAllByText('LKR 6,500')).toHaveLength(2)
    expect(screen.queryByText(/\/ hour/)).toBeNull()
  })

  it('explains that an hourly listing price covers the whole (fractional-hour) duration', async () => {
    api.getListing.mockResolvedValue({ ...LISTING, pricingModel: 'HOURLY', basePrice: 2000, durationMin: 90 })
    api.getAvailableSlots.mockResolvedValue({
      ...slotsResponse('2026-12-01', []),
      slots: [{ ...chosen, localEnd: '11:30' }],
    })
    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await screen.findByText('Tue, 1 Dec 2026 · 10:00 AM – 11:30 AM')

    expect(screen.getByText('Service price (1 hour 30 min)')).toBeTruthy()
    expect(screen.getByText('Hourly service – this price covers the full 1 hour 30 min.')).toBeTruthy()
    expect(screen.getAllByText('LKR 2,000')).toHaveLength(2)
    expect(screen.queryByText(/\/ hour/)).toBeNull()
  })

  it('shows the same amount before sending as the price the server locks', async () => {
    const hourly = { ...LISTING, pricingModel: 'HOURLY', basePrice: 2000, durationMin: 180 }
    api.getListing.mockResolvedValue(hourly)
    // Server rule (WP03 getListingPriceSnapshot): totalPrice = basePrice + add-ons (none from this form).
    const serverSnapshot = { basePrice: hourly.basePrice, totalPrice: hourly.basePrice, currency: 'LKR', pricingModel: 'HOURLY' }
    api.createBooking.mockResolvedValueOnce({ id: 'b9', ref: 'BK-9', status: 'PENDING_PROVIDER' })
    api.getBooking.mockResolvedValue({
      id: 'b9',
      ref: 'BK-9',
      status: 'PENDING_PROVIDER',
      listingId: 'l1',
      serviceTitle: hourly.title,
      providerId: 'p1',
      localDate: '2026-12-01',
      localStart: '10:00',
      localEnd: '13:00',
      durationMinutes: 180,
      address: { line1: '7, Lake Drive', city: 'Kandy', district: 'Kandy' },
      price: serverSnapshot,
      timeline: [],
    })

    const router = renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    const estimate = screen.getByText('Estimated total').nextSibling.textContent
    expect(estimate).toBe('LKR 2,000')

    fireEvent.change(screen.getByLabelText(/Address line 1/), { target: { value: '7, Lake Drive' } })
    fireEvent.change(screen.getByLabelText(/^City/), { target: { value: 'Kandy' } })
    fireEvent.change(screen.getByLabelText(/^District/), { target: { value: 'Kandy' } })
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/bookings/b9/request-sent'))
    const total = (await screen.findByText('Total')).nextSibling.textContent
    expect(total).toBe(estimate)
  })
})

describe('F3 – the required district list recovers from a failure', () => {
  it('shows a retry, keeps the typed details, and the request can be sent after the retry', async () => {
    api.getDistricts.mockRejectedValueOnce(new Error('Network Error'))
    api.createBooking.mockResolvedValueOnce({ id: 'b9', ref: 'BK-1', status: 'PENDING_PROVIDER' })
    api.getBooking.mockResolvedValue({ id: 'b9', ref: 'BK-1', status: 'PENDING_PROVIDER', price: {}, timeline: [] })

    const router = renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()
    expect(await screen.findByText('The district list could not be loaded')).toBeTruthy()

    fireEvent.change(screen.getByLabelText(/Address line 1/), { target: { value: '7, Lake Drive' } })
    fireEvent.change(screen.getByLabelText(/^City/), { target: { value: 'Kandy' } })
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))

    await waitFor(() => expect(screen.queryByText('The district list could not be loaded')).toBeNull())
    await screen.findByRole('option', { name: 'Kandy' })
    expect(screen.getByLabelText(/Address line 1/).value).toBe('7, Lake Drive')
    expect(api.getDistricts).toHaveBeenCalledTimes(2)
    expect(api.getSavedAddresses).toHaveBeenCalledTimes(1)

    fireEvent.change(screen.getByLabelText(/^District/), { target: { value: 'Kandy' } })
    fireEvent.click(screen.getByLabelText('I agree to the cancellation policy and Terms'))
    fireEvent.click(screen.getByRole('button', { name: 'Send booking request' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/bookings/b9/request-sent'))
    expect(api.createBooking).toHaveBeenCalledWith(
      expect.objectContaining({ address: expect.objectContaining({ line1: '7, Lake Drive', district: 'Kandy' }) }),
    )
  })

  it('still fills the saved address when only the district request fails', async () => {
    api.getDistricts.mockRejectedValueOnce(new Error('Network Error'))
    api.getSavedAddresses.mockResolvedValue([
      { id: 'a1', label: 'Home', addressLine1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo', isDefault: true },
    ])

    renderRoutes(BOOKING_PAGE_ROUTES, formPath())
    await waitForForm()

    expect(await screen.findByText('The district list could not be loaded')).toBeTruthy()
    await waitFor(() => expect(screen.getByLabelText(/Address line 1/).value).toBe('12, Flower Road'))
    expect(screen.getByLabelText(/^District/).value).toBe('Colombo')
  })
})

describe('F5 – the chosen time always belongs to the current listing, date and availability', () => {
  it('passes the listing context with the chosen slot', async () => {
    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')
    fireEvent.click(await screen.findByRole('button', { name: '10:00 AM' }))
    fireEvent.click(screen.getByRole('button', { name: 'Continue' }))

    await waitFor(() => expect(router.state.location.pathname).toBe('/customer/book/l1/details'))
    expect(router.state.location.state).toEqual({
      slot: chosen,
      context: { listingId: 'l1', providerId: 'p1', durationMinutes: 180 },
    })
  })

  it('drops the selection when the date in the URL changes', async () => {
    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')
    fireEvent.click(await screen.findByRole('button', { name: '10:00 AM' }))
    expect(screen.getByRole('button', { name: 'Continue' }).disabled).toBe(false)

    await act(() => router.navigate('/customer/book/l1?date=2026-12-02'))
    await screen.findByRole('button', { name: '10:00 AM' })

    expect(screen.getByRole('button', { name: 'Continue' }).disabled).toBe(true)
  })

  it('does not allow Continue while the availability for the new date is still loading', async () => {
    const pending = deferred()
    api.getAvailableSlots.mockImplementation(({ date }) =>
      date === '2026-12-02' ? pending.promise : Promise.resolve(slotsResponse(date, ['10:00', '14:00'])),
    )
    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')
    fireEvent.click(await screen.findByRole('button', { name: '10:00 AM' }))

    await act(() => router.navigate('/customer/book/l1?date=2026-12-02'))
    expect(screen.getByRole('button', { name: 'Continue' }).disabled).toBe(true)

    await act(async () => pending.resolve(slotsResponse('2026-12-02', ['10:00'])))
    await screen.findByRole('button', { name: '10:00 AM' })
    expect(screen.getByRole('button', { name: 'Continue' }).disabled).toBe(true)
  })

  it('drops the selection when another listing opens in the same page', async () => {
    const router = renderRoutes(BOOKING_PAGE_ROUTES, '/customer/book/l1?date=2026-12-01')
    fireEvent.click(await screen.findByRole('button', { name: '10:00 AM' }))

    await act(() => router.navigate('/customer/book/l2?date=2026-12-01'))
    await waitFor(() => expect(api.getListing).toHaveBeenCalledWith('l2', expect.anything()))
    await screen.findByRole('button', { name: '10:00 AM' })

    expect(screen.getByRole('button', { name: 'Continue' }).disabled).toBe(true)
  })

  it('checks a handed-over slot from another listing again with the server', async () => {
    api.getAvailableSlots.mockResolvedValue(slotsResponse('2026-12-01', ['14:00']))
    renderRoutes(BOOKING_PAGE_ROUTES, formPath('l1'), {
      state: { slot: chosen, context: { listingId: 'l2', providerId: 'p1', durationMinutes: 180 } },
    })

    expect(await screen.findByText('This time was just booked')).toBeTruthy()
    expect(api.getAvailableSlots).toHaveBeenCalledWith(
      { providerId: 'p1', date: '2026-12-01', durationMinutes: 180 },
      expect.anything(),
    )
    expect(screen.getByRole('button', { name: 'Send booking request' }).disabled).toBe(true)
  })

  it('uses a handed-over slot from the same listing without asking again', async () => {
    renderRoutes(BOOKING_PAGE_ROUTES, formPath('l1'), {
      state: { slot: chosen, context: { listingId: 'l1', providerId: 'p1', durationMinutes: 180 } },
    })

    await waitForForm()
    expect(api.getAvailableSlots).not.toHaveBeenCalled()
  })
})

describe('R2 – Request Sent tells "not found" apart from a temporary failure', () => {
  const path = '/customer/bookings/b9/request-sent'

  it('offers a retry for a temporary failure and does not say the booking is missing', async () => {
    api.getBooking.mockRejectedValueOnce({ response: { status: 503 } }).mockResolvedValueOnce({
      id: 'b9',
      ref: 'BK-20261130-ABC123',
      status: 'PENDING_PROVIDER',
      price: { totalPrice: 6500, currency: 'LKR' },
      timeline: [],
    })
    renderRoutes(BOOKING_PAGE_ROUTES, path, { state: { booking: { id: 'b9', ref: 'BK-20261130-ABC123' } } })

    expect(await screen.findByText('The booking details could not be loaded')).toBeTruthy()
    expect(screen.getByText('Your booking request was sent')).toBeTruthy()
    expect(screen.queryByText('Booking not found')).toBeNull()

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByRole('heading', { name: 'Booking request sent!' })).toBeTruthy()
  })

  it('shows "Booking not found" only for 403/404', async () => {
    api.getBooking.mockRejectedValue({ response: { status: 404, data: { error: 'NOT_FOUND' } } })
    renderRoutes(BOOKING_PAGE_ROUTES, path)

    expect(await screen.findByText('Booking not found')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Try again' })).toBeNull()
  })
})
