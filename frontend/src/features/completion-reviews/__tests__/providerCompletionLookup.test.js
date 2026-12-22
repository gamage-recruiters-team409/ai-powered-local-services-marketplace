// Provider's completed card: the booking's earnings (WP07 API) and the customer's review (provider reviews API).
import { describe, expect, it, vi } from 'vitest'

const earnings = vi.hoisted(() => ({ getProviderItemizedEarnings: vi.fn(), getProviderEarningsTransactions: vi.fn() }))
const reviews = vi.hoisted(() => ({ getProviderReviews: vi.fn() }))
vi.mock('../../payments-earnings/services/paymentsEarningsApi', () => earnings)
vi.mock('../api/reviewApi', () => reviews)

import { findBookingEarnings, findBookingReview, formatAmount } from '../api/providerCompletionLookup'

describe('provider completion lookups', () => {
  it('finds the booking amount and the latest payout state', async () => {
    earnings.getProviderItemizedEarnings.mockResolvedValue({
      content: [{ bookingId: 'bk-1', grossAmount: 6500, currency: 'LKR' }], totalPages: 1,
    })
    earnings.getProviderEarningsTransactions.mockResolvedValue({
      content: [
        { bookingId: 'bk-1', eventType: 'EARNING_PENDING', sequenceNumber: 1 },
        { bookingId: 'bk-1', eventType: 'EARNING_HOLD_FROM_PENDING', sequenceNumber: 2 },
        { bookingId: 'bk-2', eventType: 'EARNING_AVAILABLE', sequenceNumber: 3 },
      ],
      totalPages: 1,
    })

    expect(await findBookingEarnings('bk-1')).toEqual({ amountLabel: 'LKR 6,500', payoutStatus: 'ON_HOLD', url: '/provider/earnings' })
  })

  it('returns null when the booking has no earnings or the service fails', async () => {
    earnings.getProviderItemizedEarnings.mockResolvedValue({ content: [], totalPages: 1 })
    expect(await findBookingEarnings('bk-1')).toBeNull()
    earnings.getProviderItemizedEarnings.mockRejectedValue(new Error('offline'))
    expect(await findBookingEarnings('bk-1')).toBeNull()
  })

  it("finds the customer's review of the booking", async () => {
    reviews.getProviderReviews.mockResolvedValue({
      reviews: [{ id: 'r1', bookingId: 'bk-1', customerName: 'Nimal Perera', rating: 5, comment: 'Great', status: 'PUBLISHED' }],
    })
    expect(await findBookingReview('bk-1')).toEqual({ id: 'r1', customerName: 'Nimal Perera', rating: 5, comment: 'Great', status: 'PUBLISHED' })
    expect(await findBookingReview('bk-9')).toBeNull()
    expect(formatAmount('abc')).toBeNull()
  })
})
