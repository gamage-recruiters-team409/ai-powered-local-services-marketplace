import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'

import { Alert, Skeleton, useToast } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { BOOKING_STATUS } from '../config/bookingStatus'
import { DEADLINE_SOON_MINUTES, providerBookingPath } from '../config/providerBooking'
import { useAcceptRequest } from '../hooks/useAcceptRequest'
import { deadlineState, useNow } from '../hooks/useNow'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { getCustomerNames, listProviderBookings } from '../services/providerBookingApi'
import { formatDay, formatMoney, formatTimeRange, initialsOf, timeLeft } from '../utils/format'
import styles from '../booking.module.css'
import { EmptyBox, StatusBadge } from './BookingParts'
import { BookingIcon } from './BookingIcon'
import { DeclineRequestModal } from './DeclineRequestModal'

/** Page size of the list API (its maximum) and a safety cap: 20 pages = 1,000 pending requests. */
const PAGE_SIZE = 50
const MAX_PAGES = 20

/** Every pending request, page by page (the API returns at most 50 per page). */
async function loadAllPending(signal) {
  const items = []
  const seen = new Set()
  let truncated = false
  for (let page = 0; ; page += 1) {
    if (page >= MAX_PAGES) {
      truncated = true
      break
    }
    const data = await listProviderBookings(
      { statuses: [BOOKING_STATUS.PENDING_PROVIDER], page, size: PAGE_SIZE },
      signal,
    )
    const content = data?.content ?? []
    content.forEach((item) => {
      // A row can move to the next page while we read; count it once.
      if (!seen.has(item.id)) {
        seen.add(item.id)
        items.push(item)
      }
    })
    if (content.length < PAGE_SIZE || page + 1 >= (data?.totalPages ?? 0)) {
      break
    }
  }
  return { items, truncated }
}

/** Customer names in chunks of 50 (the endpoint's limit). Names are optional, so a failed chunk only leaves blanks. */
async function loadNames(ids, signal) {
  const chunks = []
  for (let i = 0; i < ids.length; i += PAGE_SIZE) {
    chunks.push(ids.slice(i, i + PAGE_SIZE))
  }
  const parts = await Promise.all(chunks.map((chunk) => getCustomerNames(chunk, signal)))
  return Object.assign({}, ...parts)
}

/**
 * Epoch ms of an instant, or +Infinity when it is missing or invalid, so a missing time always sorts after a real
 * one and never wins an earliest-time comparison. (null is checked first: new Date(null) is 1970, not invalid.)
 */
const timeOf = (instant) => {
  if (instant === null || instant === undefined || instant === '') {
    return Number.POSITIVE_INFINITY
  }
  const t = new Date(instant).getTime()
  return Number.isNaN(t) ? Number.POSITIVE_INFINITY : t
}

/**
 * Pending requests, soonest deadline first. Series and deadline come from the list rows themselves, so a recurring
 * request is always grouped and shown as one card (a series is accepted or declined as a whole). Grouping and sorting
 * run only after every page has arrived, so a series that spans a page boundary is still one card.
 * A row without series information cannot be decided safely: it is kept, marked {@code unverified}, and shows no
 * Accept/Decline until a reload brings the information.
 */
async function loadRequests(signal) {
  const { items, truncated } = await loadAllPending(signal)
  const names = await loadNames(items.map((item) => item.id), signal)
  const bySeries = new Map()
  const requests = []
  items.forEach((item) => {
    const verified = Object.hasOwn(item, 'seriesId')
    const request = {
      ...item,
      seriesId: verified ? (item.seriesId ?? null) : null,
      responseDeadline: item.responseDeadline ?? null,
      customerName: names[item.id] ?? null,
      unverified: !verified,
      visits: 1,
    }
    if (request.seriesId) {
      const group = bySeries.get(request.seriesId)
      if (group) {
        const deadline =
          timeOf(request.responseDeadline) < timeOf(group.responseDeadline) ? request.responseDeadline : group.responseDeadline
        const visits = group.visits + 1
        if (timeOf(request.slotStart) < timeOf(group.slotStart)) {
          Object.assign(group, request)
        }
        Object.assign(group, { visits, responseDeadline: deadline })
        return
      }
      bySeries.set(request.seriesId, request)
    }
    requests.push(request)
  })
  requests.sort(
    (a, b) => timeOf(a.responseDeadline ?? a.slotStart) - timeOf(b.responseDeadline ?? b.slotStart),
  )
  return { requests, truncated }
}

const FILTERS = [
  { id: 'all', label: 'All', test: () => true },
  { id: 'single', label: 'Single', test: (r) => !r.seriesId },
  { id: 'series', label: 'Series', test: (r) => Boolean(r.seriesId) },
]

function RequestCard({ request, now, busy, onAccept, onDecline, onRefresh }) {
  const { expired, soon } = deadlineState(request.responseDeadline, now, DEADLINE_SOON_MINUTES)
  const left = timeLeft(request.responseDeadline, now)
  const canDecide = !expired && !request.unverified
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
        {left && !request.unverified && (
          <span className={`${styles.bookingNote} ${soon ? styles.noteWarn : styles.noteWait}`}>
            <BookingIcon name="clock" size={16} />
            Respond in {left}
          </span>
        )}
        {expired && !request.unverified && (
          <span className={`${styles.bookingNote} ${styles.noteWarn}`}>
            <BookingIcon name="clock" size={16} />
            Response time has passed
          </span>
        )}
        {request.unverified && (
          <span className={`${styles.bookingNote} ${styles.noteWarn}`}>
            <BookingIcon name="warning" size={16} />
            Details unavailable
          </span>
        )}
        <div className={styles.actions}>
          <Link
            to={providerBookingPath(request.id)}
            className={`shared-btn shared-btn--outline shared-btn--small ${styles.btnLink}`}
          >
            <span>View</span>
          </Link>
          {canDecide ? (
            <>
              <Button variant="outline" size="small" onClick={() => onDecline(request)} disabled={busy}>
                Decline
              </Button>
              <Button size="small" onClick={() => onAccept(request)} loading={busy}>
                Accept
              </Button>
            </>
          ) : (
            <Button variant="outline" size="small" onClick={onRefresh}>
              {request.unverified ? 'Retry' : 'Refresh'}
            </Button>
          )}
        </div>
      </div>
    </li>
  )
}

/** Booking Requests (S11): pending requests to accept or decline before the response deadline. */
export function ProviderRequestsView() {
  const toast = useToast()
  const [attempt, setAttempt] = useState(0)
  const [result, setResult] = useState({ key: -1, requests: [], truncated: false, error: null })
  const [filter, setFilter] = useState('all')
  const [declining, setDeclining] = useState(null)
  const reload = () => setAttempt((n) => n + 1)
  const { accept, busyId } = useAcceptRequest(reload)
  const now = useNow()

  useEffect(() => {
    const controller = new AbortController()
    loadRequests(controller.signal)
      .then(({ requests, truncated }) => {
        if (!controller.signal.aborted) setResult({ key: attempt, requests, truncated, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setResult({ key: attempt, requests: [], truncated: false, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [attempt])

  const loading = result.key !== attempt && result.key === -1
  const counts = useMemo(
    () => Object.fromEntries(FILTERS.map((f) => [f.id, result.requests.filter(f.test).length])),
    [result.requests],
  )
  // Requests that can still be answered come first (soonest deadline first); ones whose time ran out go last.
  const visible = result.requests
    .filter(FILTERS.find((f) => f.id === filter).test)
    .map((request, order) => ({ request, order, expired: deadlineState(request.responseDeadline, now, 0).expired }))
    .sort((a, b) => Number(a.expired) - Number(b.expired) || a.order - b.order)
    .map(({ request }) => request)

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

      {!loading && !result.error && result.truncated && (
        <Alert variant="warning">
          Showing the first {PAGE_SIZE * MAX_PAGES} requests. Answer some of them, then refresh to see the rest.
        </Alert>
      )}

      {!loading && visible.length > 0 && (
        <ul className={styles.list} aria-label="Booking requests">
          {visible.map((request) => (
            <RequestCard
              key={request.id}
              request={request}
              now={now}
              busy={busyId === request.id}
              onAccept={accept}
              onDecline={setDeclining}
              onRefresh={reload}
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
