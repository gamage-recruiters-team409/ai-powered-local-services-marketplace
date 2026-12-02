import { apiClient } from '../../../shared/services/apiClient'

/* WP05 – recurring bookings, rescheduling and calendar sync API calls (under /api/v1). */

const id = (value) => encodeURIComponent(value)

const address = (a) => ({
  line1: a.line1.trim(),
  line2: a.line2?.trim() || null,
  city: a.city.trim(),
  district: a.district,
  postalCode: a.postalCode?.trim() || null,
})

// ---------- recurring bookings (C-10, UC-13) ----------

/** S09 "Your visits": the generated dates and whether each one is free. Nothing is saved. */
export async function previewSeries({ providerId, listingId, firstSlotStart, frequency, visits }, signal) {
  const { data } = await apiClient.post(
    '/bookings/series/preview',
    { providerId, listingId, addOnIds: [], firstSlotStart, frequency, visits },
    { signal },
  )
  return data
}

/** Create the series: one PENDING_PROVIDER booking per visit, all or nothing. */
export async function createSeries({ providerId, listingId, frequency, visitStarts, address: a, notes }) {
  const { data } = await apiClient.post('/bookings/series', {
    providerId,
    listingId,
    addOnIds: [],
    frequency,
    visitStarts,
    address: address(a),
    notes: notes?.trim() ? notes.trim() : null,
  })
  return data
}

/** S10: totals, status and every visit (customer or provider). */
export async function getSeriesDetails(seriesId, signal) {
  const { data } = await apiClient.get(`/bookings/series/${id(seriesId)}`, { signal })
  return data
}

/** Customer cancels all future (unpaid) visits at once; counts as one cancellation. */
export async function cancelSeries(seriesId, { reason, note }) {
  const { data } = await apiClient.post(`/bookings/series/${id(seriesId)}/cancel`, {
    reason,
    note: note?.trim() ? note.trim() : null,
  })
  return data
}

// ---------- rescheduling (confirmed bookings, customer or provider) ----------

/** Free times on {@code date} for a new time (the booking's own current time is not counted as busy). */
export async function getNewTimeSlots(bookingId, date, signal) {
  const { data } = await apiClient.get(`/bookings/${id(bookingId)}/reschedule/slots`, { params: { date }, signal })
  return data
}

export async function requestReschedule(bookingId, { newSlotStart, note }) {
  const { data } = await apiClient.post(`/bookings/${id(bookingId)}/reschedule`, {
    newSlotStart,
    note: note?.trim() ? note.trim() : null,
  })
  return data
}

export async function approveReschedule(bookingId) {
  const { data } = await apiClient.post(`/bookings/${id(bookingId)}/reschedule/approve`)
  return data
}

export async function rejectReschedule(bookingId) {
  const { data } = await apiClient.post(`/bookings/${id(bookingId)}/reschedule/reject`)
  return data
}

export async function withdrawReschedule(bookingId) {
  const { data } = await apiClient.post(`/bookings/${id(bookingId)}/reschedule/withdraw`)
  return data
}

// ---------- calendar sync (private ICS feed) ----------

/** Whether a private feed link exists. The link itself is returned only when it is created or reset. */
export async function getCalendarSubscription(signal) {
  const { data } = await apiClient.get('/bookings/calendar/subscription', { signal })
  return data
}

/** Creates the private feed link, or replaces it (the old link stops working). Returns url and webcalUrl once. */
export async function createCalendarSubscription() {
  const { data } = await apiClient.post('/bookings/calendar/subscription')
  return data
}

export async function revokeCalendarSubscription() {
  await apiClient.delete('/bookings/calendar/subscription')
}

/** The viewer's bookings as an .ics file (one-off import). */
export async function downloadCalendarFile() {
  const { data } = await apiClient.get('/bookings/calendar/export.ics', { responseType: 'blob' })
  return data
}
