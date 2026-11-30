/*
 * Booking statuses as the customer sees them (WP05). Tones follow the colours agreed with WP08 on 20/10:
 * pending amber, awaiting payment blue, confirmed teal, in progress indigo, completed green,
 * cancelled / declined / expired grey, disputed red.
 */

export const BOOKING_STATUS = Object.freeze({
  PENDING_PROVIDER: 'PENDING_PROVIDER',
  AWAITING_PAYMENT: 'AWAITING_PAYMENT',
  CONFIRMED: 'CONFIRMED',
  IN_PROGRESS: 'IN_PROGRESS',
  COMPLETION_PENDING: 'COMPLETION_PENDING',
  COMPLETED: 'COMPLETED',
  DECLINED: 'DECLINED',
  EXPIRED: 'EXPIRED',
  CANCELLED_BY_CUSTOMER: 'CANCELLED_BY_CUSTOMER',
  CANCELLED_BY_PROVIDER: 'CANCELLED_BY_PROVIDER',
  DISPUTED: 'DISPUTED',
  REFUNDED: 'REFUNDED',
  PARTIALLY_REFUNDED: 'PARTIALLY_REFUNDED',
})

const S = BOOKING_STATUS

export const STATUS_META = Object.freeze({
  [S.PENDING_PROVIDER]: { label: 'Pending', tone: 'pending' },
  [S.AWAITING_PAYMENT]: { label: 'Awaiting payment', tone: 'payment' },
  [S.CONFIRMED]: { label: 'Confirmed', tone: 'confirmed' },
  [S.IN_PROGRESS]: { label: 'In progress', tone: 'progress' },
  [S.COMPLETION_PENDING]: { label: 'Completion pending', tone: 'progress' },
  [S.COMPLETED]: { label: 'Completed', tone: 'completed' },
  [S.DECLINED]: { label: 'Declined', tone: 'closed' },
  [S.EXPIRED]: { label: 'Expired', tone: 'closed' },
  [S.CANCELLED_BY_CUSTOMER]: { label: 'Cancelled', tone: 'closed' },
  [S.CANCELLED_BY_PROVIDER]: { label: 'Cancelled by provider', tone: 'closed' },
  [S.DISPUTED]: { label: 'Disputed', tone: 'disputed' },
  [S.REFUNDED]: { label: 'Refunded', tone: 'closed' },
  [S.PARTIALLY_REFUNDED]: { label: 'Partially refunded', tone: 'closed' },
})

export function statusMeta(status) {
  return STATUS_META[status] ?? { label: status ? String(status) : 'Unknown', tone: 'closed' }
}

/** Status filter chips on My Bookings. The tab id is kept in the URL (?tab=upcoming). */
export const CUSTOMER_TABS = Object.freeze([
  { id: 'all', label: 'All', statuses: [] },
  { id: 'pending', label: 'Pending', statuses: [S.PENDING_PROVIDER, S.AWAITING_PAYMENT] },
  { id: 'upcoming', label: 'Upcoming', statuses: [S.CONFIRMED, S.IN_PROGRESS, S.COMPLETION_PENDING] },
  { id: 'past', label: 'Past', statuses: [S.COMPLETED, S.DISPUTED, S.REFUNDED, S.PARTIALLY_REFUNDED] },
  {
    id: 'cancelled',
    label: 'Cancelled',
    statuses: [S.CANCELLED_BY_CUSTOMER, S.CANCELLED_BY_PROVIDER, S.DECLINED, S.EXPIRED],
  },
])

/** Before payment the customer withdraws the request (C-01: free, no refund needed). */
export const WITHDRAWABLE_STATUSES = Object.freeze([S.PENDING_PROVIDER, S.AWAITING_PAYMENT])

/** Paid bookings the customer may cancel (BR-006 refund rules). */
export const CANCELLABLE_PAID_STATUSES = Object.freeze([S.CONFIRMED, S.IN_PROGRESS])

/** Statuses where the WP08 Service Completion section is shown (agreed with WP08, 19/10). */
export const COMPLETION_SECTION_STATUSES = Object.freeze([
  S.CONFIRMED,
  S.IN_PROGRESS,
  S.COMPLETION_PENDING,
  S.COMPLETED,
  S.DISPUTED,
])

/** BR-006 refund rules shown before booking and in the cancel pop-up. */
export const CANCELLATION_POLICY = Object.freeze([
  { id: 'full', label: '24 hours or more before start', shortLabel: '24 h or more', refund: '100% refund', tone: 'ok' },
  { id: 'half', label: '6 – 24 hours before start', shortLabel: '6 – 24 h', refund: '50% refund', tone: 'warn' },
  { id: 'none', label: 'Less than 6 hours before start', shortLabel: 'Less than 6 h', refund: 'No refund', tone: 'danger' },
])

/** Timeline wording for each status change, as the customer reads it. */
export const TIMELINE_LABELS = Object.freeze({
  [S.PENDING_PROVIDER]: 'Request sent',
  [S.AWAITING_PAYMENT]: 'Accepted by provider',
  [S.CONFIRMED]: 'Payment received – booking confirmed',
  [S.IN_PROGRESS]: 'Service in progress',
  [S.COMPLETION_PENDING]: 'Provider marked the job done',
  [S.COMPLETED]: 'Completed',
  [S.DECLINED]: 'Declined by provider',
  [S.EXPIRED]: 'Request expired',
  [S.CANCELLED_BY_CUSTOMER]: 'Cancelled by you',
  [S.CANCELLED_BY_PROVIDER]: 'Cancelled by provider',
  [S.DISPUTED]: 'Issue reported',
  [S.REFUNDED]: 'Refunded',
  [S.PARTIALLY_REFUNDED]: 'Partially refunded',
})

/** The normal path of a booking; later steps are shown greyed until they happen. */
export const HAPPY_PATH = Object.freeze([
  S.PENDING_PROVIDER,
  S.AWAITING_PAYMENT,
  S.CONFIRMED,
  S.IN_PROGRESS,
  S.COMPLETED,
])

export const BOOKING_LIMITS = Object.freeze({
  NOTES_MAX: 500,
  CANCEL_NOTE_MAX: 300,
  PAGE_SIZE: 10,
  /** How many days ahead "next available" looks for a free date. */
  NEXT_AVAILABLE_SEARCH_DAYS: 14,
  /** How far ahead the calendar lets the customer pick a date. */
  BOOKING_HORIZON_DAYS: 90,
})
