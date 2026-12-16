import { useState } from 'react'
import { Link, useParams } from 'react-router-dom'

import { Alert, PageLoader, useToast } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { CustomerPage } from '../../../shared/layouts/customer'
import { ServiceCompletionCard } from '../../completion-reviews'
import { EmptyBox, StatusBadge } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { CancelBookingModal } from '../components/CancelBookingModal'
import { PendingRescheduleCard, RescheduleModal } from '../components/Reschedule'
import { canRequestNewTime, startTimePassed } from '../utils/scheduling'
import { useNow } from '../hooks/useNow'
import {
  BOOKING_STATUS,
  CANCELLABLE_PAID_STATUSES,
  HAPPY_PATH,
  TIMELINE_LABELS,
  WITHDRAWABLE_STATUSES,
} from '../config/bookingStatus'
import { useBookingDetails } from '../hooks/useBookingDetails'
import { paymentStateOf } from '../utils/paymentState'
import { bookServicePath, CUSTOMER_BOOKINGS_PATH, seriesDetailsPath } from '../routes/bookingPaths'
import {
  formatAddress,
  formatDateTime,
  formatDay,
  formatDuration,
  formatMoney,
  formatShortDate,
  formatShortDateTime,
  formatTimeRange,
  initialsOf,
} from '../utils/format'
import styles from '../booking.module.css'

const S = BOOKING_STATUS

/** Status changes that happened, then the remaining normal steps greyed out. */
function timelineOf(booking) {
  const done = (booking.timeline ?? []).map((entry, index) => ({
    key: `done-${index}`,
    label: TIMELINE_LABELS[entry.toStatus] ?? entry.toStatus,
    at: entry.changedAt,
    reason: [S.CANCELLED_BY_CUSTOMER, S.CANCELLED_BY_PROVIDER, S.DECLINED].includes(entry.toStatus) ? entry.reason : null,
    done: true,
  }))
  const reached = HAPPY_PATH.reduce(
    (last, status, index) => ((booking.timeline ?? []).some((e) => e.toStatus === status) ? index : last),
    -1,
  )
  const stillOnPath = HAPPY_PATH.includes(booking.status) || booking.status === S.COMPLETION_PENDING
  const future = stillOnPath
    ? HAPPY_PATH.slice(reached + 1).map((status) => ({ key: `next-${status}`, label: TIMELINE_LABELS[status], done: false }))
    : []
  return [...done, ...future]
}

function lastChangeTo(booking, statuses) {
  const entries = (booking.timeline ?? []).filter((e) => statuses.includes(e.toStatus))
  return entries.at(-1) ?? null
}

/**
 * The coloured message at the top that says what is happening now and what the customer can do.
 * Withdraw / cancel live only in the Actions card, so each action has one place.
 */
function StatusPanel({ booking, providerName, now }) {
  const total = formatMoney(booking.price?.totalPrice, booking.price?.currency)
  switch (booking.status) {
    case S.PENDING_PROVIDER:
      return (
        <div className={styles.stack}>
          <Alert variant="info">
            Waiting for {providerName} to respond
            {booking.responseDeadline ? (
              <>
                {' '}– by <strong>{formatDateTime(booking.responseDeadline)}</strong>
              </>
            ) : null}
            . No payment needed yet.
          </Alert>
        </div>
      )
    case S.AWAITING_PAYMENT:
      return (
        <div className={styles.stack}>
          <Alert variant="success" title={`${providerName} accepted!`}>
            Pay <strong>{total}</strong>
            {booking.paymentDueAt ? (
              <>
                {' '}by <strong>{formatDateTime(booking.paymentDueAt)}</strong>
              </>
            ) : null}{' '}
            to confirm, or the request will expire.
          </Alert>
          <div className={styles.actions} style={{ justifyContent: 'flex-start' }}>
            <Link
              to={`/customer/payments/checkout/${encodeURIComponent(booking.id)}`}
              className="shared-btn shared-btn--primary shared-btn--medium"
              style={{ textDecoration: 'none' }}
            >
              <span className="shared-btn__icon" aria-hidden="true">
                <BookingIcon name="card" size={18} />
              </span>
              <span>Pay now</span>
            </Link>
          </div>
        </div>
      )
    case S.CANCELLED_BY_CUSTOMER:
    case S.CANCELLED_BY_PROVIDER:
    case S.DECLINED:
    case S.EXPIRED: {
      const change = lastChangeTo(booking, [booking.status])
      const on = change?.changedAt ? ` on ${formatShortDate(change.changedAt)}` : ''
      const text = {
        [S.CANCELLED_BY_CUSTOMER]: `You cancelled this booking${on}.`,
        [S.CANCELLED_BY_PROVIDER]: `${providerName} cancelled this booking${on}.`,
        [S.DECLINED]: `${providerName} declined this request${on}.`,
        [S.EXPIRED]: 'This request expired before it was confirmed. You were not charged.',
      }[booking.status]
      return (
        <div className={styles.stack}>
          <Alert variant="info">{text}</Alert>
          {booking.listingId && (
            <div>
              <Link to={bookServicePath(booking.listingId)} className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`}>
                <span>Book again</span>
              </Link>
            </div>
          )}
        </div>
      )
    }
    case S.CONFIRMED:
      // Paid bookings never expire; a visit whose start passed without "Start service" is followed up instead.
      return startTimePassed(booking, now) ? (
        <Alert variant="warning" title="The start time has passed">
          {providerName} has not started this service yet. If the provider is late, send them a message from this page.
          A new time can only be requested before the visit starts. If the provider did not come, please don&apos;t
          cancel – cancelling now gives no refund. Our support team follows up every paid booking that was not started.
        </Alert>
      ) : null
    default:
      return null
  }
}

/** Booking Details – customer view (S06). */
export function BookingDetailsPage() {
  const { bookingId } = useParams()
  const toast = useToast()
  const { status, booking, provider, reload } = useBookingDetails(bookingId)
  const [cancelOpen, setCancelOpen] = useState(false)
  const [rescheduleOpen, setRescheduleOpen] = useState(false)
  const now = useNow(60_000)

  if (status === 'loading') {
    return <PageLoader label="Loading booking" />
  }

  const crumbs = [
    { label: 'Home', to: '/' },
    { label: 'My Bookings', to: CUSTOMER_BOOKINGS_PATH },
  ]

  if (status !== 'ready') {
    return (
      <CustomerPage title="Booking" breadcrumbs={crumbs}>
        <div className={styles.card}>
          {status === 'notFound' ? (
            <EmptyBox
              icon="search"
              title="Booking not found"
              message="It may have been removed or you don't have access."
              actionLabel="Back to My Bookings"
              actionTo={CUSTOMER_BOOKINGS_PATH}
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
      </CustomerPage>
    )
  }

  const providerName = provider?.name ?? 'The provider'
  const withdrawable = WITHDRAWABLE_STATUSES.includes(booking.status)
  const cancellable = CANCELLABLE_PAID_STATUSES.includes(booking.status)
  const price = booking.price ?? {}
  const payment = paymentStateOf(booking)
  const canMove = canRequestNewTime(booking)

  const onRescheduleChanged = (message, variant = 'success') => {
    toast[variant](message)
    reload()
  }

  const onCancelled = (result, { withdraw }) => {
    setCancelOpen(false)
    const refund = Number(result?.paid?.refundAmount)
    toast.success(
      withdraw
        ? 'Request withdrawn. There is no charge.'
        : refund > 0
          ? `Booking cancelled. ${formatMoney(refund, result.paid.currency)} will be refunded to you.`
          : 'Booking cancelled.',
    )
    reload()
  }

  return (
    <CustomerPage
      title={
        <span className={styles.titleRow}>
          {booking.serviceTitle ?? 'Booking'}
          <StatusBadge status={booking.status} />
        </span>
      }
      breadcrumbs={[...crumbs, { label: booking.ref ?? 'Booking' }]}
    >
      <div className={`${styles.page} ${styles.twoColumn}`}>
        <div className={styles.mainColumn}>
          <StatusPanel booking={booking} providerName={providerName} now={now} />

          {booking.seriesId && (
            <Alert variant="info" title="Part of a recurring booking">
              <Link to={seriesDetailsPath(booking.seriesId)} className={styles.linkButton}>
                View all visits
              </Link>
            </Alert>
          )}

          <PendingRescheduleCard booking={booking} onChanged={onRescheduleChanged} />

          <section className={styles.card} aria-labelledby="bk-info-title">
            <h2 id="bk-info-title" className={styles.cardTitle}>
              Booking information
            </h2>
            <dl className={styles.rows}>
              <div className={styles.row}>
                <dt>Reference</dt>
                <dd>{booking.ref}</dd>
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
                <dt>Address</dt>
                <dd>{formatAddress(booking.address) || '—'}</dd>
              </div>
              {booking.notes && (
                <div className={styles.row}>
                  <dt>Your notes</dt>
                  <dd style={{ fontWeight: 500 }}>{booking.notes}</dd>
                </div>
              )}
            </dl>
          </section>

          {/* Shown only when the provider's public profile could be loaded (WP04). */}
          {provider?.name && (
            <section className={`${styles.card} ${styles.providerCard}`} aria-label="Provider">
              <span className={styles.avatar} aria-hidden="true">
                {initialsOf(provider?.name)}
              </span>
              <div className={styles.providerText}>
                <p className={styles.providerName}>{provider.name}</p>
                {provider?.rating != null && (
                  <p className={styles.serviceMeta}>
                    <BookingIcon name="star" size={15} filled className={styles.star} />
                    {provider.rating.toFixed(1)}
                    {provider.reviewCount != null ? ` (${provider.reviewCount})` : ''}
                  </p>
                )}
              </div>
              <Link
                to={`/customer/messages/${encodeURIComponent(booking.id)}`}
                className={`${styles.btnLink} shared-btn shared-btn--secondary shared-btn--small`}
              >
                Message provider
              </Link>
            </section>
          )}

          {/* WP08 Service Completion (agreed on 19/10): below the booking summary, above the timeline.
              The card shows itself only from CONFIRMED on. */}
          <ServiceCompletionCard
            bookingId={booking.id}
            status={booking.status}
            slotStart={booking.slotStart}
            slotEnd={booking.slotEnd}
            bookingRef={booking.ref}
            serviceTitle={booking.serviceTitle}
            providerName={provider?.name}
            role="CUSTOMER"
            onStatusChange={reload}
          />

          <section className={styles.card} aria-labelledby="bk-timeline-title">
            <h2 id="bk-timeline-title" className={styles.cardTitle}>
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
        </div>

        <div className={styles.sideColumn}>
          <section className={styles.card} aria-labelledby="bk-pay-title">
            <h2 id="bk-pay-title" className={styles.cardTitle}>
              Payment
            </h2>
            <dl className={styles.rows}>
              <div className={styles.row}>
                <dt>Service price</dt>
                <dd>{formatMoney(price.totalPrice, price.currency)}</dd>
              </div>
              <div className={styles.row}>
                <dt>Status</dt>
                <dd>{payment.label}</dd>
              </div>
            </dl>
            {payment.note && (
              <p className={styles.small} style={{ margin: '8px 0 0' }}>
                {payment.note}
              </p>
            )}
          </section>

          {(canMove || withdrawable || cancellable) && (
            <section className={styles.card} aria-labelledby="bk-actions-title">
              <h2 id="bk-actions-title" className={styles.cardTitle}>
                Actions
              </h2>
              <div className={styles.stack}>
                {canMove && (
                  <Button variant="outline" className={styles.fullWidth} onClick={() => setRescheduleOpen(true)}>
                    Request new time
                  </Button>
                )}
                {withdrawable && (
                  <Button
                    variant="outline"
                    className={`${styles.fullWidth} ${styles.dangerOutline}`}
                    onClick={() => setCancelOpen(true)}
                  >
                    Withdraw request
                  </Button>
                )}
                {cancellable && (
                  <Button
                    variant="outline"
                    className={`${styles.fullWidth} ${styles.dangerOutline}`}
                    onClick={() => setCancelOpen(true)}
                  >
                    Cancel booking
                  </Button>
                )}
              </div>
            </section>
          )}
        </div>
      </div>

      <CancelBookingModal
        booking={booking}
        isOpen={cancelOpen}
        onClose={() => setCancelOpen(false)}
        onCancelled={onCancelled}
      />
      <RescheduleModal
        booking={booking}
        isOpen={rescheduleOpen}
        onClose={() => setRescheduleOpen(false)}
        onRequested={() => {
          setRescheduleOpen(false)
          toast.success('Request for a new time sent. The provider has to approve it.')
          reload()
        }}
      />
    </CustomerPage>
  )
}
