import { useEffect, useRef, useState } from 'react'

import { Button } from '../../../shared/components/forms'
import { completionApi, completionErrorMessage } from '../api'
import CompletionDetailsModal from './CompletionDetailsModal'
import CompletionIcon from './CompletionIcons'
import CompletionStatusBadge from './CompletionStatusBadge'
import CompletionStepper from './CompletionStepper'
import MarkCompletedModal from './MarkCompletedModal'
import PhotoThumb from './PhotoThumb'
import ReportNoShowModal from './ReportNoShowModal'
import ResolvedDisputeNotice from './ResolvedDisputeNotice'
import StartServiceModal from './StartServiceModal'
import {
  DISPUTE_OUTCOME_STATUSES,
  PAYOUT_RELEASE_HOURS,
  autoConfirmRemainingMs,
  formatDateTime,
  formatDuration,
  formatShortDate,
  formatSlot,
  formatTime,
  hoursSinceSlotEnded,
  payoutReleaseDate,
  shortName,
  startServiceWindow,
  uploadSelectedPhotos,
} from '../utils/completionUtils'
import '../styles/completion.css'

const MINUTE_MS = 60 * 1000

/** Why Start Service is disabled outside the booked slot (provider view). */
const START_HINTS = {
  TOO_EARLY: 'You can start the service when the booked time begins.',
  ENDED: 'The booked time has passed, so this service can no longer be started. If the customer was not available, report a no-show.',
  UNKNOWN: 'This booking has no scheduled time, so the service cannot be started.',
}

/**
 * Provider view of the "Service Completion" card on the booking details page (WP08).
 *
 * The booking details page (WP05) passes the booking; this card owns the completion
 * flow: Start Service (S01), Mark Completed (S02), Completion details (S03) and
 * Report No-Show (S06, provider view: "The customer was not available").
 *
 * Props
 * - booking: { id, ref, title, customerName, providerName, slotStart, slotEnd, status }
 * - api: completion API (defaults to the real or mock API, see api/index.js)
 * - dispute: from the dispute module (WP09)
 *     open:     { id, reason, url }
 *     resolved: { id, status: 'RESOLVED', resolvedAt, outcome, canAppeal, url }
 *     `url` is the Dispute Details screen; "Open appeal" links there (appeal reviewed by a different admin).
 * - disputeUrlFor(disputeId): builds the Dispute Details link when only the dispute id is known (from the
 *   completion record or a no-show report), so the provider gets "View dispute" like the customer
 * - earnings: { amountLabel, payoutStatus: 'PENDING' | 'RELEASED' | 'ON_HOLD', url } (WP07)
 * - review: { customerName, rating, comment, status } shown when the booking is COMPLETED
 * - onBookingStatusChange(status), onReplyToReview()
 * - now: current time (tests only)
 */
export default function ServiceCompletionSection({
  booking,
  api = completionApi,
  dispute = null,
  disputeUrlFor,
  earnings = null,
  review = null,
  onBookingStatusChange,
  onReplyToReview,
  now: fixedNow,
}) {
  const [status, setStatus] = useState(booking.status)
  const [initialStatus] = useState(booking.status)
  const needsCompletion = initialStatus !== 'CONFIRMED'

  const [load, setLoad] = useState({ loading: needsCompletion, completion: null, error: null })
  const [modal, setModal] = useState(null) // 'start' | 'mark' | 'details' | 'noShow' | null
  const [noShowReported, setNoShowReported] = useState(false)
  const [newDisputeId, setNewDisputeId] = useState(null)
  const [action, setAction] = useState({ loading: false, error: null })
  const [justStarted, setJustStarted] = useState(false)
  const [tick, setTick] = useState(() => new Date())
  const mounted = useRef(false)
  // Successful photo uploads of this booking, keyed by the selected File object, kept between attempts (F4, F4-R1)
  const photoUploads = useRef({ bookingId: booking.id, byFile: new Map() })

  useEffect(() => {
    mounted.current = true
    return () => {
      mounted.current = false
    }
  }, [])
  const now = fixedNow ?? tick

  // Load the completion record once (none exists before the service starts).
  useEffect(() => {
    if (!needsCompletion) {
      return undefined
    }
    let active = true
    api.getCompletion(booking.id)
      .then((completion) => active && setLoad({ loading: false, completion, error: null }))
      .catch((error) => active && setLoad({ loading: false, completion: null, error: completionErrorMessage(error) }))
    return () => {
      active = false
    }
  }, [api, booking.id, needsCompletion])

  // Refresh countdowns once a minute.
  useEffect(() => {
    if (fixedNow) {
      return undefined
    }
    const timer = setInterval(() => setTick(new Date()), MINUTE_MS)
    return () => clearInterval(timer)
  }, [fixedNow])

  const completion = load.completion
  // The same rule as the customer card: the page's dispute, else the one just reported, else the completion's
  const activeDisputeId = dispute?.id ?? newDisputeId ?? completion?.disputeId ?? null
  const activeDisputeUrl = dispute?.url ?? (activeDisputeId && disputeUrlFor ? disputeUrlFor(activeDisputeId) : null)
  const customer = shortName(booking.customerName)
  // Start Service is only available during the booked time slot (re-checked every minute by `tick`)
  const startWindow = startServiceWindow(booking.slotStart, booking.slotEnd, now)

  const changeStatus = (next) => {
    if (!mounted.current) {
      // A late response for a section that was replaced (other booking or newer status): ignore it.
      return
    }
    setStatus(next)
    onBookingStatusChange?.(next)
  }

  const openModal = (name) => {
    setAction({ loading: false, error: null })
    setModal(name)
  }

  const closeModal = () => {
    if (!action.loading) {
      setModal(null)
    }
  }

  const handleStart = async () => {
    setAction({ loading: true, error: null })
    try {
      const result = await api.startService(booking.id)
      setLoad({ loading: false, completion: result, error: null })
      setJustStarted(true)
      setAction({ loading: false, error: null })
      setModal(null)
      changeStatus('IN_PROGRESS')
    } catch (error) {
      setAction({ loading: false, error: completionErrorMessage(error) })
    }
  }

  const handleMarkCompleted = async ({ completionNote, files }) => {
    setAction({ loading: true, error: null })
    try {
      let photoUrls = []
      if (api.supportsCompletionPhotos) {
        if (photoUploads.current.bookingId !== booking.id) {
          photoUploads.current = { bookingId: booking.id, byFile: new Map() }
        }
        photoUrls = await uploadSelectedPhotos(api, booking.id, files, photoUploads.current.byFile)
      }
      const result = await api.markCompleted(booking.id, { completionNote, photoUrls })
      photoUploads.current = { bookingId: booking.id, byFile: new Map() }
      setLoad({ loading: false, completion: result, error: null })
      setJustStarted(false)
      setAction({ loading: false, error: null })
      setModal(null)
      changeStatus('COMPLETION_PENDING')
    } catch (error) {
      setAction({ loading: false, error: error?.response ? completionErrorMessage(error) : error.message })
    }
  }

  const handleReportNoShow = async ({ note, files }) => {
    setAction({ loading: true, error: null })
    try {
      const evidenceUrls = []
      if (api.supportsEvidence) {
        for (const file of files ?? []) {
          evidenceUrls.push(await api.uploadEvidence(file))
        }
      }
      const reported = await api.reportNoShow(booking.id, { note, evidenceUrls })
      setNoShowReported(true)
      setNewDisputeId(reported?.disputeId ?? null)
      setAction({ loading: false, error: null })
      setModal(null)
      changeStatus('DISPUTED')
    } catch (error) {
      setAction({ loading: false, error: error?.response ? completionErrorMessage(error) : error.message })
    }
  }

  return (
    <section className="sc-card" aria-labelledby="sc-heading">
      <header className="sc-card__header">
        <span className="sc-card__icon"><CompletionIcon name="checkCircle" size={22} /></span>
        <h2 id="sc-heading" className="sc-card__title">Service Completion</h2>
        <CompletionStatusBadge status={status} />
      </header>

      <CompletionStepper status={status} variant="even" />

      {load.loading && <p className="sc-muted" role="status">Loading completion details…</p>}
      {load.error && (
        <p className="sc-callout sc-callout--error" role="alert">
          <CompletionIcon name="alert" />
          <span>{load.error}</span>
        </p>
      )}

      {!load.loading && !load.error && (
        <div className="sc-card__body">
          {status === 'CONFIRMED' && (
            <>
              <p className="sc-text">
                The service is scheduled for <strong>{formatSlot(booking.slotStart, booking.slotEnd, now)}</strong>.
                {startWindow === 'OPEN' && ' Start the service when you arrive at the location.'}
              </p>
              {startWindow !== 'OPEN' && (
                <p className="sc-callout sc-callout--info" id="sc-start-hint" role="note">
                  <CompletionIcon name="clock" />
                  <span>{START_HINTS[startWindow]}</span>
                </p>
              )}
              <div className="sc-actions">
                <Button
                  icon={<CompletionIcon name="play" />}
                  onClick={() => openModal('start')}
                  disabled={startWindow !== 'OPEN'}
                  aria-describedby={startWindow !== 'OPEN' ? 'sc-start-hint' : undefined}
                >
                  Start Service
                </Button>
                <Button variant="outline" icon={<CompletionIcon name="flag" />} onClick={() => openModal('noShow')}>
                  Report No-Show
                </Button>
              </div>
            </>
          )}

          {status === 'IN_PROGRESS' && (
            <InProgressBody
              completion={completion}
              booking={booking}
              customer={customer}
              justStarted={justStarted}
              now={now}
              onMarkCompleted={() => openModal('mark')}
            />
          )}

          {status === 'COMPLETION_PENDING' && completion && (
            <>
              <p className="sc-callout sc-callout--warning">
                <CompletionIcon name="clock" />
                <span>
                  Waiting for {customer} to confirm.{' '}
                  <strong>Auto-confirms in {formatDuration(autoConfirmRemainingMs(completion.markedCompletedAt, now))}</strong>
                  {' '}if there is no response.
                </span>
              </p>
              <CompletionEvidence completion={completion} />
              <p className="sc-callout sc-callout--info">
                <CompletionIcon name="wallet" />
                <span>
                  Earnings: <strong>Pending</strong> – released {PAYOUT_RELEASE_HOURS} hours after completion if no dispute is raised.
                </span>
              </p>
            </>
          )}

          {status === 'DISPUTED' && (
            <>
              <p className="sc-callout sc-callout--error">
                <CompletionIcon name="alert" />
                <span>
                  <strong>
                    {noShowReported ? 'Your no-show report was submitted' : 'A dispute is open for this booking'}
                    {activeDisputeId ? ` (${activeDisputeId})` : ''}.
                  </strong>
                  {' '}Your payout is on hold until it is resolved.
                </span>
              </p>
              {dispute?.reason && (
                <p className="sc-muted">
                  Reason given by the customer: “{dispute.reason}” Respond within 72 hours.
                </p>
              )}
              {activeDisputeUrl && (
                <div className="sc-actions">
                  <a className="shared-btn shared-btn--primary shared-btn--medium sc-link-btn" href={activeDisputeUrl}>
                    View dispute <CompletionIcon name="chevronRight" size={16} />
                  </a>
                </div>
              )}
            </>
          )}

          {DISPUTE_OUTCOME_STATUSES.includes(status) && dispute?.status === 'RESOLVED' && (
            <ResolvedDisputeNotice dispute={dispute} />
          )}

          {status === 'COMPLETED' && completion && dispute?.status !== 'RESOLVED' && (
            <CompletedBody
              completion={completion}
              booking={booking}
              earnings={earnings}
              review={review}
              onReplyToReview={onReplyToReview}
              onViewDetails={() => openModal('details')}
            />
          )}
        </div>
      )}

      {modal === 'start' && (
        <StartServiceModal
          isOpen
          booking={booking}
          onClose={closeModal}
          onConfirm={handleStart}
          loading={action.loading}
          error={action.error}
        />
      )}
      {modal === 'mark' && (
        <MarkCompletedModal
          isOpen
          booking={booking}
          allowPhotos={Boolean(api.supportsCompletionPhotos)}
          onClose={closeModal}
          onSubmit={handleMarkCompleted}
          loading={action.loading}
          error={action.error}
        />
      )}
      {modal === 'noShow' && (
        <ReportNoShowModal
          isOpen
          booking={booking}
          role="PROVIDER"
          allowEvidence={Boolean(api.supportsEvidence)}
          onClose={closeModal}
          onSubmit={handleReportNoShow}
          loading={action.loading}
          error={action.error}
          now={now}
        />
      )}
      {modal === 'details' && (
        <CompletionDetailsModal isOpen booking={booking} completion={completion} onClose={closeModal} />
      )}
    </section>
  )
}

function InProgressBody({ completion, booking, customer, justStarted, now, onMarkCompleted }) {
  const startedAt = completion?.startedAt
  const overdueHours = hoursSinceSlotEnded(booking.slotEnd, now)

  return (
    <>
      {justStarted && (
        <p className="sc-callout sc-callout--success" role="status">
          <CompletionIcon name="checkCircle" />
          <span>Service started at {formatTime(startedAt)}. {customer} has been notified.</span>
        </p>
      )}
      {!justStarted && overdueHours > 0 && (
        <p className="sc-callout sc-callout--warning">
          <CompletionIcon name="clock" />
          <span>
            <strong>The booking time ended {overdueHours} hour{overdueHours === 1 ? '' : 's'} ago.</strong>
            {' '}Please mark the service as completed.
          </span>
        </p>
      )}
      <p className="sc-text">
        {justStarted || !startedAt ? 'The service is in progress.' : `Started at ${formatTime(startedAt)}.`}
        {' '}When the work is finished, mark it as completed.
      </p>
      <div className="sc-actions">
        <Button icon={<CompletionIcon name="checkCircle" />} onClick={onMarkCompleted}>Mark Completed</Button>
        {justStarted && <span className="sc-muted">The customer will confirm completion next.</span>}
      </div>
    </>
  )
}

function CompletionEvidence({ completion }) {
  const photos = completion.photoUrls ?? []
  return (
    <div className="sc-evidence">
      <h3 className="sc-subheading">Your completion note</h3>
      <p className="sc-text">{completion.completionNote ? `“${completion.completionNote}”` : 'No note was added.'}</p>
      {photos.length > 0 && (
        <>
          <h3 className="sc-subheading">Photos</h3>
          <div className="sc-photo-grid">
            {photos.map((url, index) => <PhotoThumb key={url} url={url} index={index} />)}
          </div>
        </>
      )}
    </div>
  )
}

const PAYOUT_LABELS = {
  PENDING: { badge: 'Payout pending', value: 'Pending release', tone: 'blue' },
  ON_HOLD: { badge: 'Payout on hold', value: 'On hold', tone: 'amber' },
  RELEASED: { badge: 'Paid out', value: 'Released', tone: 'green' },
}

/** "Nimal Perera" -> "NP" (at most two letters). */
function initials(name) {
  return (name ?? 'C').split(/\s+/).filter(Boolean).slice(0, 2).map((part) => part[0].toUpperCase()).join('') || 'C'
}

function CompletedBody({ completion, booking, earnings, review, onReplyToReview, onViewDetails }) {
  const auto = completion.confirmationType === 'AUTO'
  const release = payoutReleaseDate(completion.confirmedAt)
  const payout = PAYOUT_LABELS[earnings?.payoutStatus] ?? PAYOUT_LABELS.PENDING
  const [date, time] = formatDateTime(completion.confirmedAt).split(' · ')

  return (
    <>
      <p className="sc-callout sc-callout--success">
        <CompletionIcon name="checkCircle" />
        <span>
          <strong>
            {auto
              ? `Confirmed automatically on ${date} at ${time}`
              : `${booking.customerName ?? review?.customerName ?? 'The customer'} confirmed the service on ${date} at ${time}`}.
          </strong>
          {' '}This booking is completed.
        </span>
      </p>

      {(earnings || review) && (
        <div className="sc-panels sc-panels--provider">
          {earnings && (
            <div className="sc-panel">
              <div className="sc-panel__header">
                <CompletionIcon name="wallet" />
                <h3 className="sc-panel__title">Earnings</h3>
                <span className={`sc-badge sc-badge--${payout.tone}`}><span className="sc-badge__dot" aria-hidden="true" />{payout.badge}</span>
              </div>
              <dl className="sc-rows">
                <div><dt>Booking amount</dt><dd><strong>{earnings.amountLabel}</strong></dd></div>
                <div><dt>Payout status</dt><dd className={`sc-tone-${payout.tone}`}>{payout.value}</dd></div>
              </dl>
              {release && earnings.payoutStatus !== 'RELEASED' && (
                <p className="sc-muted sc-panel__foot">
                  Released on <strong>{formatShortDate(release)}</strong> if no dispute is raised within {PAYOUT_RELEASE_HOURS} hours.
                </p>
              )}
            </div>
          )}
          {review && (
            <div className="sc-panel">
              <div className="sc-panel__header">
                <span className="sc-star" aria-hidden="true">☆</span>
                <h3 className="sc-panel__title">Customer review</h3>
                {review.status === 'PUBLISHED' && (
                  <span className="sc-badge sc-badge--green"><span className="sc-badge__dot" aria-hidden="true" />Published</span>
                )}
              </div>
              <div className="sc-review__author">
                <span className="sc-review__avatar" aria-hidden="true">{initials(review.customerName)}</span>
                <div>
                  <p className="sc-review__name">{review.customerName ?? 'Customer'}</p>
                  <p className="sc-review__stars" aria-label={`${review.rating} out of 5 stars`}>
                    {'★'.repeat(review.rating)}<span className="sc-review__stars--empty">{'★'.repeat(5 - review.rating)}</span>
                  </p>
                </div>
              </div>
              {review.comment && <p className="sc-text">“{review.comment}”</p>}
              {onReplyToReview && (
                <Button variant="outline" size="small" icon={<CompletionIcon name="reply" size={16} />} onClick={onReplyToReview}>
                  Reply to review
                </Button>
              )}
            </div>
          )}
        </div>
      )}

      <div className="sc-footer-row sc-footer-row--provider">
        <p className="sc-muted">Completion note and photos are kept with this booking.</p>
        <div className="sc-actions">
          <Button variant="outline" icon={<CompletionIcon name="image" />} onClick={onViewDetails}>
            View completion details
          </Button>
          {earnings?.url && (
            <a className="shared-btn shared-btn--primary shared-btn--medium sc-link-btn" href={earnings.url}>
              <CompletionIcon name="wallet" /> View earnings
            </a>
          )}
        </div>
      </div>
    </>
  )
}
