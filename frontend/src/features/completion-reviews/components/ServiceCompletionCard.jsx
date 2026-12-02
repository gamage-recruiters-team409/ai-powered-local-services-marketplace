import { useState } from 'react'
import { useNavigate } from 'react-router-dom'

import CustomerCompletionSection from './CustomerCompletionSection'
import ServiceCompletionSection from './ServiceCompletionSection'
import { COMPLETION_CARD_STATUSES } from '../utils/completionCard'

const DISPUTE_PATH = {
  CUSTOMER: (id) => `/customer/disputes/${encodeURIComponent(id)}`,
  PROVIDER: (id) => `/provider/disputes/${encodeURIComponent(id)}`,
}

/**
 * WP08 Service Completion card for the WP05 Booking Details pages
 * (/customer/bookings/:bookingId and /provider/bookings/:bookingId), placed below the booking summary
 * and above the timeline.
 *
 * Props (required): bookingId, status (booking status), slotStart, role: 'CUSTOMER' | 'PROVIDER'.
 * Optional:
 * - slotEnd: shows the "service overdue" hint to the provider
 * - onStatusChange(status): called after start / mark completed / confirm / raise issue / no-show,
 *   so the page can refresh its summary and timeline
 * - hasReview (customer): shows "View your review" instead of "Leave a review"
 * - dispute: { id, url, status, reason } when the booking page already has the dispute (WP09)
 *
 * Renders nothing before CONFIRMED (pending, declined, expired, cancelled), so it can be mounted
 * without extra checks. Review and dispute links go to the existing WP08 / WP09 routes.
 *
 * Staying in step with the booking page (the page does not need to remount the card):
 * - a different bookingId, or a status the card did not set itself (the page reloaded the booking after a
 *   change made elsewhere, e.g. the provider started the service), starts a fresh completion section, so the
 *   new status, its actions and its completion record are loaded for that booking;
 * - a status the card reported itself through onStatusChange (start, mark completed, confirm, ...) keeps the
 *   current section, so its success message and loaded completion stay;
 * - a section that was replaced can no longer report a status (its late responses are ignored), so it can
 *   never change another booking or an older state.
 */
export default function ServiceCompletionCard({
  bookingId,
  status,
  slotStart,
  slotEnd = null,
  role,
  onStatusChange,
  hasReview = false,
  dispute = null,
}) {
  const navigate = useNavigate()
  // propStatus: the last status received from the page; localStatus: the last status this card reported itself.
  const [view, setView] = useState({ bookingId, propStatus: status, localStatus: null, generation: 0 })

  if (bookingId !== view.bookingId) {
    // Another booking: start a fresh section.
    setView((current) => ({ bookingId, propStatus: status, localStatus: null, generation: current.generation + 1 }))
  } else if (status !== view.propStatus) {
    setView((current) =>
      status === current.localStatus
        ? { ...current, propStatus: status } // the page caught up with our own change: keep the section
        : { bookingId, propStatus: status, localStatus: null, generation: current.generation + 1 }, // changed elsewhere
    )
  }

  if (!bookingId || !COMPLETION_CARD_STATUSES.includes(status)) {
    return null
  }

  const generation = view.generation
  const reportStatus = (next) => {
    // Remember it first, so the page passing this status back does not restart the section.
    setView((current) => (current.generation === generation ? { ...current, localStatus: next } : current))
    onStatusChange?.(next)
  }

  const key = `${bookingId}:${generation}`
  const booking = { id: bookingId, status, slotStart, slotEnd }
  const disputeUrlFor = DISPUTE_PATH[role] ?? DISPUTE_PATH.CUSTOMER

  if (role === 'PROVIDER') {
    return (
      <ServiceCompletionSection
        key={key}
        booking={booking}
        dispute={dispute ? { url: dispute.id ? disputeUrlFor(dispute.id) : undefined, ...dispute } : null}
        onBookingStatusChange={reportStatus}
        onReplyToReview={() => navigate('/provider/reviews')}
      />
    )
  }

  if (role === 'CUSTOMER') {
    return (
      <CustomerCompletionSection
        key={key}
        booking={booking}
        dispute={dispute}
        disputeUrlFor={disputeUrlFor}
        hasReview={hasReview}
        onLeaveReview={() => navigate(`/customer/reviews/new/${encodeURIComponent(bookingId)}`)}
        onViewReview={() => navigate('/customer/reviews')}
        onBookingStatusChange={reportStatus}
      />
    )
  }

  return null
}
