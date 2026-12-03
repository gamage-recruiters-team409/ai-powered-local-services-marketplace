/*
 * Booking price estimate shown before the request is sent (PR #81 F2).
 *
 * The server is the only source of the final price: when the request is sent it locks
 * priceSnapshot.totalPrice from WP03 getListingPriceSnapshot. That contract (FR-LIST-005) is:
 *   - for BOTH FIXED and HOURLY listings, basePrice covers the listing's whole configured duration (durationMin);
 *   - totalPrice = basePrice + the chosen add-ons (the customer booking form sends no add-ons);
 *   - there is no rate × hours multiplication until WP03/WP05/WP07 agree a variable-duration contract.
 * So for an HOURLY listing basePrice is NOT a per-hour rate here, and the summary must never present it as one.
 * Money is rounded to 2 decimals, half-up, like the server's BigDecimal amounts.
 */

export const PRICING_MODEL = Object.freeze({ FIXED: 'FIXED', HOURLY: 'HOURLY' })

/** 2-decimal half-up rounding that avoids binary float errors (1.005 → 1.01). */
export function roundMoney(value) {
  if (value === null || value === undefined || value === '') {
    return null
  }
  const number = Number(value)
  if (!Number.isFinite(number)) {
    return null
  }
  const sign = number < 0 ? -1 : 1
  return (sign * Math.round(Number(`${Math.abs(number)}e2`))) / 100
}

/**
 * The amount the server will lock for this listing, or null when it cannot be worked out reliably (no price,
 * negative price or no duration). {@code isEstimate} is always true: the server checks and locks the real price.
 */
export function estimateBookingPrice(listing) {
  const base = roundMoney(listing?.basePrice)
  const durationMinutes = Number(listing?.durationMin)
  const pricingModel = listing?.pricingModel === PRICING_MODEL.HOURLY ? PRICING_MODEL.HOURLY : PRICING_MODEL.FIXED
  if (base === null || base < 0 || !Number.isFinite(durationMinutes) || durationMinutes <= 0) {
    return {
      total: null,
      durationMinutes: null,
      pricingModel,
      isEstimate: true,
      platformFee: null,
      commissionRate: null,
    }
  }

  const rate = Number(listing?.commissionRate)
  const commissionRate = Number.isFinite(rate) && rate >= 0 && rate <= 1 ? rate : null
  const platformFee = commissionRate === null ? null : roundMoney(base * commissionRate)

  return {
    total: base,
    durationMinutes,
    pricingModel,
    isEstimate: true,
    platformFee,
    commissionRate,
  }
}
