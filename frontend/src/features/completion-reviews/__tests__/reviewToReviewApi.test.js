// S09 "To review" with the real API: the reviewable bookings come from GET /reviews/me/to-review and get their
// title and reference from Booking Details (WP05); a booking whose details cannot be read keeps its ID only.
import { describe, expect, it, vi } from 'vitest'

const http = vi.hoisted(() => ({ get: null }))

vi.mock('axios', () => ({
  default: {
    create: () => ({
      get: (...args) => http.get(...args),
      interceptors: { request: { use: () => {} } },
    }),
  },
}))

import * as reviewApi from '../api/reviewApi'

describe('S09 To review (real API)', () => {
  it('lists the reviewable bookings with title, reference and provider name', async () => {
    http.get = vi.fn(async (path) => {
      if (path === '/reviews/me/to-review') {
        return {
          data: [
            { bookingId: 'bk-1', listingId: 'ls-1', providerId: 'p-1', providerName: 'Bright Home Cleaning', completedAt: '2026-12-05T10:00:00Z', reviewableUntil: '2026-12-12T10:00:00Z' },
            { bookingId: 'bk-2', listingId: 'ls-2', providerId: 'p-2', providerName: null, completedAt: '2026-12-04T10:00:00Z', reviewableUntil: '2026-12-11T10:00:00Z' },
          ],
        }
      }
      if (path === '/bookings/bk-1') {
        return { data: { id: 'bk-1', ref: 'BK-2041', serviceTitle: 'Home cleaning' } }
      }
      throw Object.assign(new Error('forbidden'), { response: { status: 403 } })
    })

    expect(reviewApi.supportsToReview).toBe(true)
    const list = await reviewApi.getBookingsToReview()

    expect(list).toEqual([
      { id: 'bk-1', ref: 'BK-2041', title: 'Home cleaning', listingId: 'ls-1', providerId: 'p-1', providerName: 'Bright Home Cleaning', completedAt: '2026-12-05T10:00:00Z', reviewableUntil: '2026-12-12T10:00:00Z' },
      { id: 'bk-2', ref: null, title: null, listingId: 'ls-2', providerId: 'p-2', providerName: null, completedAt: '2026-12-04T10:00:00Z', reviewableUntil: '2026-12-11T10:00:00Z' },
    ])
  })
})
