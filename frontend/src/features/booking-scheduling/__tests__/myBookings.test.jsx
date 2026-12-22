// @vitest-environment jsdom

import { fireEvent, screen, waitFor, within } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'

vi.mock('../services/bookingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  listCustomerBookings: vi.fn(),
  getCustomerBookingCounts: vi.fn(async () => ({})),
  getProviderSummary: vi.fn(),
  getBooking: vi.fn(),
  getCancellationPreview: vi.fn(),
  cancelBooking: vi.fn(),
}))

// Calendar sync has its own tests (scheduling.test.jsx); here it stays off.
vi.mock('../services/schedulingApi', async (importOriginal) => ({
  ...(await importOriginal()),
  getCalendarSubscription: vi.fn(async () => ({ active: false })),
}))

// WP08's card has its own tests; here we only check that Booking Details mounts it with the right props.
vi.mock('../../completion-reviews', () => ({
  ServiceCompletionCard: ({ bookingId, status, role }) => (
    <div data-testid="completion-card">{`${role} ${bookingId} ${status}`}</div>
  ),
}))

import { BOOKING_ACCOUNT_ROUTES } from '../routes/bookingRoutes'
import * as api from '../services/bookingApi'
import { PROVIDER, renderRoutes } from './testUtils'

function item(overrides) {
  return {
    id: 'b1',
    ref: 'BK-20261201-AB12CD',
    status: 'CONFIRMED',
    listingId: 'l1',
    serviceTitle: 'Deep House Cleaning',
    providerId: 'p1',
    localDate: '2026-12-03',
    localStart: '10:00',
    localEnd: '13:00',
    totalPrice: 6500,
    currency: 'LKR',
    ...overrides,
  }
}

function page(content, totalPages = 1) {
  return { content, page: 0, size: 10, totalElements: content.length, totalPages }
}

const WITHDRAW_PREVIEW = {
  bookingId: 'b2',
  canCancel: true,
  withdraw: true,
  countsTowardsLimit: true,
  cancellationsInWindow: 2,
  windowDays: 30,
  warningThreshold: 3,
  reasons: [
    { code: 'CHANGE_OF_PLANS', label: 'Change of plans', noteRequired: false },
    { code: 'OTHER', label: 'Other', noteRequired: true },
  ],
}

beforeEach(() => {
  api.getProviderSummary.mockResolvedValue({ ...PROVIDER })
})

describe('My Bookings', () => {
  it('lists the bookings with status, provider, time, price and the next step', async () => {
    api.listCustomerBookings.mockResolvedValue(
      page([item({ id: 'b1', status: 'AWAITING_PAYMENT' }), item({ id: 'b2', status: 'PENDING_PROVIDER' }), item({ id: 'b3' })]),
    )

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')

    const list = await screen.findByRole('list', { name: 'Bookings' })
    const rows = within(list).getAllByRole('listitem')
    expect(rows).toHaveLength(3)
    expect(within(rows[0]).getByText('Awaiting payment')).toBeTruthy()
    expect(within(rows[0]).getByText('Provider accepted – pay to confirm')).toBeTruthy()
    expect(within(rows[1]).getByText('Waiting for the provider to respond')).toBeTruthy()
    expect(within(rows[2]).getByText('Thu, 3 Dec · 10:00 AM – 1:00 PM')).toBeTruthy()
    expect(within(rows[2]).getByText('LKR 6,500')).toBeTruthy()
    expect(await within(rows[2]).findByText('Kamal Services · BK-20261201-AB12CD')).toBeTruthy()
    expect(within(rows[0]).getByRole('button', { name: 'Withdraw' })).toBeTruthy()
    expect(within(rows[2]).queryByRole('button', { name: 'Withdraw' })).toBeNull()
  })

  it('filters by tab through the URL and asks the server for those statuses', async () => {
    api.listCustomerBookings.mockResolvedValue(page([]))

    const router = renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')
    expect(await screen.findByText('No bookings yet')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: /^Upcoming/ }))

    expect(await screen.findByText('No upcoming bookings')).toBeTruthy()
    expect(router.state.location.search).toBe('?tab=upcoming')
    expect(api.listCustomerBookings).toHaveBeenLastCalledWith(
      {
        statuses: ['CONFIRMED', 'IN_PROGRESS', 'COMPLETION_PENDING'],
        sort: 'priority',
        from: null,
        to: null,
        q: null,
        page: 0,
        size: 10,
      },
      expect.anything(),
    )
    expect(screen.getByRole('link', { name: 'Find services' }).getAttribute('href')).toBe('/search')
  })

  it('shows an error with a retry', async () => {
    api.listCustomerBookings.mockRejectedValueOnce(new Error('Network Error')).mockResolvedValueOnce(page([item({})]))

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')

    expect(await screen.findByText('Your bookings could not be loaded')).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))
    expect(await screen.findByText('Deep House Cleaning')).toBeTruthy()
  })

  it('withdraws a pending request: reason required, warning near the limit, list reloads', async () => {
    api.listCustomerBookings
      .mockResolvedValueOnce(page([item({ id: 'b2', status: 'PENDING_PROVIDER' })]))
      .mockResolvedValueOnce(page([item({ id: 'b2', status: 'CANCELLED_BY_CUSTOMER' })]))
    api.getCancellationPreview.mockResolvedValue(WITHDRAW_PREVIEW)
    api.cancelBooking.mockResolvedValue({ bookingId: 'b2', status: 'CANCELLED_BY_CUSTOMER' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')
    fireEvent.click(await screen.findByRole('button', { name: 'Withdraw' }))

    expect(await screen.findByText('Withdraw this request?')).toBeTruthy()
    const dialog = within(document.querySelector('dialog'))
    expect(await dialog.findByText('This will be 3 cancellations in the last 30 days')).toBeTruthy()

    fireEvent.click(dialog.getByRole('button', { name: 'Withdraw', exact: true }))
    expect(await screen.findByText('Please choose a reason')).toBeTruthy()
    expect(api.cancelBooking).not.toHaveBeenCalled()

    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'OTHER' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Withdraw', exact: true }))
    expect(await screen.findByText('Please add a short note')).toBeTruthy()

    fireEvent.change(screen.getByPlaceholderText('A short note for the provider…'), { target: { value: 'Moving house' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Withdraw', exact: true }))

    await waitFor(() => expect(api.cancelBooking).toHaveBeenCalledWith('b2', { reason: 'OTHER', note: 'Moving house', paidTermsId: null }))
    expect(await screen.findByText('Request withdrawn. There is no charge.')).toBeTruthy()
    const list = await screen.findByRole('list', { name: 'Bookings' })
    expect(await within(list).findByText('Cancelled')).toBeTruthy()
    expect(within(list).queryByRole('button', { name: 'Withdraw' })).toBeNull()
  })

  it('goes back to the last existing page after withdrawing the only booking on a later page (R1)', async () => {
    api.listCustomerBookings.mockImplementation(async ({ page: index }) => {
      if (api.cancelBooking.mock.calls.length === 0) {
        return { ...page([item({ id: index === 1 ? 'b11' : 'b1', status: 'PENDING_PROVIDER' })], 2), page: index }
      }
      // After the withdrawal the pending tab has only one page left.
      return index === 1
        ? { content: [], page: 1, size: 10, totalElements: 10, totalPages: 1 }
        : { ...page([item({ id: 'b1', status: 'PENDING_PROVIDER' })], 1), page: 0 }
    })
    api.getCancellationPreview.mockResolvedValue({ ...WITHDRAW_PREVIEW, bookingId: 'b11', cancellationsInWindow: 0 })
    api.cancelBooking.mockResolvedValue({ bookingId: 'b11', status: 'CANCELLED_BY_CUSTOMER' })

    const router = renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings?tab=pending&page=2')
    fireEvent.click(await screen.findByRole('button', { name: 'Withdraw' }))
    const dialog = within(document.querySelector('dialog'))
    fireEvent.change(await dialog.findByLabelText(/^Reason/), { target: { value: 'CHANGE_OF_PLANS' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Withdraw', exact: true }))

    await waitFor(() => expect(router.state.location.search).toBe('?tab=pending'))
    // The page-1 request starts after the URL change has rendered, so wait for it too.
    await waitFor(() =>
      expect(api.listCustomerBookings).toHaveBeenLastCalledWith(
        expect.objectContaining({ statuses: ['PENDING_PROVIDER', 'AWAITING_PAYMENT'], sort: 'priority', page: 0, size: 10 }),
        expect.anything(),
      ),
    )
    expect(await screen.findByRole('list', { name: 'Bookings' })).toBeTruthy()
    expect(screen.queryByText('No pending requests')).toBeNull()
  })
})

describe('My Bookings – counts, status split, search, dates and sort', () => {
  it('shows counts on the chips and splits Pending into awaiting payment and waiting for the provider', async () => {
    api.getCustomerBookingCounts.mockResolvedValue({ PENDING_PROVIDER: 2, AWAITING_PAYMENT: 1, CONFIRMED: 4, EXPIRED: 3 })
    api.listCustomerBookings.mockResolvedValue(page([item({ id: 'b1', status: 'AWAITING_PAYMENT' })]))

    const router = renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings?tab=pending')

    expect(await screen.findByRole('button', { name: 'All 10' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Pending 3' })).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Cancelled 3' })).toBeTruthy()
    fireEvent.click(screen.getByRole('button', { name: 'Awaiting payment 1' }))

    await waitFor(() => expect(router.state.location.search).toBe('?tab=pending&sub=payment'))
    await waitFor(() =>
      expect(api.listCustomerBookings).toHaveBeenLastCalledWith(
        expect.objectContaining({ statuses: ['AWAITING_PAYMENT'] }),
        expect.anything(),
      ),
    )
  })

  it('searches, filters by date range and sorts through the URL; counts follow the search', async () => {
    api.listCustomerBookings.mockResolvedValue(page([]))

    const router = renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')
    expect(await screen.findByText('No bookings yet')).toBeTruthy()

    fireEvent.change(screen.getByLabelText('Search bookings'), { target: { value: 'Cleaning' } })
    fireEvent.click(screen.getByRole('button', { name: 'Search' }))
    await waitFor(() => expect(router.state.location.search).toBe('?q=Cleaning'))
    fireEvent.change(screen.getByLabelText('From'), { target: { value: '2026-12-01' } })
    fireEvent.change(screen.getByLabelText('To'), { target: { value: '2026-12-31' } })
    fireEvent.change(screen.getByLabelText('Sort'), { target: { value: 'date_asc' } })

    await waitFor(() =>
      expect(router.state.location.search).toBe('?sort=date_asc&from=2026-12-01&to=2026-12-31&q=Cleaning'),
    )
    await waitFor(() =>
      expect(api.listCustomerBookings).toHaveBeenLastCalledWith(
        { statuses: [], sort: 'date_asc', from: '2026-12-01', to: '2026-12-31', q: 'Cleaning', page: 0, size: 10 },
        expect.anything(),
      ),
    )
    expect(api.getCustomerBookingCounts).toHaveBeenLastCalledWith(
      { from: '2026-12-01', to: '2026-12-31', q: 'Cleaning' },
      expect.anything(),
    )
    expect(await screen.findByText('No bookings match')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Clear filters' }))
    await waitFor(() => expect(router.state.location.search).toBe('?sort=date_asc'))
  })

  it('marks a paid booking whose start time has passed and a recurring visit', async () => {
    api.listCustomerBookings.mockResolvedValue(
      page([item({ id: 'b1', status: 'CONFIRMED', slotStart: '2020-01-01T04:30:00Z', seriesId: 's1' })]),
    )

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings')

    expect(await screen.findByText('Start time passed – the service has not been started')).toBeTruthy()
    expect(screen.getByText('Recurring')).toBeTruthy()
  })
})

describe('Booking Details', () => {
  const base = {
    id: 'b3',
    ref: 'BK-20261125-IJ56KL',
    viewerRole: 'CUSTOMER',
    listingId: 'l1',
    serviceTitle: 'Deep House Cleaning',
    providerId: 'p1',
    localDate: '2026-12-05',
    localStart: '14:00',
    localEnd: '17:00',
    durationMinutes: 180,
    slotStart: '2026-12-05T08:30:00Z',
    addressVisible: true,
    address: { line1: '12, Flower Road', city: 'Colombo 07', district: 'Colombo' },
    notes: 'Bring a ladder',
    price: { totalPrice: 6500, currency: 'LKR' },
    timeline: [
      { fromStatus: null, toStatus: 'PENDING_PROVIDER', changedAt: '2026-11-28T03:30:00Z' },
      { fromStatus: 'PENDING_PROVIDER', toStatus: 'AWAITING_PAYMENT', changedAt: '2026-11-28T05:50:00Z' },
    ],
  }

  it('shows the payment deadline, the information and the remaining steps for an accepted request', async () => {
    api.getBooking.mockResolvedValue({ ...base, status: 'AWAITING_PAYMENT', paymentDueAt: '2026-11-29T05:50:00Z' })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b3')

    expect(await screen.findByText('Kamal Services accepted!')).toBeTruthy()
    expect(screen.getByText('Sun, 29 Nov, 11:20 AM')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Pay now' }).getAttribute('href')).toBe('/customer/payments/checkout/b3')
    expect(screen.getByRole('link', { name: 'Message provider' }).getAttribute('href')).toBe('/customer/messages/b3')
    expect(screen.getByText('12, Flower Road, Colombo 07, Colombo')).toBeTruthy()
    expect(screen.getByText('2:00 PM – 5:00 PM (3 hours)')).toBeTruthy()
    expect(screen.getByText('Accepted by provider')).toBeTruthy()
    expect(screen.getByText('28 Nov, 11:20 AM')).toBeTruthy()
    expect(screen.getByText('Payment received – booking confirmed')).toBeTruthy()
    expect(screen.getAllByRole('button', { name: 'Withdraw request' }).length).toBeGreaterThan(0)
  })

  it('cancels a paid booking: shows the refund first, then confirms and reloads (I-01, BR-006)', async () => {
    const confirmed = {
      ...base,
      status: 'CONFIRMED',
      timeline: [...base.timeline, { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-28T06:00:00Z' }],
    }
    api.getBooking.mockResolvedValue(confirmed)
    api.getCancellationPreview.mockResolvedValue({
      bookingId: 'b3',
      party: 'CUSTOMER',
      canCancel: true,
      unavailableCode: null,
      withdraw: false,
      countsTowardsLimit: true,
      cancellationsInWindow: 0,
      windowDays: 30,
      warningThreshold: 3,
      reasons: [{ code: 'CHANGE_OF_PLANS', label: 'Change of plans', noteRequired: false }],
      paid: { basisAmount: 6500, currency: 'LKR', refundPercent: 50, refundAmount: 3250, penaltyPercent: 0, penaltyAmount: 0, afterStart: false, termsId: 'terms-50' },
    })
    api.cancelBooking.mockResolvedValue({
      bookingId: 'b3',
      status: 'CANCELLED_BY_CUSTOMER',
      paid: { basisAmount: 6500, currency: 'LKR', refundPercent: 50, refundAmount: 3250, penaltyPercent: 0, penaltyAmount: 0, afterStart: false },
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b3')

    expect(await screen.findByText('Paid')).toBeTruthy()
    expect(screen.getByTestId('completion-card').textContent).toBe('CUSTOMER b3 CONFIRMED')
    fireEvent.click(screen.getByRole('button', { name: 'Cancel booking' }))

    const dialog = within(await screen.findByRole('dialog'))
    expect(await dialog.findByText('Your refund')).toBeTruthy()
    expect(dialog.getByText('LKR 3,250 (50%)')).toBeTruthy()
    expect(dialog.getByText('The refund depends on how long before the start you cancel.')).toBeTruthy()

    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'CHANGE_OF_PLANS' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel booking' }))

    await waitFor(() => expect(api.cancelBooking).toHaveBeenCalledWith('b3', { reason: 'CHANGE_OF_PLANS', note: null, paidTermsId: 'terms-50' }),
    )
    expect(await screen.findByText('Booking cancelled. LKR 3,250 will be refunded to you.')).toBeTruthy()
  })

  it('PR #90 F2: refund changed before confirming → nothing cancelled, new amounts shown, confirmed again', async () => {
    api.getBooking.mockResolvedValue({
      ...base,
      status: 'CONFIRMED',
      timeline: [...base.timeline, { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-28T06:00:00Z' }],
    })
    const preview = (paid) => ({
      bookingId: 'b3',
      party: 'CUSTOMER',
      canCancel: true,
      withdraw: false,
      countsTowardsLimit: true,
      cancellationsInWindow: 0,
      windowDays: 30,
      warningThreshold: 3,
      reasons: [{ code: 'CHANGE_OF_PLANS', label: 'Change of plans', noteRequired: false }],
      paid: { basisAmount: 6500, currency: 'LKR', penaltyPercent: 0, penaltyAmount: 0, afterStart: false, ...paid },
    })
    api.getCancellationPreview
      .mockResolvedValueOnce(preview({ refundPercent: 100, refundAmount: 6500, termsId: 'terms-100' }))
      .mockResolvedValue(preview({ refundPercent: 50, refundAmount: 3250, termsId: 'terms-50' }))
    api.cancelBooking
      .mockRejectedValueOnce({ response: { status: 409, data: { error: 'CANCELLATION_TERMS_CHANGED' } } })
      .mockResolvedValue({ bookingId: 'b3', status: 'CANCELLED_BY_CUSTOMER', paid: { refundAmount: 3250, currency: 'LKR' } })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b3')
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }))
    const dialog = within(await screen.findByRole('dialog'))
    expect(await dialog.findByText('LKR 6,500 (100%)')).toBeTruthy()
    fireEvent.change(dialog.getByLabelText(/^Reason/), { target: { value: 'CHANGE_OF_PLANS' } })
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel booking' }))

    expect(await dialog.findByText('The amounts have changed')).toBeTruthy()
    expect(await dialog.findByText('LKR 3,250 (50%)')).toBeTruthy()
    expect(api.cancelBooking).toHaveBeenNthCalledWith(1, 'b3', { reason: 'CHANGE_OF_PLANS', note: null, paidTermsId: 'terms-100' })
    expect(screen.queryByText(/Booking cancelled/)).toBeNull()

    // The reason is kept; confirming now uses the new terms.
    fireEvent.click(dialog.getByRole('button', { name: 'Cancel booking' }))
    await waitFor(() =>
      expect(api.cancelBooking).toHaveBeenNthCalledWith(2, 'b3', { reason: 'CHANGE_OF_PLANS', note: null, paidTermsId: 'terms-50' }),
    )
    expect(await screen.findByText('Booking cancelled. LKR 3,250 will be refunded to you.')).toBeTruthy()
  })

  it('warns that there is no refund after the start and points to the no-show report', async () => {
    api.getBooking.mockResolvedValue({
      ...base,
      status: 'IN_PROGRESS',
      timeline: [...base.timeline, { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-28T06:00:00Z' }],
    })
    api.getCancellationPreview.mockResolvedValue({
      bookingId: 'b3',
      party: 'CUSTOMER',
      canCancel: true,
      withdraw: false,
      countsTowardsLimit: true,
      cancellationsInWindow: 0,
      windowDays: 30,
      warningThreshold: 3,
      reasons: [{ code: 'CHANGE_OF_PLANS', label: 'Change of plans', noteRequired: false }],
      paid: { basisAmount: 6500, currency: 'LKR', refundPercent: 0, refundAmount: 0, penaltyPercent: 0, penaltyAmount: 0, afterStart: true },
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b3')
    fireEvent.click(await screen.findByRole('button', { name: 'Cancel booking' }))

    expect(await screen.findByText('The service time has already started')).toBeTruthy()
    expect(screen.getByText('LKR 0 (0%)')).toBeTruthy()
    expect(screen.getByText(/report a no-show in the Service Completion section/)).toBeTruthy()
  })

  it('offers "Book again" after a cancellation', async () => {
    api.getBooking.mockResolvedValue({
      ...base,
      status: 'CANCELLED_BY_PROVIDER',
      timeline: [
        ...base.timeline,
        { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CANCELLED_BY_PROVIDER', changedAt: '2026-11-28T06:00:00Z', reason: 'Emergency' },
      ],
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b3')

    expect(await screen.findByText('Kamal Services cancelled this booking on 28 Nov.')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Book again' }).getAttribute('href')).toBe('/customer/book/l1')
    expect(screen.getByText('Emergency')).toBeTruthy()
    expect(screen.queryByText('Service in progress')).toBeNull()
    expect(screen.getByText('Not paid – no charge')).toBeTruthy()
  })

  it('does not say "Not paid" for a booking cancelled after payment (F4)', async () => {
    api.getBooking.mockResolvedValue({
      ...base,
      status: 'CANCELLED_BY_CUSTOMER',
      timeline: [
        ...base.timeline,
        { fromStatus: 'AWAITING_PAYMENT', toStatus: 'CONFIRMED', changedAt: '2026-11-28T06:00:00Z' },
        { fromStatus: 'CONFIRMED', toStatus: 'CANCELLED_BY_CUSTOMER', changedAt: '2026-11-29T06:00:00Z', reason: 'Change of plans' },
      ],
    })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/b3')

    expect(await screen.findByText('Paid – refund being processed')).toBeTruthy()
    expect(screen.getByText(/shown in Payments once it is processed/)).toBeTruthy()
    expect(screen.queryByText(/^Not paid/)).toBeNull()
  })

  it('shows "Booking not found" for a booking of someone else', async () => {
    api.getBooking.mockRejectedValue({ response: { status: 403, data: { error: 'FORBIDDEN' } } })

    renderRoutes(BOOKING_ACCOUNT_ROUTES, '/customer/bookings/other')

    expect(await screen.findByText('Booking not found')).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Back to My Bookings' }).getAttribute('href')).toBe('/customer/bookings')
  })
})
