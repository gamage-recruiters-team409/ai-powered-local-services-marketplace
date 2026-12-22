import { useEffect, useState } from 'react'
import { useNavigate } from 'react-router-dom'

import CustomerCompletionSection from './CustomerCompletionSection'
import ServiceCompletionSection from './ServiceCompletionSection'
import { COMPLETION_CARD_STATUSES } from '../utils/completionCard'
import { DISPUTE_OUTCOME_STATUSES } from '../utils/completionUtils'
import { findDecidedDispute, findOpenDispute } from '../api/disputeLookup'
import { findBookingEarnings, findBookingReview } from '../api/providerCompletionLookup'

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
 * - bookingRef, serviceTitle, customerName, providerName: shown in the completion dialogs ("Booking #BK-1024 ·
 *   Deep house cleaning"); any part not passed is left out (QA WP05-OBS-005)
 * - onStatusChange(status): called after start / mark completed / confirm / raise issue / no-show,
 *   so the page can refresh its summary and timeline
 * - hasReview (customer): shows "View your review" instead of "Leave a review"
 * - dispute: { id, url, status, reason } when the booking page already has the dispute (WP09)
 * - findDispute(bookingId, signal): looks up the booking's decided dispute (tests only; default: dispute API)
 * - findOpen(bookingId, signal): looks up the booking's open dispute (tests only; default: dispute API)
 * - findEarnings(bookingId) / findReview(bookingId): the provider's earnings and the customer's review of a
 *   COMPLETED booking (provider only; tests only; default: WP07 earnings API and the provider reviews API)
 *
 * When the page passes no dispute and the booking has a dispute outcome status (COMPLETED, REFUNDED,
 * PARTIALLY_REFUNDED), the card looks up the decided dispute itself, so it can show the decision and, while the
 * appeal window is open, "Open appeal" (to the WP09 Dispute Details screen, where a different admin reviews it).
 * While the booking is DISPUTED it looks up the open dispute, so both parties get "View dispute" even when the
 * completion record has no dispute id (a dispute raised from the dispute pages).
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
  bookingRef = null,
  serviceTitle = null,
  customerName = null,
  providerName = null,
  role,
  onStatusChange,
  hasReview = false,
  dispute = null,
  findDispute = findDecidedDispute,
  findOpen = findOpenDispute,
  findEarnings = findBookingEarnings,
  findReview = findBookingReview,
}) {
  const navigate = useNavigate()
  // Provider, COMPLETED: the booking's earnings and the customer's review for the completed card
  const extrasKey = role === 'PROVIDER' && bookingId && status === 'COMPLETED' ? `${bookingId}:${status}` : null
  const [extras, setExtras] = useState({ key: null, earnings: null, review: null })
  useEffect(() => {
    if (!extrasKey) return undefined
    let active = true
    Promise.all([findEarnings(bookingId), findReview(bookingId)]).then(([earnings, review]) => {
      if (active) setExtras({ key: extrasKey, earnings, review })
    })
    return () => {
      active = false
    }
  }, [extrasKey, bookingId, findEarnings, findReview])
  const shownExtras = extras.key === extrasKey ? extras : { earnings: null, review: null }
  // The booking's decided dispute, looked up when the page passes none (key: booking and status it belongs to)
  const lookupKey = !dispute && bookingId && (DISPUTE_OUTCOME_STATUSES.includes(status) || status === 'DISPUTED')
    ? `${bookingId}:${status}`
    : null
  const [decided, setDecided] = useState({ key: null, dispute: null })
  useEffect(() => {
    if (!lookupKey) return undefined
    const controller = new AbortController()
    const lookup = status === 'DISPUTED' ? findOpen : findDispute
    lookup(bookingId, controller.signal).then((found) => {
      if (!controller.signal.aborted) setDecided({ key: lookupKey, dispute: found })
    })
    return () => controller.abort()
  }, [lookupKey, bookingId, status, findDispute, findOpen])
  const shownDispute = dispute ?? (decided.key === lookupKey ? decided.dispute : null)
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
  const booking = {
    id: bookingId,
    status,
    slotStart,
    slotEnd,
    // Only the details the booking page passed, so the dialogs never show "undefined"
    ...(bookingRef ? { ref: bookingRef } : {}),
    ...(serviceTitle ? { title: serviceTitle } : {}),
    ...(customerName ? { customerName } : {}),
    ...(providerName ? { providerName } : {}),
  }
  const disputeUrlFor = DISPUTE_PATH[role] ?? DISPUTE_PATH.CUSTOMER

  if (role === 'PROVIDER') {
    return (
      <ServiceCompletionSection
        key={key}
        booking={booking}
        dispute={shownDispute ? { url: shownDispute.id ? disputeUrlFor(shownDispute.id) : undefined, ...shownDispute } : null}
        disputeUrlFor={disputeUrlFor}
        earnings={shownExtras.earnings}
        review={shownExtras.review}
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
        dispute={shownDispute ? { url: shownDispute.id ? disputeUrlFor(shownDispute.id) : undefined, ...shownDispute } : null}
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
