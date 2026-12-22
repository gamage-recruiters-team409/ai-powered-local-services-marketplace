import { apiClient } from '../../../shared/services/apiClient'

/*
 * WP05 – customer booking API calls (all paths are under VITE_API_BASE_URL, i.e. /api/v1).
 * The listing (WP03), the public provider profile (WP04) and the customer's saved addresses (WP01) are read
 * through their public endpoints only; this module never changes them.
 */

/** Public listing: title, provider, price, duration, service areas. */
export async function getListing(listingId, signal) {
  const { data } = await apiClient.get(`/listings/${encodeURIComponent(listingId)}`, { signal })
  return data
}

const providerCache = new Map()

/**
 * Provider name and rating for display. Cached per provider for the session; a failure returns null so a page
 * never breaks only because the provider card could not be loaded.
 */
export async function getProviderSummary(providerId) {
  if (!providerId) {
    return null
  }
  if (!providerCache.has(providerId)) {
    const request = apiClient
      .get(`/providers/${encodeURIComponent(providerId)}`)
      .then(({ data }) => ({
        id: providerId,
        name: data?.name ?? null,
        rating: typeof data?.rating === 'number' ? data.rating : null,
        reviewCount: typeof data?.reviewCount === 'number' ? data.reviewCount : null,
      }))
      .catch(() => {
        providerCache.delete(providerId)
        return null
      })
    providerCache.set(providerId, request)
  }
  return providerCache.get(providerId)
}

/** Test helper: forget cached provider names. */
export function clearProviderCache() {
  providerCache.clear()
}

/** Free slots of the provider on one date (yyyy-MM-dd, Sri Lanka time) for a service of the given length. */
export async function getAvailableSlots({ providerId, date, durationMinutes }, signal) {
  const { data } = await apiClient.get('/bookings/available-slots', {
    params: { providerId, date, durationMinutes },
    signal,
  })
  return data
}

/**
 * The provider's closed days between two dates (yyyy-MM-dd, at most 62 days): weekly days off and blocked dates.
 * Booking calendars grey these out so a closed day is never picked.
 */
export async function getClosedDays({ providerId, from, to }, signal) {
  const { data } = await apiClient.get('/bookings/closed-days', { params: { providerId, from, to }, signal })
  return {
    daysOff: Array.isArray(data?.daysOff) ? data.daysOff : [],
    blockedDates: Array.isArray(data?.blockedDates) ? data.blockedDates : [],
  }
}

/** Sends a booking request (status PENDING_PROVIDER). Price and duration are taken from the listing by the server. */
export async function createBooking({ providerId, listingId, slotStart, address, notes }) {
  const { data } = await apiClient.post('/bookings', {
    providerId,
    listingId,
    slotStart,
    addOnIds: [],
    address,
    notes: notes?.trim() ? notes.trim() : null,
  })
  return data
}

/** The logged-in customer's bookings, newest slot first. {@code page} is 0-based. */
/**
 * The customer's bookings, one page ({@code page} is 0-based). With {@code sort}, {@code from} / {@code to}
 * (yyyy-MM-dd) or {@code q} (reference or service) the search endpoint is used; sort "priority" puts what needs
 * action first.
 */
export async function listCustomerBookings({ statuses = [], sort, from, to, q, page = 0, size = 10 } = {}, signal) {
  return listBookings('customer', { statuses, sort, from, to, q, page, size }, signal)
}

/** Bookings per status (for the chip counts), for the same date range and search. */
export async function getCustomerBookingCounts({ from, to, q } = {}, signal) {
  return countBookings('customer', { from, to, q }, signal)
}

/** Shared by the customer and provider lists (WP05 list and search endpoints). */
export async function listBookings(who, { statuses = [], sort, from, to, q, page = 0, size = 10 } = {}, signal) {
  const params = { page, size }
  if (statuses.length > 0) {
    params.status = statuses.join(',')
  }
  const search = Boolean(sort || from || to || q)
  if (sort) params.sort = sort
  if (from) params.from = from
  if (to) params.to = to
  if (q) params.q = q
  const { data } = await apiClient.get(`/bookings/${who}${search ? '/search' : ''}`, { params, signal })
  return data
}

export async function countBookings(who, { from, to, q } = {}, signal) {
  const params = {}
  if (from) params.from = from
  if (to) params.to = to
  if (q) params.q = q
  const { data } = await apiClient.get(`/bookings/${who}/counts`, { params, signal })
  return data && typeof data === 'object' ? data : {}
}

export async function getBooking(bookingId, signal) {
  const { data } = await apiClient.get(`/bookings/${encodeURIComponent(bookingId)}`, { signal })
  return data
}

/** Whether the booking can be cancelled now, and the reasons the customer can choose. */
export async function getCancellationPreview(bookingId, signal) {
  const { data } = await apiClient.get(`/bookings/${encodeURIComponent(bookingId)}/cancellation`, { signal })
  return data
}

/**
 * {@code paidTermsId}: for a paid booking, the {@code paid.termsId} of the preview the user saw. The server checks it
 * against the amounts that apply now and answers 409 CANCELLATION_TERMS_CHANGED if they differ.
 */
export async function cancelBooking(bookingId, { reason, note, paidTermsId = null }) {
  const { data } = await apiClient.post(`/bookings/${encodeURIComponent(bookingId)}/cancel`, {
    reason,
    note: note?.trim() ? note.trim() : null,
    paidTermsId,
  })
  return data
}

/** Saved addresses of the logged-in customer (WP01). Empty list when they cannot be loaded. */
export async function getSavedAddresses(signal) {
  try {
    const { data } = await apiClient.get('/customers/me/addresses', { signal })
    return Array.isArray(data) ? data : []
  } catch (error) {
    if (isRequestCancelled(error)) {
      throw error
    }
    return []
  }
}

/**
 * Sri Lankan districts, flat and sorted. A failed request is thrown (not turned into an empty list), so the
 * booking form can show a retry for its required District field instead of an unusable empty dropdown.
 */
export async function getDistricts(signal) {
  const { data } = await apiClient.get('/locations/districts', { signal })
  const provinces = Array.isArray(data?.provinces) ? data.provinces : []
  return [...new Set(provinces.flatMap((p) => (Array.isArray(p?.districts) ? p.districts : [])))]
    .filter(Boolean)
    .sort((a, b) => a.localeCompare(b))
}

export function isRequestCancelled(error) {
  // apiClient rejects with a normalised Error and keeps the axios error under `originalError` (WP05-DEF-006).
  return [error, error?.originalError].some(
    (e) => e?.name === 'CanceledError' || e?.name === 'AbortError' || e?.code === 'ERR_CANCELED',
  )
}

/**
 * Error from the backend as { status, code, message }. The backend puts the error code in "error"
 * (e.g. SLOT_UNAVAILABLE) and a readable text in "message".
 * Accepts both a raw axios error and the normalised Error that the shared apiClient rejects with, which keeps
 * the axios error under `originalError` (WP05-DEF-006: without this, every coded error showed the generic text).
 */
export function parseBookingError(error) {
  const response = error?.response ?? error?.originalError?.response
  const status = Number(response?.status ?? error?.status ?? 0)
  const body = response?.data
  return {
    status,
    code: typeof body?.error === 'string' ? body.error : null,
    message: typeof body?.message === 'string' && body.message ? body.message : null,
    fieldErrors: Array.isArray(body?.fieldErrors) ? body.fieldErrors : [],
  }
}
