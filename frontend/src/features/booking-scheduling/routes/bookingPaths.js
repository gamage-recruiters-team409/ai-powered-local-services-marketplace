/*
 * WP05 customer booking URLs. Other modules link here to start a booking:
 *   bookServicePath(listingId)  →  /customer/book/:listingId   (Select Slot)
 * e.g. the "Book now" / "Request booking" buttons of WP03 listing pages, WP04 provider profile and WP01 favourites.
 */

export const CUSTOMER_BOOKINGS_PATH = '/customer/bookings'

export function bookServicePath(listingId) {
  return `/customer/book/${encodeURIComponent(listingId)}`
}

/**
 * Step 2 – the chosen slot start (UTC ISO) is kept in the URL so a refresh keeps the choice. A recurring booking
 * also keeps its frequency and number of visits ({@code repeat}, {@code visits}).
 */
export function bookingFormPath(listingId, slotStart, repeat = null) {
  const params = new URLSearchParams({ slot: slotStart })
  if (repeat?.frequency) {
    params.set('repeat', repeat.frequency)
    params.set('visits', String(repeat.visits))
  }
  return `${bookServicePath(listingId)}/details?${params.toString()}`
}

export function bookingDetailsPath(bookingId) {
  return `${CUSTOMER_BOOKINGS_PATH}/${encodeURIComponent(bookingId)}`
}

export function bookingRequestSentPath(bookingId) {
  return `${bookingDetailsPath(bookingId)}/request-sent`
}

/** Recurring booking details (S10). */
export function seriesDetailsPath(seriesId) {
  return `${CUSTOMER_BOOKINGS_PATH}/series/${encodeURIComponent(seriesId)}`
}

/** Public provider profile (WP04); {@code tab} opens one section, e.g. "reviews". */
export function providerProfilePath(providerId, tab = null) {
  const base = `/providers/${encodeURIComponent(providerId)}`
  return tab ? `${base}?tab=${encodeURIComponent(tab)}` : base
}

/** Search results for one category (WP04), as the Categories page links them. */
export function categorySearchPath(categoryId, categoryName) {
  const params = new URLSearchParams({ category: categoryId })
  if (categoryName) params.set('q', categoryName)
  return `/search?${params.toString()}`
}
