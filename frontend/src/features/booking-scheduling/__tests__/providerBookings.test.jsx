// @vitest-environment jsdom

import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../services/providerBookingApi', () => ({
  listProviderBookings: vi.fn(),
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
    api.listProviderBookings.mockResolvedValue(
      page([
        item('r1'),
        item('r2', { localDate: '2026-12-09', slotStart: '2026-12-09T04:30:00Z' }),
        item('r3', { localDate: '2026-12-02', slotStart: '2026-12-02T03:30:00Z', localStart: '09:00' }),
      ]),
    )
    bookingApi.getBooking.mockImplementation(async (id) => ({
      r1: { seriesId: null, responseDeadline: '2026-12-01T05:30:00Z' },
      r2: { seriesId: 's1', responseDeadline: '2026-12-01T14:00:00Z' },
      r3: { seriesId: 's1', responseDeadline: '2026-12-01T14:00:00Z' },
    })[id])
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
    expect(api.listProviderBookings).toHaveBeenCalledWith({ statuses: ['PENDING_PROVIDER'], size: 50 }, expect.anything())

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

describe('My bookings and calendar (provider)', () => {
  it('lists bookings with customer names and filters through the URL', async () => {
    api.listProviderBookings.mockResolvedValue(page([item('b1', { status: 'CONFIRMED' })]))

    const router = renderRoutes(ROUTES, '/provider/bookings?view=list')

    expect(await screen.findByText('Customer b1')).toBeTruthy()
    expect(screen.getByText('Confirmed')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Upcoming' }))
    await waitFor(() => expect(router.state.location.search).toBe('?view=list&filter=upcoming'))
    await waitFor(() =>
      expect(api.listProviderBookings).toHaveBeenLastCalledWith({ statuses: ['CONFIRMED'], page: 0, size: 10 }, expect.anything()),
    )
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
    fireEvent.click(within(document.querySelector('dialog')).getByRole('button', { name: 'Unblock' }))
    await waitFor(() => expect(api.deleteBlockedDate).toHaveBeenCalledWith('x1'))
  })
})
