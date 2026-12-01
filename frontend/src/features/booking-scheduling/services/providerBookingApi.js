import { apiClient } from '../../../shared/services/apiClient'

/* WP05 – provider booking, availability and calendar API calls (under /api/v1). */

const id = (value) => encodeURIComponent(value)

/** The logged-in provider's bookings, newest slot first. {@code page} is 0-based. */
export async function listProviderBookings({ statuses = [], page = 0, size = 10 } = {}, signal) {
  const params = { page, size }
  if (statuses.length > 0) {
    params.status = statuses.join(',')
  }
  const { data } = await apiClient.get('/bookings/provider', { params, signal })
  return data
}

/** bookingId → customer short name ("Nimal P."), only for the provider's own bookings. Never throws. */
export async function getCustomerNames(bookingIds, signal) {
  const ids = [...new Set((bookingIds ?? []).filter(Boolean))].slice(0, 50)
  if (ids.length === 0) {
    return {}
  }
  try {
    const { data } = await apiClient.get('/bookings/customer-names', { params: { bookingIds: ids.join(',') }, signal })
    return data && typeof data === 'object' ? data : {}
  } catch (error) {
    if (error?.name === 'CanceledError' || error?.code === 'ERR_CANCELED') {
      throw error
    }
    return {}
  }
}

export async function acceptBooking(bookingId) {
  const { data } = await apiClient.post(`/bookings/${id(bookingId)}/accept`)
  return data
}

export async function declineBooking(bookingId, { reason, note }) {
  const { data } = await apiClient.post(`/bookings/${id(bookingId)}/decline`, {
    reason,
    note: note?.trim() ? note.trim() : null,
  })
  return data
}

/** A recurring request is accepted or declined as a whole series. */
export async function acceptSeries(seriesId) {
  const { data } = await apiClient.post(`/bookings/series/${id(seriesId)}/accept`)
  return data
}

export async function declineSeries(seriesId, { reason, note }) {
  const { data } = await apiClient.post(`/bookings/series/${id(seriesId)}/decline`, {
    reason,
    note: note?.trim() ? note.trim() : null,
  })
  return data
}

export async function getSeries(seriesId, signal) {
  const { data } = await apiClient.get(`/bookings/series/${id(seriesId)}`, { signal })
  return data
}

/** Weekly hours (7 days) and the buffer between bookings. */
export async function getAvailability(signal) {
  const { data } = await apiClient.get('/availability/me', { signal })
  return data
}

export async function updateAvailability({ weeklyHours, bufferMinutes }) {
  const { data } = await apiClient.put('/availability/me', { weeklyHours, bufferMinutes })
  return data
}

export async function getBlockedDates({ from, to } = {}, signal) {
  const { data } = await apiClient.get('/availability/me/blocked-dates', { params: { from, to }, signal })
  return Array.isArray(data) ? data : []
}

export async function deleteBlockedDate(blockedDateId) {
  await apiClient.delete(`/availability/me/blocked-dates/${id(blockedDateId)}`)
}

/** What blocking this date would affect: confirmed bookings, pending requests, payments in progress. */
export async function getBlockDateImpact(date, signal) {
  const { data } = await apiClient.get('/bookings/blocked-dates/impact', { params: { date }, signal })
  return data
}

/** Blocks a date; each confirmed booking needs a decision (KEEP or REQUEST_NEW_TIME with newSlotStart). */
export async function blockDate({ date, reason, note, decisions }) {
  const { data } = await apiClient.post('/bookings/blocked-dates', {
    date,
    reason,
    note: note?.trim() ? note.trim() : null,
    decisions,
  })
  return data
}

/** Free times for moving one booking to another date (used when blocking a date). */
export async function getRescheduleSlots(bookingId, date, signal) {
  const { data } = await apiClient.get(`/bookings/${id(bookingId)}/reschedule/slots`, { params: { date }, signal })
  return data
}

/** Working days, blocked dates and bookings between two dates (max 42 days). */
export async function getCalendar({ from, to }, signal) {
  const { data } = await apiClient.get('/bookings/calendar', { params: { from, to }, signal })
  return data
}
