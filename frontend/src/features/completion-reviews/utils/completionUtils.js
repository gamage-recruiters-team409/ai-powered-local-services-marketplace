/**
 * WP08 – helpers for the Service Completion UI.
 * All times are shown in Sri Lanka time (Asia/Colombo).
 */

export const TIME_ZONE = 'Asia/Colombo'
export const AUTO_CONFIRM_HOURS = 48
export const PAYOUT_RELEASE_HOURS = 72
export const NOTE_MAX_LENGTH = 500
export const MAX_PHOTOS = 5
export const MAX_PHOTO_BYTES = 5 * 1024 * 1024
/** A no-show can be reported this many minutes after the booking start time (backend NO_SHOW_GRACE). */
export const NO_SHOW_GRACE_MINUTES = 120
/** Raise Issue: the backend accepts a reason of 10–500 characters ("<reason>: <description>"). */
export const ISSUE_REASON_MAX_LENGTH = 500
export const ISSUE_DESCRIPTION_MIN_LENGTH = 10
export const ISSUE_DESCRIPTION_MAX_LENGTH = 450
/** Response time for the other party once a dispute is opened (shown in S05 / S06). */
export const DISPUTE_RESPONSE_HOURS = 72

/** Reasons offered in the Raise Issue form (S05). */
export const ISSUE_REASONS = [
  { value: 'NOT_COMPLETED', label: 'Work was not completed' },
  { value: 'POOR_QUALITY', label: 'Poor quality of work' },
  { value: 'DAMAGE', label: 'Damage to my property' },
  { value: 'DIFFERENT_SERVICE', label: 'Different from what was booked' },
  { value: 'OTHER', label: 'Other' },
]
const ALLOWED_PHOTO_TYPES = ['image/jpeg', 'image/png']
const ALLOWED_PHOTO_EXTENSIONS = ['jpg', 'jpeg', 'png']

const HOUR_MS = 60 * 60 * 1000

/** Booking statuses handled by the completion section, with their badge label and colour. */
export const COMPLETION_STATUS = {
  CONFIRMED: { label: 'Confirmed', tone: 'teal' },
  IN_PROGRESS: { label: 'In Progress', tone: 'indigo' },
  COMPLETION_PENDING: { label: 'Awaiting Confirmation', tone: 'amber' },
  COMPLETED: { label: 'Completed', tone: 'green' },
  DISPUTED: { label: 'Disputed', tone: 'red' },
  REFUNDED: { label: 'Refunded', tone: 'red' },
  PARTIALLY_REFUNDED: { label: 'Partially Refunded', tone: 'amber' },
}

/** Booking statuses that can follow a resolved dispute (admin decision, WP09). */
export const DISPUTE_OUTCOME_STATUSES = ['COMPLETED', 'REFUNDED', 'PARTIALLY_REFUNDED']

export const STEPS = ['Confirmed', 'Started', 'Marked done', 'Completed']

/**
 * Stepper state for a booking status.
 * Returns { current, done, error }: `done` = number of finished steps, `current` = active step index.
 */
export function stepState(status) {
  switch (status) {
    case 'CONFIRMED':
      return { done: 0, current: 0, error: null }
    case 'IN_PROGRESS':
      return { done: 1, current: 1, error: null }
    case 'COMPLETION_PENDING':
      return { done: 2, current: 2, error: null }
    case 'DISPUTED':
    case 'REFUNDED':
    case 'PARTIALLY_REFUNDED':
      return { done: 2, current: 2, error: 2 }
    case 'COMPLETED':
      return { done: 4, current: 3, error: null }
    default:
      return { done: 0, current: -1, error: null }
  }
}

const toDate = (value) => (value instanceof Date ? value : new Date(value))

function parts(value, options) {
  return new Intl.DateTimeFormat('en-GB', { timeZone: TIME_ZONE, ...options }).format(toDate(value))
}

/** "10:05" */
export function formatTime(value) {
  return value ? parts(value, { hour: '2-digit', minute: '2-digit', hour12: false }) : ''
}

/** "Tue, 20 Oct 2026" */
export function formatDate(value) {
  return value ? parts(value, { weekday: 'short', day: 'numeric', month: 'short', year: 'numeric' }) : ''
}

/** "Tue, 20 Oct 2026 · 10:05" */
export function formatDateTime(value) {
  return value ? `${formatDate(value)} · ${formatTime(value)}` : ''
}

/** "23 Oct 2026" */
export function formatShortDate(value) {
  return value ? parts(value, { day: 'numeric', month: 'short', year: 'numeric' }) : ''
}

function sameDay(a, b) {
  return parts(a, { year: 'numeric', month: '2-digit', day: '2-digit' })
    === parts(b, { year: 'numeric', month: '2-digit', day: '2-digit' })
}

/**
 * Modal subtitle such as "Booking #BK-1024 · Deep house cleaning". Parts the booking page did not pass are left out,
 * so a modal never shows "#undefined" (QA WP05-OBS-005); undefined when nothing is known.
 */
export function bookingLabel(booking, ...extra) {
  const label = [booking?.ref ? `Booking #${booking.ref}` : null, ...extra].filter(Boolean).join(' · ')
  return label || undefined
}

/** "today, 10:00 – 12:00" or "Thu, 23 Oct 2026, 10:00 – 12:00" */
export function formatSlot(slotStart, slotEnd, now = new Date()) {
  if (!slotStart) {
    return ''
  }
  const day = sameDay(slotStart, now) ? 'today' : formatDate(slotStart)
  const end = slotEnd ? ` – ${formatTime(slotEnd)}` : ''
  return `${day}, ${formatTime(slotStart)}${end}`
}

/** "31h 20m" / "45m"; never negative. */
export function formatDuration(ms) {
  const totalMinutes = Math.max(0, Math.floor(ms / 60000))
  const hours = Math.floor(totalMinutes / 60)
  const minutes = totalMinutes % 60
  return hours > 0 ? `${hours}h ${minutes}m` : `${minutes}m`
}

/** Time left until the 48-hour auto-confirm, in ms (0 when it has passed). */
export function autoConfirmRemainingMs(markedCompletedAt, now = new Date()) {
  if (!markedCompletedAt) {
    return 0
  }
  const deadline = toDate(markedCompletedAt).getTime() + AUTO_CONFIRM_HOURS * HOUR_MS
  return Math.max(0, deadline - toDate(now).getTime())
}

/** Whole hours since the booking slot ended (0 when not ended yet). */
export function hoursSinceSlotEnded(slotEnd, now = new Date()) {
  if (!slotEnd) {
    return 0
  }
  const diff = toDate(now).getTime() - toDate(slotEnd).getTime()
  return diff > 0 ? Math.floor(diff / HOUR_MS) : 0
}

/**
 * Whether the provider may start the service now: only inside the booked slot (start inclusive, end exclusive).
 * 'OPEN' | 'TOO_EARLY' (slot not started yet) | 'ENDED' (slot is over) | 'UNKNOWN' (no slot on the booking).
 * The backend applies the same rule (409 SERVICE_OUTSIDE_SLOT).
 */
export function startServiceWindow(slotStart, slotEnd, now = new Date()) {
  if (!slotStart || !slotEnd) {
    return 'UNKNOWN'
  }
  const time = toDate(now).getTime()
  if (time < toDate(slotStart).getTime()) {
    return 'TOO_EARLY'
  }
  return time < toDate(slotEnd).getTime() ? 'OPEN' : 'ENDED'
}

/** Time from which a no-show can be reported (slot start + 120 minutes), or null. */
export function noShowAllowedFrom(slotStart) {
  return slotStart ? new Date(toDate(slotStart).getTime() + NO_SHOW_GRACE_MINUTES * 60 * 1000) : null
}

/** Milliseconds until a no-show can be reported (0 when it is already allowed). */
export function noShowRemainingMs(slotStart, now = new Date()) {
  const from = noShowAllowedFrom(slotStart)
  return from ? Math.max(0, from.getTime() - toDate(now).getTime()) : 0
}

/** Builds the single `reason` text the backend stores for a raised issue. */
export function buildIssueReason(reasonValue, description) {
  const label = ISSUE_REASONS.find((option) => option.value === reasonValue)?.label ?? 'Other'
  return `${label}: ${description.trim()}`.slice(0, ISSUE_REASON_MAX_LENGTH)
}

export function payoutReleaseDate(confirmedAt) {
  return confirmedAt ? new Date(toDate(confirmedAt).getTime() + PAYOUT_RELEASE_HOURS * HOUR_MS) : null
}

/** Short display name: "Nimal Perera" -> "Nimal P." */
export function shortName(fullName) {
  if (!fullName) {
    return 'the customer'
  }
  const [first, ...rest] = fullName.trim().split(/\s+/)
  return rest.length ? `${first} ${rest[rest.length - 1][0]}.` : first
}

/** Returns an error message for a photo file, or null when it is accepted. */
export function validatePhoto(file) {
  const extension = file.name.includes('.') ? file.name.split('.').pop().toLowerCase() : ''
  const typeOk = ALLOWED_PHOTO_TYPES.includes(file.type) || (!file.type && ALLOWED_PHOTO_EXTENSIONS.includes(extension))
  if (!typeOk || !ALLOWED_PHOTO_EXTENSIONS.includes(extension)) {
    return `${file.name} – this file type is not supported`
  }
  if (file.size > MAX_PHOTO_BYTES) {
    return `${file.name} – this file is larger than 5 MB`
  }
  return null
}

let nextPhotoId = 0

function createPreviewUrl(file) {
  try {
    return typeof URL.createObjectURL === 'function' ? URL.createObjectURL(file) : null
  } catch {
    return null
  }
}

/**
 * Builds photo-picker items for newly selected files. Invalid files are kept with an
 * error message so the user can see why they were not accepted.
 */
export function toPhotoItems(files, currentValidCount) {
  let validCount = currentValidCount
  return Array.from(files).map((file) => {
    nextPhotoId += 1
    let error = validatePhoto(file)
    if (!error && validCount >= MAX_PHOTOS) {
      error = `${file.name} – you can add up to ${MAX_PHOTOS} photos`
    }
    if (!error) {
      validCount += 1
    }
    return { id: `photo-${nextPhotoId}`, file, error, previewUrl: error ? null : createPreviewUrl(file) }
  })
}

// ---------------------------------------------------------------- photo upload retries (PR #89 F4, F4-R1)

/** Key the backend uses to return the same photo when the same file is sent again. */
export function newUploadKey() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `k${Date.now().toString(36)}${Math.random().toString(36).slice(2, 12)}`
}

/**
 * Uploads the selected files for one booking, reusing earlier successful uploads (PR #89 F4).
 * `uploads` is a Map kept between submit attempts, keyed by the selected File object itself (F4-R1):
 * the photo picker keeps the same File objects between attempts, so an unchanged selection is recognised,
 * while any newly chosen file – even one with the same name, size, date and type – is a different object and
 * is uploaded as new evidence. A file whose upload failed is sent again with the same key (the backend then
 * returns the same photo if it was stored after all). Only the files selected now are returned, so removed or
 * replaced files are never submitted.
 */
export async function uploadSelectedPhotos(api, bookingId, files, uploads) {
  const refs = []
  for (const file of files ?? []) {
    let entry = uploads.get(file)
    if (!entry) {
      entry = { key: newUploadKey(), ref: null }
      uploads.set(file, entry)
    }
    if (!entry.ref) {
      entry.ref = await api.uploadCompletionPhoto(bookingId, file, entry.key)
    }
    refs.push(entry.ref)
  }
  return refs
}
