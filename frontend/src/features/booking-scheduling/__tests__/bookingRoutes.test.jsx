// @vitest-environment jsdom

import { describe, expect, it } from 'vitest'

import { CUSTOMER_ACCOUNT_ROUTES, CUSTOMER_PAGE_ROUTES } from '../../../routes/customer/customerRoutes'
import { bookingDetailsPath, bookingFormPath, bookingRequestSentPath, bookServicePath } from '../routes/bookingPaths'

describe('WP05 booking routes', () => {
  it('registers My Bookings and Booking Details in the account area (with the sidebar)', () => {
    const paths = CUSTOMER_ACCOUNT_ROUTES.map((r) => r.path)
    expect(paths).toContain('/customer/bookings')
    expect(paths).toContain('/customer/bookings/:bookingId')
  })

  it('registers the booking flow as customer pages (no sidebar)', () => {
    const paths = CUSTOMER_PAGE_ROUTES.map((r) => r.path)
    expect(paths).toEqual(
      expect.arrayContaining([
        '/customer/book/:listingId',
        '/customer/book/:listingId/details',
        '/customer/bookings/:bookingId/request-sent',
      ]),
    )
  })

  it('builds the links other modules use to start a booking', () => {
    expect(bookServicePath('l 1')).toBe('/customer/book/l%201')
    expect(bookingFormPath('l1', '2026-12-01T04:30:00Z')).toBe('/customer/book/l1/details?slot=2026-12-01T04%3A30%3A00Z')
    expect(bookingDetailsPath('b1')).toBe('/customer/bookings/b1')
    expect(bookingRequestSentPath('b1')).toBe('/customer/bookings/b1/request-sent')
  })
})

describe('WP05 provider routes', () => {
  it('adds Bookings and Availability pages behind the provider guards', async () => {
    const { providerBookingRoutes } = await import('../routes/providerBookingRoutes')
    expect(providerBookingRoutes.children.map((r) => r.path)).toEqual([
      '/provider/bookings',
      '/provider/bookings/:bookingId',
      '/provider/availability',
    ])
  })
})
