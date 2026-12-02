// @vitest-environment jsdom

import { afterEach, describe, expect, it } from 'vitest'

import {
  clearAllDrafts,
  clearOtherCustomersDrafts,
  DRAFT_TTL_MS,
  readDraft,
  writeDraft,
} from '../utils/bookingDraft'
import { paymentStateOf } from '../utils/paymentState'
import { estimateBookingPrice, roundMoney } from '../utils/pricing'

afterEach(() => {
  window.sessionStorage.clear()
})

describe('booking draft storage (PR #81 F1)', () => {
  const form = { line1: '12, Flower Road', notes: 'Gate code 1234' }

  it('keeps a draft per customer and listing and gives it back only to the same customer', () => {
    writeDraft('c1', 'l1', form)

    expect(readDraft('c1', 'l1')).toEqual(form)
    expect(readDraft('c2', 'l1')).toBeNull()
    expect(readDraft('c1', 'l2')).toBeNull()
    expect(window.sessionStorage.getItem('wp05.bookingDraft.l1')).toBeNull()
  })

  it('never stores or reads a draft without a signed-in customer', () => {
    writeDraft(null, 'l1', form)
    expect(window.sessionStorage.length).toBe(0)
    expect(readDraft(null, 'l1')).toBeNull()
  })

  it('removes the drafts of other customers and old unscoped drafts', () => {
    writeDraft('c1', 'l1', form)
    writeDraft('c2', 'l1', { line1: 'Other' })
    window.sessionStorage.setItem('wp05.bookingDraft.l1', JSON.stringify(form))
    window.sessionStorage.setItem('unrelated', 'keep')

    clearOtherCustomersDrafts('c2')

    expect(readDraft('c1', 'l1')).toBeNull()
    expect(window.sessionStorage.getItem('wp05.bookingDraft.l1')).toBeNull()
    expect(readDraft('c2', 'l1')).toEqual({ line1: 'Other' })
    expect(window.sessionStorage.getItem('unrelated')).toBe('keep')

    clearAllDrafts()
    expect(readDraft('c2', 'l1')).toBeNull()
    expect(window.sessionStorage.getItem('unrelated')).toBe('keep')
  })

  it('ignores and removes an expired draft', () => {
    const savedAt = Date.parse('2026-11-30T02:30:00Z')
    writeDraft('c1', 'l1', form, savedAt)

    expect(readDraft('c1', 'l1', savedAt + DRAFT_TTL_MS)).toEqual(form)
    expect(readDraft('c1', 'l1', savedAt + DRAFT_TTL_MS + 1)).toBeNull()
    expect(window.sessionStorage.length).toBe(0)
  })

  it('rejects a stored draft whose owner does not match its key', () => {
    window.sessionStorage.setItem(
      'wp05.bookingDraft.v2.c1.l1',
      JSON.stringify({ customerId: 'c2', listingId: 'l1', savedAt: Date.now(), form }),
    )
    expect(readDraft('c1', 'l1')).toBeNull()
  })
})

describe('booking price estimate (PR #81 F2)', () => {
  it('uses the base price as the total for a fixed-price listing', () => {
    expect(estimateBookingPrice({ pricingModel: 'FIXED', basePrice: 6500, durationMin: 180 })).toEqual({
      total: 6500,
      durationMinutes: 180,
      pricingModel: 'FIXED',
      isEstimate: true,
      platformFee: null,
      commissionRate: null,
    })
  })

  it('treats the base price of an hourly listing as the price of its whole duration (WP03 snapshot contract)', () => {
    expect(estimateBookingPrice({ pricingModel: 'HOURLY', basePrice: 2000, durationMin: 180 }).total).toBe(2000)
  })

  it('does not scale fractional-hour durations either', () => {
    expect(estimateBookingPrice({ pricingModel: 'HOURLY', basePrice: 2000, durationMin: 90 })).toMatchObject({
      total: 2000,
      durationMinutes: 90,
      pricingModel: 'HOURLY',
    })
  })

  it('rounds money to 2 decimals half-up', () => {
    expect(roundMoney(1234.565)).toBe(1234.57)
    expect(roundMoney(1.005)).toBe(1.01)
    expect(roundMoney('2500.5')).toBe(2500.5)
    expect(estimateBookingPrice({ pricingModel: 'FIXED', basePrice: 1999.995, durationMin: 60 }).total).toBe(2000)
  })

  it('gives no amount when the price cannot be worked out', () => {
    expect(estimateBookingPrice({ pricingModel: 'FIXED', basePrice: null, durationMin: 60 }).total).toBeNull()
    expect(estimateBookingPrice({ pricingModel: 'HOURLY', basePrice: -5, durationMin: 60 }).total).toBeNull()
    expect(estimateBookingPrice({ pricingModel: 'HOURLY', basePrice: 2000, durationMin: 0 }).total).toBeNull()
    expect(estimateBookingPrice(null).total).toBeNull()
  })
})

describe('payment state on Booking Details (PR #81 F4)', () => {
  const requested = { toStatus: 'PENDING_PROVIDER' }
  const accepted = { toStatus: 'AWAITING_PAYMENT' }
  const paid = { toStatus: 'CONFIRMED' }

  it('says "no charge" only for a booking that was closed before any payment', () => {
    expect(paymentStateOf({ status: 'CANCELLED_BY_CUSTOMER', timeline: [requested, accepted, { toStatus: 'CANCELLED_BY_CUSTOMER' }] }).label).toBe(
      'Not paid – no charge',
    )
    expect(paymentStateOf({ status: 'DECLINED', timeline: [requested, { toStatus: 'DECLINED' }] }).label).toBe(
      'Not paid – no charge',
    )
  })

  it('shows a paid cancellation as paid with the refund still being processed (customer or provider)', () => {
    for (const status of ['CANCELLED_BY_CUSTOMER', 'CANCELLED_BY_PROVIDER']) {
      const state = paymentStateOf({ status, timeline: [requested, accepted, paid, { toStatus: status }] })
      expect(state.label).toBe('Paid – refund being processed')
      expect(state.note).toMatch(/shown in Payments/)
    }
  })

  it('shows settled refunds from the booking status', () => {
    expect(paymentStateOf({ status: 'REFUNDED', timeline: [] }).label).toBe('Refunded')
    expect(paymentStateOf({ status: 'PARTIALLY_REFUNDED' }).label).toBe('Partially refunded')
  })

  it('never claims "not paid" without evidence', () => {
    expect(paymentStateOf({ status: 'CANCELLED_BY_CUSTOMER' }).label).toBe('Payment status not available')
    expect(paymentStateOf({ status: 'CANCELLED_BY_PROVIDER', timeline: [] }).label).toBe('Payment status not available')
    expect(paymentStateOf({ status: 'SOMETHING_NEW' }).label).toBe('Payment status not available')
  })
})
