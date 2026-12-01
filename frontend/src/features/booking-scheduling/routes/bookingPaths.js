/*
 * WP05 customer booking URLs. Other modules link here to start a booking:
 *   bookServicePath(listingId)  →  /customer/book/:listingId   (Select Slot)
 * e.g. the "Book now" / "Request booking" buttons of WP03 listing pages, WP04 provider profile and WP01 favourites.
 */

export const CUSTOMER_BOOKINGS_PATH = '/customer/bookings'

export function bookServicePath(listingId) {
  return `/customer/book/${encodeURIComponent(listingId)}`
}

/** Step 2 – the chosen slot start (UTC ISO) is kept in the URL so a refresh keeps the choice. */
export function bookingFormPath(listingId, slotStart) {
  return `${bookServicePath(listingId)}/details?slot=${encodeURIComponent(slotStart)}`
}

export function bookingDetailsPath(bookingId) {
  return `${CUSTOMER_BOOKINGS_PATH}/${encodeURIComponent(bookingId)}`
}

export function bookingRequestSentPath(bookingId) {
  return `${bookingDetailsPath(bookingId)}/request-sent`
}
