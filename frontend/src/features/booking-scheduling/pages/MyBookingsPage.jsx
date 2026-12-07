import { useCallback, useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'

import { Alert, Skeleton, useToast } from '../../../shared/components/feedback'
import { Button, Pagination } from '../../../shared/components/forms'
import { CustomerPage } from '../../../shared/layouts/customer'
import { EmptyBox, StatusBadge } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { BookingListFilters } from '../components/BookingListFilters'
import { filtersFromParams, filtersToParams } from '../utils/listFilters'
import { CalendarSyncCard } from '../components/CalendarSyncCard'
import { CancelBookingModal } from '../components/CancelBookingModal'
import { BOOKING_LIMITS, BOOKING_STATUS, CUSTOMER_TABS, WITHDRAWABLE_STATUSES } from '../config/bookingStatus'
import {
  getCustomerBookingCounts,
  getProviderSummary,
  isRequestCancelled,
  listCustomerBookings,
  parseBookingError,
} from '../services/bookingApi'
import { useCategoryIcons } from '../hooks/useCategoryIcons'
import { useNow } from '../hooks/useNow'
import { startTimePassed } from '../utils/scheduling'
import { bookingDetailsPath } from '../routes/bookingPaths'
import { formatDay, formatMoney, formatTimeRange } from '../utils/format'
import styles from '../booking.module.css'

function tabOf(id) {
  return CUSTOMER_TABS.find((tab) => tab.id === id) ?? CUSTOMER_TABS[0]
}

function subOf(tab, id) {
  return tab.subs?.find((sub) => sub.id === id) ?? null
}

function pageOf(value) {
  const page = Number.parseInt(value ?? '1', 10)
  return Number.isFinite(page) && page >= 1 ? page : 1
}

const EMPTY_TEXT = {
  all: { title: 'No bookings yet', message: 'When you book a service, it will appear here.' },
  pending: { title: 'No pending requests', message: 'Requests waiting for the provider or for payment appear here.' },
  upcoming: { title: 'No upcoming bookings', message: 'When you book a service, it will appear here.' },
  past: { title: 'No past bookings', message: 'Completed bookings appear here.' },
  cancelled: { title: 'No cancelled bookings', message: 'Cancelled, declined and expired requests appear here.' },
}

/** One line under the time that tells the customer what happens next. */
function StatusNote({ booking, now }) {
  const status = booking.status
  if (startTimePassed(booking, now)) {
    return (
      <p className={`${styles.bookingNote} ${styles.noteWarn}`}>
        <BookingIcon name="warning" size={18} />
        Start time passed – the service has not been started
      </p>
    )
  }
  if (status === BOOKING_STATUS.AWAITING_PAYMENT) {
    return (
      <p className={`${styles.bookingNote} ${styles.noteWarn}`}>
        <BookingIcon name="warning" size={18} />
        Provider accepted – pay to confirm
      </p>
    )
  }
  if (status === BOOKING_STATUS.PENDING_PROVIDER) {
    return (
      <p className={`${styles.bookingNote} ${styles.noteWait}`}>
        <BookingIcon name="clock" size={18} />
        Waiting for the provider to respond
      </p>
    )
  }
  return null
}

function BookingRow({ booking, providerName, onWithdraw, iconUrl, now }) {
  const withdrawable = WITHDRAWABLE_STATUSES.includes(booking.status)
  return (
    <li className={styles.bookingRow}>
      <span className={styles.serviceThumb} style={{ width: 96, height: 96 }}>
        {iconUrl ? (
          <img src={iconUrl} alt="" className={styles.categoryIcon} />
        ) : (
          <BookingIcon name="wrench" size={30} />
        )}
      </span>
      <div className={styles.bookingBody}>
        <div className={styles.bookingTitleRow}>
          <h2 className={styles.bookingTitle}>
            <Link to={bookingDetailsPath(booking.id)}>{booking.serviceTitle ?? 'Service'}</Link>
          </h2>
          <StatusBadge status={booking.status} />
          {booking.seriesId && (
            <span className={styles.rowTag}>
              <BookingIcon name="repeat" size={14} /> Recurring
            </span>
          )}
        </div>
        <p className={styles.bookingMeta}>{[providerName, booking.ref].filter(Boolean).join(' · ')}</p>
        <p className={styles.bookingWhen}>
          <BookingIcon name="calendar" size={18} />
          {formatDay(booking.localDate, { withYear: false })} · {formatTimeRange(booking.localStart, booking.localEnd)}
        </p>
        <StatusNote booking={booking} now={now} />
      </div>
      <div className={styles.bookingAside}>
        <span className={styles.price}>{formatMoney(booking.totalPrice, booking.currency)}</span>
        <div className={styles.actions}>
          <Link
            to={bookingDetailsPath(booking.id)}
            className={`shared-btn ${styles.btnLink} ${withdrawable ? 'shared-btn--outline' : 'shared-btn--primary'} shared-btn--small`}
            aria-label={`View ${booking.serviceTitle ?? 'booking'} ${booking.ref ?? ''}`.trim()}
          >
            <span>View</span>
          </Link>
          {withdrawable && (
            <Button variant="outline" size="small" className={styles.dangerOutline} onClick={() => onWithdraw(booking)}>
              Withdraw
            </Button>
          )}
        </div>
      </div>
    </li>
  )
}

/** My Bookings (S05, FR-CUST-003): the customer's own bookings with status filter and pages. */
export function MyBookingsPage() {
  const toast = useToast()
  const [params, setParams] = useSearchParams()
  const tab = tabOf(params.get('tab'))
  const sub = subOf(tab, params.get('sub'))
  const filters = filtersFromParams(params)
  const page = pageOf(params.get('page'))
  const statuses = sub?.statuses ?? tab.statuses
  const [attempt, setAttempt] = useState(0)
  const filterKey = `${filters.sort}#${filters.from}#${filters.to}#${filters.q}`
  const requestKey = `${tab.id}#${sub?.id}#${filterKey}#${page}#${attempt}`
  const countsKey = `${filters.from}#${filters.to}#${filters.q}#${attempt}`
  const [counts, setCounts] = useState({ key: null, data: null })
  const iconFor = useCategoryIcons()
  const now = useNow(60_000)
  const [result, setResult] = useState({ key: null, data: null, error: null })
  const [providerNames, setProviderNames] = useState({})
  const [withdrawing, setWithdrawing] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    listCustomerBookings(
      { statuses, ...filters, page: page - 1, size: BOOKING_LIMITS.PAGE_SIZE },
      controller.signal,
    )
      .then((data) => {
        if (controller.signal.aborted) return
        setResult({ key: requestKey, data, error: null })
        const ids = [...new Set((data?.content ?? []).map((b) => b.providerId).filter(Boolean))]
        Promise.all(ids.map((id) => getProviderSummary(id))).then((providers) => {
          if (controller.signal.aborted) return
          setProviderNames((current) => {
            const next = { ...current }
            providers.forEach((p) => {
              if (p?.name) next[p.id] = p.name
            })
            return next
          })
        })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setResult({ key: requestKey, data: null, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
    // requestKey covers the statuses, filters and page.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [requestKey])

  // Chip counts follow the search and date range (not the chosen chip).
  useEffect(() => {
    const controller = new AbortController()
    getCustomerBookingCounts({ from: filters.from, to: filters.to, q: filters.q }, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) setCounts({ key: countsKey, data })
      })
      .catch(() => {
        if (!controller.signal.aborted) setCounts({ key: countsKey, data: null })
      })
    return () => controller.abort()
    // countsKey covers the date range, search and reloads.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [countsKey])

  const loading = result.key !== requestKey
  const bookings = result.data?.content ?? []
  const totalPages = result.data?.totalPages ?? 0

  const go = useCallback(
    (nextTab, nextPage = 1, options, { subId = null, nextFilters = filters } = {}) => {
      const next = new URLSearchParams()
      if (nextTab !== 'all') next.set('tab', nextTab)
      if (subId) next.set('sub', subId)
      filtersToParams(next, nextFilters)
      if (nextPage > 1) next.set('page', String(nextPage))
      setParams(next, options)
    },
    // filters are read from the URL on every render
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [setParams, filterKey],
  )

  // PR #81 R1: after a withdrawal (or any change) the page may no longer exist – go to the last page that does.
  const loadedPages = !loading && !result.error && result.data ? totalPages : null
  useEffect(() => {
    if (loadedPages === null || page <= 1) return
    const lastPage = Math.max(loadedPages, 1)
    if (page > lastPage) {
      go(tab.id, lastPage, { replace: true }, { subId: sub?.id })
    }
  }, [loadedPages, page, tab.id, sub?.id, go])
  const busy = loading || (loadedPages !== null && page > Math.max(loadedPages, 1))

  const onWithdrawn = () => {
    setWithdrawing(null)
    toast.success('Request withdrawn. There is no charge.')
    setAttempt((n) => n + 1)
  }

  const filtered = Boolean(filters.q || filters.from || filters.to || sub)
  const empty = filtered
    ? { title: 'No bookings match', message: 'Try another search, date range or status.' }
    : (EMPTY_TEXT[tab.id] ?? EMPTY_TEXT.all)

  return (
    <CustomerPage
      title="My Bookings"
      breadcrumbs={[{ label: 'Home', to: '/' }, { label: 'My Bookings' }]}
      actions={
        <Link to="/search" className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`}>
          <span className="shared-btn__icon" aria-hidden="true">
            <BookingIcon name="plus" size={18} />
          </span>
          <span>Book a service</span>
        </Link>
      }
    >
      <div className={styles.page}>
        <BookingListFilters
          label="Filter bookings"
          groups={CUSTOMER_TABS}
          groupId={tab.id}
          subId={sub?.id ?? null}
          counts={counts.key === countsKey ? counts.data : null}
          onGroup={(id) => go(id)}
          onSub={(id) => go(tab.id, 1, undefined, { subId: id })}
          value={filters}
          onChange={(patch) => go(tab.id, 1, undefined, { subId: sub?.id, nextFilters: { ...filters, ...patch } })}
        />

        {busy && (
          <div className={styles.card} aria-busy="true" aria-label="Loading bookings">
            {[0, 1].map((i) => (
              <div key={i} className={styles.service} style={{ marginBottom: i === 0 ? 20 : 0 }}>
                <Skeleton variant="rect" width={96} height={96} />
                <div style={{ flex: 1, display: 'grid', gap: 10 }}>
                  <Skeleton width="60%" height={18} />
                  <Skeleton width="35%" />
                </div>
              </div>
            ))}
          </div>
        )}

        {!busy && result.error && (
          <Alert
            variant="error"
            title="Your bookings could not be loaded"
            action={{ label: 'Try again', onClick: () => setAttempt((n) => n + 1) }}
          >
            {result.error.message ?? 'Please check your connection and try again.'}
          </Alert>
        )}

        {!busy && !result.error && bookings.length === 0 && (
          <div className={styles.card}>
            {filtered ? (
              <EmptyBox icon="search" title={empty.title} message={empty.message} />
            ) : (
              <EmptyBox icon="inbox" title={empty.title} message={empty.message} actionLabel="Find services" actionTo="/search" />
            )}
          </div>
        )}

        {!busy && bookings.length > 0 && (
          <ul className={styles.list} aria-label="Bookings">
            {bookings.map((booking) => (
              <BookingRow
                key={booking.id}
                booking={booking}
                providerName={providerNames[booking.providerId]}
                onWithdraw={setWithdrawing}
                iconUrl={iconFor(booking.categoryId)}
                now={now}
              />
            ))}
          </ul>
        )}

        {!busy && totalPages > 1 && (
          <div className={styles.pagination}>
            <Pagination currentPage={page} totalPages={totalPages} onPageChange={(p) => go(tab.id, p, undefined, { subId: sub?.id })} />
          </div>
        )}

        <CalendarSyncCard />
      </div>

      <CancelBookingModal
        booking={withdrawing}
        isOpen={Boolean(withdrawing)}
        onClose={() => setWithdrawing(null)}
        onCancelled={onWithdrawn}
      />
    </CustomerPage>
  )
}
