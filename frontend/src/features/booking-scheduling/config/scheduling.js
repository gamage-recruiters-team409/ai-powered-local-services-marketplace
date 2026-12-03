/* WP05 – recurring bookings (C-10), rescheduling and calendar sync settings for the UI. The server checks every rule. */

/**
 * How often a recurring booking repeats. {@code maxVisits} keeps the choice inside the agreed limits
 * (at most 8 visits, all within 3 months of the first): every 2 weeks fits 7 visits, monthly fits 4.
 */
export const SERIES_FREQUENCIES = Object.freeze([
  { value: 'WEEKLY', label: 'Weekly', maxVisits: 8 },
  { value: 'EVERY_2_WEEKS', label: 'Every 2 weeks', maxVisits: 7 },
  { value: 'MONTHLY', label: 'Monthly', maxVisits: 4 },
])

export const SERIES_MIN_VISITS = 2
export const SERIES_DEFAULT_VISITS = 4

export function seriesFrequency(value) {
  return SERIES_FREQUENCIES.find((f) => f.value === value) ?? null
}

/** Customer reasons for cancelling the future visits of a series (same list as the single-booking pop-up, S06). */
export const CUSTOMER_CANCEL_REASONS = Object.freeze([
  { code: 'CHANGE_OF_PLANS', label: 'Change of plans', noteRequired: false },
  { code: 'FOUND_ANOTHER_PROVIDER', label: 'Found another provider', noteRequired: false },
  { code: 'BOOKED_BY_MISTAKE', label: 'Booked by mistake', noteRequired: false },
  { code: 'OTHER', label: 'Other', noteRequired: true },
])

export const SERIES_STATUS_LABELS = Object.freeze({
  ACTIVE: 'Active',
  COMPLETED: 'Completed',
  CANCELLED: 'Cancelled',
  DECLINED: 'Declined',
})

/** Reschedule rules (BR, enforced by the server): a request at least 6 h before the start, at most 2 moves. */
export const RESCHEDULE_RULES = Object.freeze({
  MIN_HOURS_BEFORE_START: 6,
  NOTE_MAX: 300,
})

export const RESCHEDULE_ERRORS = Object.freeze({
  RESCHEDULE_SLOT_UNAVAILABLE: 'That time was just taken. Please choose another time.',
  RESCHEDULE_SAME_TIME: 'Choose a time that is different from the current one.',
  RESCHEDULE_TOO_LATE: 'A new time can be requested only up to 6 hours before the start.',
  RESCHEDULE_LIMIT_REACHED: 'This booking has already been moved the maximum number of times.',
  RESCHEDULE_ALREADY_PENDING: 'There is already a request for a new time. Refresh the page to see it.',
  RESCHEDULE_REQUEST_EXPIRED: 'This request has expired. Refresh the page.',
  RESCHEDULE_NOT_ALLOWED: 'This booking cannot be moved now.',
  NO_PENDING_RESCHEDULE: 'This request has already been answered. Refresh the page.',
  RESCHEDULE_REQUEST_CHANGED: 'This request for a new time has changed. Showing the current request.',
  BOOKING_UPDATE_CONFLICT: 'This booking has just changed. Refresh the page.',
  BOOKING_BUSY: 'This booking is changing right now. Please try again.',
})

/** Google Calendar "add by URL" link for a private feed (webcal://…); Google refreshes it on its own schedule. */
export function googleCalendarLink(webcalUrl) {
  return `https://calendar.google.com/calendar/render?cid=${encodeURIComponent(webcalUrl)}`
}
