import { useEffect, useState } from 'react'
import { Link, useParams } from 'react-router-dom'

import { Alert, PageLoader, useToast } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { ProviderPage } from '../../../shared/layouts/provider'
import { ServiceCompletionCard } from '../../completion-reviews'
import { EmptyBox, StatusBadge } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { CancelBookingModal } from '../components/CancelBookingModal'
import { DeclineRequestModal } from '../components/DeclineRequestModal'
import { PendingRescheduleCard, RescheduleModal } from '../components/Reschedule'
import { canRequestNewTime, startTimePassed } from '../utils/scheduling'
import { BOOKING_STATUS, HAPPY_PATH } from '../config/bookingStatus'
import {
  DEADLINE_SOON_MINUTES,
  PROVIDER_BOOKINGS_PATH,
  PROVIDER_TIMELINE_LABELS,
  providerBookingPath,
} from '../config/providerBooking'
import { useAcceptRequest } from '../hooks/useAcceptRequest'
import { useBookingDetails } from '../hooks/useBookingDetails'
import { deadlineState, useNow } from '../hooks/useNow'
import { paymentStateOf } from '../utils/paymentState'
import { isRequestCancelled } from '../services/bookingApi'
import { getCalendar, getCustomerNames, getSeries } from '../services/providerBookingApi'
import {
  formatAddress,
  formatClock,
  formatDateTime,
  formatDay,
  formatDuration,
  formatMoney,
  formatShortDateTime,
  formatTimeRange,
  initialsOf,
  minutesOf,
  timeLeft,
} from '../utils/format'
import styles from '../booking.module.css'

const S = BOOKING_STATUS
const HOLDS_TIME = [S.PENDING_PROVIDER, S.AWAITING_PAYMENT, S.CONFIRMED, S.IN_PROGRESS, S.COMPLETION_PENDING]

const PAYMENT_LABEL = {
  [S.PENDING_PROVIDER]: 'Not paid – request pending',
  [S.AWAITING_PAYMENT]: 'Waiting for the customer to pay',
  [S.CONFIRMED]: 'Paid by customer',
  [S.IN_PROGRESS]: 'Paid by customer',
  [S.COMPLETION_PENDING]: 'Paid by customer',
  [S.COMPLETED]: 'Paid by customer',
  [S.DISPUTED]: 'Paid – under review',
  [S.REFUNDED]: 'Refunded to customer',
  [S.PARTIALLY_REFUNDED]: 'Partly refunded to customer',
}

function timelineOf(booking) {
  const done = (booking.timeline ?? []).map((entry, index) => ({
    key: `done-${index}`,
    label: PROVIDER_TIMELINE_LABELS[entry.toStatus] ?? entry.toStatus,
    at: entry.changedAt,
    reason: [S.CANCELLED_BY_CUSTOMER, S.CANCELLED_BY_PROVIDER, S.DECLINED].includes(entry.toStatus) ? entry.reason : null,
    done: true,
  }))
  const reached = HAPPY_PATH.reduce(
    (last, status, index) => ((booking.timeline ?? []).some((e) => e.toStatus === status) ? index : last),
    -1,
  )
  const onPath = HAPPY_PATH.includes(booking.status) || booking.status === S.COMPLETION_PENDING
  const future = onPath
    ? HAPPY_PATH.slice(reached + 1).map((s) => ({ key: `next-${s}`, label: PROVIDER_TIMELINE_LABELS[s], done: false }))
    : []
  return [...done, ...future]
}

/** The provider's other bookings on the same day, and whether this one clashes with any of them. */
function useYourDay(booking) {
  const [state, setState] = useState({ key: null, events: [] })
  const date = booking?.localDate
  const key = booking ? `${booking.id}#${date}#${booking.status}` : null

  useEffect(() => {
    if (!key || !date) return undefined
    const controller = new AbortController()
    getCalendar({ from: date, to: date }, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) setState({ key, events: data?.events ?? [], day: data?.days?.[0] ?? null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) setState({ key, events: [], failed: true })
      })
    return () => controller.abort()
  }, [key, date])

  return state.key === key ? state : { events: [], loading: true }
}

function YourDay({ booking, day }) {
  if (day.loading || day.failed) return null
  const start = minutesOf(booking.localStart)
  const end = minutesOf(booking.localEnd)
  const others = day.events
    .filter((e) => e.bookingId !== booking.id && HOLDS_TIME.includes(e.status))
    .sort((a, b) => String(a.localStart).localeCompare(String(b.localStart)))
  const clashes = others.filter((e) => minutesOf(e.localStart) < end && minutesOf(e.localEnd) > start)
  const rows = [...others, { bookingId: booking.id, self: true, localStart: booking.localStart, localEnd: booking.localEnd }]
    .sort((a, b) => String(a.localStart).localeCompare(String(b.localStart)))

  return (
    <section className={styles.card} aria-labelledby="bk-day-title">
      <h2 id="bk-day-title" className={styles.cardTitle}>
        Your day · {formatDay(booking.localDate, { withYear: false })}
      </h2>
      {day.day && !day.day.working && (
        <p className={styles.muted} style={{ marginTop: 0 }}>
          {day.day.blocked ? 'You blocked this date.' : 'This is outside your working days.'}
        </p>
      )}
      <ul className={styles.dayList}>
        {rows.map((e) => (
          <li key={e.bookingId} className={`${styles.dayItem} ${e.self ? styles.dayItemSelf : ''}`}>
            <span className={styles.small}>{formatTimeRange(e.localStart, e.localEnd)}</span>
            <strong>{e.self ? 'This booking' : (e.serviceTitle ?? 'Booking')}</strong>
          </li>
        ))}
      </ul>
      {clashes.length === 0 ? (
        <p className={`${styles.hint} ${styles.okText}`}>
          <BookingIcon name="check" size={16} />
          <span>No clash with your other bookings</span>
        </p>
      ) : (
        <p className={`${styles.hint} ${styles.noteWarn}`}>
          <BookingIcon name="warning" size={16} />
          <span>Overlaps with {clashes.length} other booking{clashes.length > 1 ? 's' : ''}</span>
        </p>
      )}
    </section>
  )
}

/**
 * Every visit of the recurring booking on one page, so the provider sees all dates and times before accepting
 * and can move between the visits later. The visit being viewed is marked.
 */
function SeriesVisits({ state, series, currentId, pending, onRetry }) {
  if (state === 'loading') {
    return (
      <section className={styles.card} aria-labelledby="bk-pseries-title" aria-busy="true">
        <h2 id="bk-pseries-title" className={styles.cardTitle}>
          <BookingIcon name="repeat" size={20} /> {pending ? 'Visits in this request' : 'All visits'}
        </h2>
        <p className={styles.muted} role="status" style={{ margin: 0 }}>
          Loading all visits…
        </p>
      </section>
    )
  }
  if (state === 'error') {
    return (
      <section className={styles.card} aria-labelledby="bk-pseries-title">
        <h2 id="bk-pseries-title" className={styles.cardTitle}>
          <BookingIcon name="repeat" size={20} /> {pending ? 'Visits in this request' : 'All visits'}
        </h2>
        <Alert variant="error" title="The visits could not be loaded">
          {pending ? 'Check every date before accepting the request. ' : ''}Please check your connection and try again.
        </Alert>
        <div style={{ marginTop: 12 }}>
          <Button variant="outline" size="small" onClick={onRetry}>
            Try again
          </Button>
        </div>
      </section>
    )
  }
  if (!series?.visits?.length) return null
  return (
    <section className={styles.card} aria-labelledby="bk-pseries-title">
      <div className={styles.cardHeaderRow}>
        <h2 id="bk-pseries-title" className={styles.cardTitle}>
          <BookingIcon name="repeat" size={20} /> {pending ? 'Visits in this request' : 'All visits'} · {series.visits.length}
        </h2>
        {series.ref && <span className={styles.small}>Ref {series.ref}</span>}
      </div>
      <ol className={styles.visitList} aria-label="Visits">
        {series.visits.map((visit) => {
          const current = visit.bookingId === currentId
          return (
            <li key={visit.bookingId} className={`${styles.visitItem} ${current ? styles.visitCurrent : ''}`}>
              <div className={styles.visitText}>
                <p className={styles.visitTitle}>
                  Visit {visit.index} · {formatDay(visit.localDate, { withYear: false })} · {formatClock(visit.localStart)}
                </p>
                <p className={styles.small}>{visit.ref}</p>
              </div>
              <div className={styles.actions}>
                <StatusBadge status={visit.status} />
                {current ? (
                  <span className={styles.small} aria-current="page">
                    Viewing
                  </span>
                ) : (
                  <Link to={providerBookingPath(visit.bookingId)} className={styles.linkButton}>
                    View
                  </Link>
                )}
              </div>
            </li>
          )
        })}
      </ol>
    </section>
  )
}

/** Booking Request Details (S12) and Booking Details – provider view (S16). */
export function ProviderBookingDetailsPage() {
  const { bookingId } = useParams()
  const toast = useToast()
  const { status, booking, reload } = useBookingDetails(bookingId)
  const [customerName, setCustomerName] = useState({ key: null, name: null })
  // Recurring series: { key, status: 'ready' | 'error', data }. A key belongs to one visit version and one try.
  const [series, setSeries] = useState({ key: null, status: null, data: null })
  const [seriesAttempt, setSeriesAttempt] = useState(0)
  const [declineOpen, setDeclineOpen] = useState(false)
  const [cancelOpen, setCancelOpen] = useState(false)
  const [rescheduleOpen, setRescheduleOpen] = useState(false)
  const { accept, busyId } = useAcceptRequest(() => reload())
  const day = useYourDay(status === 'ready' && booking?.status === S.PENDING_PROVIDER ? booking : null)
  const now = useNow()

  useEffect(() => {
    if (status !== 'ready') return undefined
    const controller = new AbortController()
    getCustomerNames([bookingId], controller.signal)
      .then((names) => setCustomerName({ key: bookingId, name: names[bookingId] ?? null }))
      .catch(() => {})
    return () => controller.abort()
  }, [status, bookingId])

  const seriesId = status === 'ready' ? booking?.seriesId : null
  // Reloaded whenever this visit changes (new time approved, accepted, cancelled …) so the visit list matches it.
  const visitVersion =
    status === 'ready' ? `${booking.slotStart}#${booking.status}#${booking.pendingReschedule?.id ?? ''}` : null
  const seriesKey = seriesId ? `${seriesId}#${visitVersion}#${seriesAttempt}` : null
  useEffect(() => {
    if (!seriesKey) return undefined
    // An older request (previous visit version or try) is aborted, so it can never overwrite newer data.
    const controller = new AbortController()
    getSeries(seriesId, controller.signal)
      .then((data) => {
        if (controller.signal.aborted) return
        const ok = data && data.seriesId === seriesId && Array.isArray(data.visits) && data.visits.length > 0
        setSeries({ key: seriesKey, status: ok ? 'ready' : 'error', data: ok ? data : null })
      })
      .catch(() => {
        if (!controller.signal.aborted) setSeries({ key: seriesKey, status: 'error', data: null })
      })
    return () => controller.abort()
  }, [seriesId, seriesKey])

  if (status === 'loading') {
    return <PageLoader label="Loading booking" />
  }

  if (status !== 'ready') {
    return (
      <ProviderPage title="Booking" plain>
        <div className={styles.card}>
          {status === 'notFound' ? (
            <EmptyBox
              icon="search"
              title="Booking not found"
              message="It may have been removed or it is not one of your bookings."
              actionLabel="Back to Bookings"
              actionTo={PROVIDER_BOOKINGS_PATH}
            />
          ) : (
            <EmptyBox
              icon="warning"
              title="The booking could not be loaded"
              message="Please check your connection and try again."
              actionLabel="Try again"
              onAction={reload}
            />
          )}
        </div>
      </ProviderPage>
    )
  }

  const name = customerName.key === bookingId ? customerName.name : null
  const pending = booking.status === S.PENDING_PROVIDER
  const price = booking.price ?? {}
  const seriesState = !seriesId ? null : series.key === seriesKey ? series.status : 'loading'
  const seriesData = seriesState === 'ready' ? series.data : null
  const visits = seriesData ? (seriesData.totalVisits ?? seriesData.visits?.length ?? 0) : 0
  // A whole series is accepted only after its current visit list was loaded and shown.
  const acceptBlocked = Boolean(booking.seriesId) && seriesState !== 'ready'
  const request = { ...booking, customerName: name, seriesId: booking.seriesId ?? null }
  const left = timeLeft(booking.responseDeadline, now)
  const { expired, soon } = deadlineState(booking.responseDeadline, now, DEADLINE_SOON_MINUTES)
  const cancellable = [S.AWAITING_PAYMENT, S.CONFIRMED, S.IN_PROGRESS].includes(booking.status)
  const area = booking.addressVisible ? formatAddress(booking.address) : booking.address?.district

  const onCancelled = (result) => {
    setCancelOpen(false)
    const penalty = Number(result?.paid?.penaltyAmount)
    toast.success(
      penalty > 0
        ? `Booking cancelled. The customer gets a full refund; ${formatMoney(penalty, result.paid.currency)} will be deducted from your earnings.`
        : 'Booking cancelled. The customer has been told.',
    )
    reload()
  }

  return (
    <ProviderPage
      title={
        <span className={styles.titleRow}>
          {pending ? 'Booking request' : (booking.serviceTitle ?? 'Booking')}
          <StatusBadge status={booking.status} />
        </span>
      }
      plain
    >
      <div className={styles.page}>
        <nav aria-label="Breadcrumb" className={styles.crumbs}>
          <Link to={PROVIDER_BOOKINGS_PATH}>Bookings</Link>
          <span aria-hidden="true">›</span>
          <span aria-current="page">{booking.ref}</span>
        </nav>

        {pending && expired && (
          <Alert
            variant="warning"
            title="Response time has passed"
            action={{ label: 'Refresh', onClick: reload }}
          >
            This request can no longer be accepted or declined. Refresh to see its latest status.
          </Alert>
        )}
        {pending && booking.responseDeadline && !expired && (
          <Alert variant={soon ? 'warning' : 'info'} title={soon ? 'Deadline soon' : 'Waiting for your answer'}>
            Respond by <strong>{formatDateTime(booking.responseDeadline)}</strong>
            {left ? ` · ${left} left` : ''}. Unanswered requests expire automatically.
          </Alert>
        )}
        {booking.status === S.AWAITING_PAYMENT && booking.paymentDueAt && (
          <Alert variant="info">
            You accepted this request. The customer has until <strong>{formatDateTime(booking.paymentDueAt)}</strong> to
            pay; then the booking is confirmed.
          </Alert>
        )}
        {booking.seriesId && (
          <Alert variant="info" title={pending ? 'Recurring request' : 'Recurring booking'}>
            This visit is part of a series{visits ? ` of ${visits} visits` : ''}.
            {pending ? ' Accepting or declining applies to every visit – check all dates below.' : ' All visits are listed below.'}
          </Alert>
        )}
        {startTimePassed(booking, now) && (
          <Alert variant="warning" title="The start time has passed">
            This paid booking has not been started. Start the service when you arrive, or report a no-show if the
            customer was not available.
          </Alert>
        )}

        <div className={styles.twoColumn}>
          <div className={styles.mainColumn}>
            <section className={`${styles.card} ${styles.providerCard}`} aria-label="Customer">
              <span className={`${styles.avatar} ${styles.avatarWarm}`} aria-hidden="true">
                {initialsOf(name)}
              </span>
              <div className={styles.providerText}>
                <p className={styles.providerName}>{name ?? 'Customer'}</p>
                <p className={styles.small}>Booking {booking.ref}</p>
              </div>
              <Link
                to={`/provider/messages/${encodeURIComponent(booking.id)}`}
                className={`${styles.btnLink} shared-btn shared-btn--secondary shared-btn--small`}
              >
                Message customer
              </Link>
            </section>

            <section className={styles.card} aria-labelledby="bk-req-title">
              <h2 id="bk-req-title" className={styles.cardTitle}>
                {pending ? 'Request details' : 'Booking information'}
              </h2>
              <dl className={styles.rows}>
                <div className={styles.row}>
                  <dt>Service</dt>
                  <dd>{booking.serviceTitle}</dd>
                </div>
                <div className={styles.row}>
                  <dt>Date</dt>
                  <dd>{formatDay(booking.localDate)}</dd>
                </div>
                <div className={styles.row}>
                  <dt>Time</dt>
                  <dd>
                    {formatTimeRange(booking.localStart, booking.localEnd)}
                    {booking.durationMinutes ? ` (${formatDuration(booking.durationMinutes)})` : ''}
                  </dd>
                </div>
                <div className={styles.row}>
                  <dt>{booking.addressVisible ? 'Address' : 'Area'}</dt>
                  <dd>{area || '—'}</dd>
                </div>
              </dl>
              {!booking.addressVisible && (
                <p className={styles.hint}>
                  <BookingIcon name="lock" size={16} />
                  <span>The full address is shown after the customer pays.</span>
                </p>
              )}
              {booking.notes && (
                <>
                  <h3 className={styles.slotGroupTitle} style={{ marginTop: 18 }}>
                    Customer notes
                  </h3>
                  <p className={styles.inset} style={{ margin: 0, padding: '12px 16px' }}>
                    {booking.notes}
                  </p>
                </>
              )}
            </section>

            {booking.seriesId && (
              <SeriesVisits
                state={seriesState}
                series={seriesData}
                currentId={booking.id}
                pending={pending}
                onRetry={() => setSeriesAttempt((n) => n + 1)}
              />
            )}

            {pending && !expired && (
              <section className={`${styles.card} ${styles.decisionBar}`} aria-label="Decision">
                <div>
                  <p className={styles.small} style={{ margin: 0 }}>
                    Service price
                  </p>
                  <p className={styles.totalAmount} style={{ margin: 0 }}>
                    {formatMoney(price.totalPrice, price.currency)}
                  </p>
                </div>
                <div className={styles.actions}>
                  <Button variant="outline" onClick={() => setDeclineOpen(true)} disabled={busyId === booking.id}>
                    Decline
                  </Button>
                  <Button
                    icon={<BookingIcon name="check" size={18} />}
                    onClick={() => accept(request)}
                    loading={busyId === booking.id}
                    disabled={acceptBlocked}
                  >
                    {booking.seriesId ? 'Accept all visits' : 'Accept request'}
                  </Button>
                </div>
                {acceptBlocked && (
                  <p className={styles.small} role="status" style={{ margin: 0, flexBasis: '100%' }}>
                    {seriesState === 'error'
                      ? 'Load the visits again to accept the whole series.'
                      : 'Accept is available once all visits are shown.'}
                  </p>
                )}
              </section>
            )}

            <PendingRescheduleCard
              booking={booking}
              onChanged={(message, variant = 'success') => {
                toast[variant](message)
                reload()
              }}
            />

            {/* WP08 Service Completion (agreed on 19/10): below the booking summary, above the timeline.
                The card shows itself only for statuses of the completion flow (from CONFIRMED on). */}
            <ServiceCompletionCard
              bookingId={booking.id}
              status={booking.status}
              slotStart={booking.slotStart}
              slotEnd={booking.slotEnd}
              bookingRef={booking.ref}
              serviceTitle={booking.serviceTitle}
              customerName={name ?? undefined}
              role="PROVIDER"
              onStatusChange={reload}
            />

            {!pending && (
              <section className={styles.card} aria-labelledby="bk-ptimeline-title">
                <h2 id="bk-ptimeline-title" className={styles.cardTitle}>
                  Timeline
                </h2>
                <ol className={styles.timeline}>
                  {timelineOf(booking).map((item) => (
                    <li
                      key={item.key}
                      className={`${styles.timelineItem} ${item.done ? styles.timelineDone : styles.timelineFuture}`}
                    >
                      <span className={styles.timelineDot} aria-hidden="true" />
                      <div className={styles.timelineText}>
                        <p className={styles.timelineLabel}>{item.label}</p>
                        {item.at && <p className={styles.small}>{formatShortDateTime(item.at)}</p>}
                        {item.reason && <p className={styles.muted}>{item.reason}</p>}
                      </div>
                    </li>
                  ))}
                </ol>
              </section>
            )}
          </div>

          <div className={styles.sideColumn}>
            {pending ? (
              <YourDay booking={booking} day={day} />
            ) : (
              <>
                <section className={styles.card} aria-labelledby="bk-earn-title">
                  <h2 id="bk-earn-title" className={styles.cardTitle}>
                    Earnings
                  </h2>
                  <dl className={styles.rows}>
                    <div className={styles.row}>
                      <dt>Service price</dt>
                      <dd>{formatMoney(price.totalPrice, price.currency)}</dd>
                    </div>
                    <div className={styles.row}>
                      <dt>Payment</dt>
                      {/* Closed bookings: same timeline-based rule as the customer page (PR #81 F4). */}
                      <dd>{PAYMENT_LABEL[booking.status] ?? paymentStateOf(booking).label}</dd>
                    </div>
                  </dl>
                  <Link to="/provider/earnings" className={styles.linkButton} style={{ display: 'inline-block', marginTop: 14 }}>
                    See earnings
                  </Link>
                </section>
                {(canRequestNewTime(booking) || cancellable) && (
                  <section className={styles.card} aria-labelledby="bk-pactions-title">
                    <h2 id="bk-pactions-title" className={styles.cardTitle}>
                      Actions
                    </h2>
                    <div className={styles.stack}>
                      {canRequestNewTime(booking) && (
                        <Button variant="outline" className={styles.fullWidth} onClick={() => setRescheduleOpen(true)}>
                          Request new time
                        </Button>
                      )}
                      {cancellable && (
                        <>
                          <Button
                            variant="outline"
                            className={`${styles.fullWidth} ${styles.dangerOutline}`}
                            onClick={() => setCancelOpen(true)}
                          >
                            Cancel booking
                          </Button>
                          {booking.status !== S.AWAITING_PAYMENT && (
                            <p className={`${styles.hint} ${styles.noteWarn}`} style={{ justifyContent: 'center', marginTop: 0 }}>
                              <BookingIcon name="warning" size={16} />
                              <span>A penalty applies – shown before you confirm</span>
                            </p>
                          )}
                        </>
                      )}
                    </div>
                  </section>
                )}
              </>
            )}
          </div>
        </div>
      </div>

      <DeclineRequestModal
        request={declineOpen ? request : null}
        isOpen={declineOpen}
        onClose={() => setDeclineOpen(false)}
        onDeclined={() => {
          setDeclineOpen(false)
          toast.success('Request declined. The customer has been told.')
          reload()
        }}
      />
      <CancelBookingModal booking={booking} isOpen={cancelOpen} onClose={() => setCancelOpen(false)} onCancelled={onCancelled} />
      <RescheduleModal
        booking={booking}
        isOpen={rescheduleOpen}
        onClose={() => setRescheduleOpen(false)}
        onRequested={() => {
          setRescheduleOpen(false)
          toast.success('Request for a new time sent. The customer has to approve it.')
          reload()
        }}
      />
    </ProviderPage>
  )
}
