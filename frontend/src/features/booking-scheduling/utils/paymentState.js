import { BOOKING_STATUS } from '../config/bookingStatus'

const S = BOOKING_STATUS

/*
 * Payment line of the Payment card (PR #81 F4). The booking status alone does not say whether a cancelled
 * booking was paid, so for closed bookings the booking's own timeline is used: WP05 moves a booking to CONFIRMED
 * only when WP07 reports a successful payment (BookingFacade "Payment confirmed"). The refund itself is
 * settled by WP07, whose result this page does not have yet, so it is never shown as done or as "no refund".
 */
const PAYMENT_LABEL = {
  [S.PENDING_PROVIDER]: 'Not paid yet',
  [S.AWAITING_PAYMENT]: 'Waiting for payment',
  [S.CONFIRMED]: 'Paid',
  [S.IN_PROGRESS]: 'Paid',
  [S.COMPLETION_PENDING]: 'Paid',
  [S.COMPLETED]: 'Paid',
  [S.DISPUTED]: 'Paid – under review',
  [S.REFUNDED]: 'Refunded',
  [S.PARTIALLY_REFUNDED]: 'Partially refunded',
}

const CLOSED_BEFORE_START = [S.CANCELLED_BY_CUSTOMER, S.CANCELLED_BY_PROVIDER, S.DECLINED, S.EXPIRED]

/** { label, note } for the Payment card. Never claims "not paid" without evidence from the timeline. */
export function paymentStateOf(booking) {
  const status = booking?.status
  if (PAYMENT_LABEL[status]) {
    return { label: PAYMENT_LABEL[status], note: null }
  }
  if (CLOSED_BEFORE_START.includes(status)) {
    const timeline = Array.isArray(booking?.timeline) ? booking.timeline : null
    if (!timeline || timeline.length === 0) {
      return { label: 'Payment status not available', note: null }
    }
    const wasPaid = timeline.some((entry) => entry?.toStatus === S.CONFIRMED)
    if (wasPaid) {
      return {
        label: 'Paid – refund being processed',
        note: 'Any refund follows the cancellation policy and is shown in Payments once it is processed.',
      }
    }
    return { label: 'Not paid – no charge', note: null }
  }
  return { label: 'Payment status not available', note: null }
}
