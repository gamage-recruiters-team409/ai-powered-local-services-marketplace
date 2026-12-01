import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'

import { Alert, Skeleton, useToast } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { BOOKING_STATUS } from '../config/bookingStatus'
import { DEADLINE_SOON_MINUTES, providerBookingPath } from '../config/providerBooking'
import { useAcceptRequest } from '../hooks/useAcceptRequest'
import { getBooking, isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { getCustomerNames, listProviderBookings } from '../services/providerBookingApi'
import { formatDay, formatMoney, formatTimeRange, initialsOf, minutesUntil, timeLeft } from '../utils/format'
import styles from '../booking.module.css'
import { EmptyBox, StatusBadge } from './BookingParts'
import { BookingIcon } from './BookingIcon'
import { DeclineRequestModal } from './DeclineRequestModal'

const MAX_REQUESTS = 50

/**
 * Pending requests, soonest deadline first. Each request is read in full (deadline, series) and the visits of
 * one recurring request are shown as one card, because a series is accepted or declined as a whole.
 */
async function loadRequests(signal) {
  const page = await listProviderBookings({ statuses: [BOOKING_STATUS.PENDING_PROVIDER], size: MAX_REQUESTS }, signal)
  const items = page?.content ?? []
  const [details, names] = await Promise.all([
    Promise.all(items.map((item) => getBooking(item.id, signal).catch(() => null))),
    getCustomerNames(items.map((item) => item.id), signal),
  ])
  const bySeries = new Map()
  const requests = []
  items.forEach((item, index) => {
    const detail = details[index]
    const request = {
      ...item,
      seriesId: detail?.seriesId ?? null,
      responseDeadline: detail?.responseDeadline ?? null,
      customerName: names[item.id] ?? null,
      visits: 1,
    }
    if (request.seriesId) {
      const first = bySeries.get(request.seriesId)
      if (first) {
        first.visits += 1
        if (request.slotStart < first.slotStart) {
          Object.assign(first, { ...request, visits: first.visits })
        }
        return
      }
      bySeries.set(request.seriesId, request)
    }
    requests.push(request)
  })
  return requests.sort((a, b) => String(a.responseDeadline ?? a.slotStart).localeCompare(String(b.responseDeadline ?? b.slotStart)))
}

const FILTERS = [
  { id: 'all', label: 'All', test: () => true },
  { id: 'single', label: 'Single', test: (r) => !r.seriesId },
  { id: 'series', label: 'Series', test: (r) => Boolean(r.seriesId) },
]

function RequestCard({ request, busy, onAccept, onDecline }) {
  const left = timeLeft(request.responseDeadline)
  const minutesLeft = minutesUntil(request.responseDeadline)
  const soon = minutesLeft !== null && minutesLeft <= DEADLINE_SOON_MINUTES
  const area = request.district
  return (
    <li className={`${styles.bookingRow} ${soon ? styles.rowUrgent : ''}`}>
      <span className={`${styles.avatar} ${styles.avatarWarm}`} aria-hidden="true">
        {initialsOf(request.customerName)}
      </span>
      <div className={styles.bookingBody}>
        <div className={styles.bookingTitleRow}>
          <h2 className={styles.bookingTitle}>
            <Link to={providerBookingPath(request.id)}>{request.serviceTitle ?? 'Service'}</Link>
          </h2>
          <StatusBadge status={request.status} />
          {soon && <span className={`${styles.badge} ${styles['tone-pending']}`}>Deadline soon</span>}
        </div>
        <p className={styles.bookingMeta}>
          {[request.customerName, area, request.ref].filter(Boolean).join(' · ')}
        </p>
        <p className={styles.bookingWhen}>
          <BookingIcon name="calendar" size={18} />
          {request.seriesId ? 'From ' : ''}
          {formatDay(request.localDate, { withYear: false })} · {formatTimeRange(request.localStart, request.localEnd)}
        </p>
        {request.seriesId && (
          <p className={`${styles.bookingNote} ${styles.noteSeries}`}>
            <BookingIcon name="repeat" size={18} />
            Recurring request · {request.visits} {request.visits === 1 ? 'visit' : 'visits'} (accept or decline all)
          </p>
        )}
      </div>
      <div className={styles.bookingAside}>
        <span className={styles.price}>{formatMoney(request.totalPrice, request.currency)}</span>
        {left && (
          <span className={`${styles.bookingNote} ${soon ? styles.noteWarn : styles.noteWait}`}>
            <BookingIcon name="clock" size={16} />
            Respond in {left}
          </span>
        )}
        <div className={styles.actions}>
          <Link to={providerBookingPath(request.id)} className={`${styles.linkButton} ${styles.btnLink}`}>
            View
          </Link>
          <Button variant="outline" size="small" onClick={() => onDecline(request)} disabled={busy}>
            Decline
          </Button>
          <Button size="small" onClick={() => onAccept(request)} loading={busy}>
            Accept
          </Button>
        </div>
      </div>
    </li>
  )
}

/** Booking Requests (S11): pending requests to accept or decline before the response deadline. */
export function ProviderRequestsView() {
  const toast = useToast()
  const [attempt, setAttempt] = useState(0)
  const [result, setResult] = useState({ key: -1, requests: [], error: null })
  const [filter, setFilter] = useState('all')
  const [declining, setDeclining] = useState(null)
  const reload = () => setAttempt((n) => n + 1)
  const { accept, busyId } = useAcceptRequest(reload)

  useEffect(() => {
    const controller = new AbortController()
    loadRequests(controller.signal)
      .then((requests) => {
        if (!controller.signal.aborted) setResult({ key: attempt, requests, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setResult({ key: attempt, requests: [], error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [attempt])

  const loading = result.key !== attempt && result.key === -1
  const counts = useMemo(
    () => Object.fromEntries(FILTERS.map((f) => [f.id, result.requests.filter(f.test).length])),
    [result.requests],
  )
  const visible = result.requests.filter(FILTERS.find((f) => f.id === filter).test)

  return (
    <div className={styles.page}>
      <Alert variant="info">
        Respond within <strong>12 hours</strong> (or before 1 hour before the start). Unanswered requests expire
        automatically.
      </Alert>

      <div className={styles.toolbar} role="group" aria-label="Filter requests">
        {FILTERS.map((f) => (
          <button
            key={f.id}
            type="button"
            className={`${styles.chip} ${f.id === filter ? styles.chipActive : ''}`}
            aria-pressed={f.id === filter}
            onClick={() => setFilter(f.id)}
          >
            {f.label} <span className={styles.chipCount}>{counts[f.id] ?? 0}</span>
          </button>
        ))}
      </div>

      {loading && (
        <div className={styles.card} aria-busy="true" aria-label="Loading requests">
          <Skeleton width="60%" height={18} />
          <div style={{ height: 12 }} />
          <Skeleton width="35%" />
        </div>
      )}

      {!loading && result.error && (
        <Alert variant="error" title="Requests could not be loaded" action={{ label: 'Try again', onClick: reload }}>
          {result.error.message ?? 'Please check your connection and try again.'}
        </Alert>
      )}

      {!loading && !result.error && visible.length === 0 && (
        <div className={styles.card}>
          <EmptyBox
            icon="inbox"
            title="No booking requests"
            message="New requests from customers appear here. Keep your availability up to date to get more."
            actionLabel="Update availability"
            actionTo="/provider/availability"
          />
        </div>
      )}

      {!loading && visible.length > 0 && (
        <ul className={styles.list} aria-label="Booking requests">
          {visible.map((request) => (
            <RequestCard
              key={request.id}
              request={request}
              busy={busyId === request.id}
              onAccept={accept}
              onDecline={setDeclining}
            />
          ))}
        </ul>
      )}

      <DeclineRequestModal
        request={declining}
        isOpen={Boolean(declining)}
        onClose={() => setDeclining(null)}
        onDeclined={() => {
          setDeclining(null)
          toast.success('Request declined. The customer has been told.')
          reload()
        }}
      />
    </div>
  )
}
