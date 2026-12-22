import { BOOKING_STATUS } from '../config/bookingStatus'
import { RESCHEDULE_RULES, SERIES_DEFAULT_VISITS, SERIES_MIN_VISITS, seriesFrequency } from '../config/scheduling'

/* WP05 – pure helpers for recurring bookings and rescheduling (no React). */

/**
 * Read the repeat choice from URL params ({@code repeat}, {@code visits}). Unknown or out-of-range values mean a
 * one-time booking, so a hand-edited link can never ask for more visits than the limits allow.
 */
export function repeatFromParams(params) {
  const frequency = seriesFrequency(params.get('repeat'))
  if (!frequency) {
    return null
  }
  const visits = Number(params.get('visits'))
  const valid = Number.isInteger(visits) && visits >= SERIES_MIN_VISITS && visits <= frequency.maxVisits
  return { frequency: frequency.value, visits: valid ? visits : Math.min(SERIES_DEFAULT_VISITS, frequency.maxVisits) }
}

/**
 * Whether the viewer may ask for a new time now: a confirmed booking with no open request, moves left, and at
 * least 6 hours before the start. The server checks the same rules again.
 */
export function canRequestNewTime(booking, now = Date.now()) {
  if (!booking || booking.status !== BOOKING_STATUS.CONFIRMED || booking.pendingReschedule) {
    return false
  }
  if ((booking.remainingReschedules ?? 0) <= 0) {
    return false
  }
  const start = new Date(booking.slotStart).getTime()
  return !Number.isNaN(start) && start - now >= RESCHEDULE_RULES.MIN_HOURS_BEFORE_START * 3_600_000
}

/**
 * The visits that will be sent, from the preview and the customer's changes ({@code choices}: index →
 * {skip} or {start, localStart, localEnd} for another time on the same date). A visit that is not free is left out
 * until another time is picked for it.
 */
export function chosenVisits(preview, choices) {
  return (preview?.visits ?? [])
    .map((visit) => {
      const choice = choices[visit.index]
      if (choice?.skip) return null
      if (choice?.start) return { ...visit, slotStart: choice.start, localStart: choice.localStart, localEnd: choice.localEnd }
      return visit.available ? visit : null
    })
    .filter(Boolean)
}

/**
 * A paid (CONFIRMED) booking whose start time has passed but the service was not started. Such a booking does not
 * expire – the customer has paid – so it is shown as "Start time passed" and followed up (WP08 no-show,
 * operations overdue list).
 */
export function startTimePassed(booking, now = Date.now()) {
  if (booking?.status !== 'CONFIRMED' || !booking?.slotStart) {
    return false
  }
  const start = new Date(booking.slotStart).getTime()
  return Number.isFinite(start) && start <= now
}
