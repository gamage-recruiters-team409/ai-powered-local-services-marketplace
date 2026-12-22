import { BOOKING_STATUS } from './bookingStatus'

const S = BOOKING_STATUS

/** Provider decline reasons (C-09) – same codes as the backend BookingDeclineReason; only "Other" takes a note. */
export const DECLINE_REASONS = Object.freeze([
  { value: 'NOT_AVAILABLE', label: 'Not available at this time' },
  { value: 'OUTSIDE_SERVICE_AREA', label: 'Outside my service area' },
  { value: 'JOB_NOT_SUITABLE', label: 'This job is not suitable for my service' },
  { value: 'TOO_SHORT_NOTICE', label: 'Not enough notice to prepare' },
  { value: 'OTHER', label: 'Other' },
])

/** Status chips on the provider's bookings list (?filter=upcoming); {@code subs} split a chip by status. */
export const PROVIDER_FILTERS = Object.freeze([
  { id: 'all', label: 'All', statuses: [] },
  { id: 'payment', label: 'Awaiting payment', statuses: [S.AWAITING_PAYMENT] },
  { id: 'upcoming', label: 'Upcoming', statuses: [S.CONFIRMED] },
  { id: 'progress', label: 'In progress', statuses: [S.IN_PROGRESS, S.COMPLETION_PENDING] },
  {
    id: 'past',
    label: 'Past',
    statuses: [S.COMPLETED, S.DISPUTED, S.REFUNDED, S.PARTIALLY_REFUNDED],
    subs: [
      { id: 'completed', label: 'Completed', statuses: [S.COMPLETED] },
      { id: 'disputed', label: 'Disputed', statuses: [S.DISPUTED] },
      { id: 'refunded', label: 'Refunded', statuses: [S.REFUNDED, S.PARTIALLY_REFUNDED] },
    ],
  },
  {
    id: 'cancelled',
    label: 'Cancelled',
    statuses: [S.CANCELLED_BY_CUSTOMER, S.CANCELLED_BY_PROVIDER, S.DECLINED, S.EXPIRED],
    subs: [
      { id: 'by-customer', label: 'Cancelled by customer', statuses: [S.CANCELLED_BY_CUSTOMER] },
      { id: 'by-you', label: 'Cancelled by you', statuses: [S.CANCELLED_BY_PROVIDER] },
      { id: 'declined', label: 'Declined', statuses: [S.DECLINED] },
      { id: 'expired', label: 'Expired', statuses: [S.EXPIRED] },
    ],
  },
])

/** Views of the provider's Bookings page (?view=requests). */
export const PROVIDER_VIEWS = Object.freeze([
  { id: 'requests', label: 'Requests' },
  { id: 'list', label: 'My bookings' },
  { id: 'calendar', label: 'Calendar' },
])

/** Blocked date reasons (WP05 availability API). */
export const BLOCK_REASONS = Object.freeze([
  { value: 'PERSONAL', label: 'Personal' },
  { value: 'HOLIDAY', label: 'Holiday' },
  { value: 'OTHER', label: 'Other' },
])

export const DAYS = Object.freeze([
  { value: 'MONDAY', label: 'Monday' },
  { value: 'TUESDAY', label: 'Tuesday' },
  { value: 'WEDNESDAY', label: 'Wednesday' },
  { value: 'THURSDAY', label: 'Thursday' },
  { value: 'FRIDAY', label: 'Friday' },
  { value: 'SATURDAY', label: 'Saturday' },
  { value: 'SUNDAY', label: 'Sunday' },
])

/** Buffer between bookings (C-06): 0–120 minutes. */
export const BUFFER_OPTIONS = Object.freeze([0, 15, 30, 45, 60, 90, 120].map((m) => ({
  value: String(m),
  label: m === 0 ? 'No buffer' : `${m} minutes`,
})))

/** Times on a 30-minute grid for the weekly hours selects ("06:00" … "23:30"). */
export const TIME_OPTIONS = Object.freeze(
  Array.from({ length: 36 }, (_, i) => {
    const minutes = 6 * 60 + i * 30
    const hh = String(Math.floor(minutes / 60)).padStart(2, '0')
    const mm = String(minutes % 60).padStart(2, '0')
    return `${hh}:${mm}`
  }),
)

/** Requests whose response deadline is closer than this are marked "Deadline soon". */
export const DEADLINE_SOON_MINUTES = 120

export const PROVIDER_BOOKINGS_PATH = '/provider/bookings'
export const PROVIDER_AVAILABILITY_PATH = '/provider/availability'

export function providerBookingPath(bookingId) {
  return `${PROVIDER_BOOKINGS_PATH}/${encodeURIComponent(bookingId)}`
}

/** Timeline wording as the provider reads it. */
export const PROVIDER_TIMELINE_LABELS = Object.freeze({
  PENDING_PROVIDER: 'Request received',
  AWAITING_PAYMENT: 'You accepted',
  CONFIRMED: 'Customer paid – confirmed',
  IN_PROGRESS: 'Job started',
  COMPLETION_PENDING: 'You marked the job done',
  COMPLETED: 'Completed',
  DECLINED: 'You declined',
  EXPIRED: 'Request expired',
  CANCELLED_BY_CUSTOMER: 'Cancelled by the customer',
  CANCELLED_BY_PROVIDER: 'Cancelled by you',
  DISPUTED: 'Issue reported',
  REFUNDED: 'Refunded',
  PARTIALLY_REFUNDED: 'Partially refunded',
})
