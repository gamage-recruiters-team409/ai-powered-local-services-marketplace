import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'

import { Alert, Skeleton } from '../../../shared/components/feedback'
import { Pagination } from '../../../shared/components/forms'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { PROVIDER_FILTERS, providerBookingPath } from '../config/providerBooking'
import { useCategoryIcons } from '../hooks/useCategoryIcons'
import { useNow } from '../hooks/useNow'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { getCustomerNames, getProviderBookingCounts, listProviderBookings } from '../services/providerBookingApi'
import { formatDay, formatMoney, formatTimeRange, initialsOf } from '../utils/format'
import { startTimePassed } from '../utils/scheduling'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'
import { BookingListFilters } from './BookingListFilters'
import { EmptyBox, StatusBadge } from './BookingParts'

/**
 * My Bookings – provider (S15): bookings in a table with status chips (with counts), search, date range, sort
 * (priority first by default) and pages. Filter, sub-filter and page live in the URL (set by the page).
 */
export function ProviderBookingsListView({ filterId, subId = null, filters, page, onChange }) {
  const filter = PROVIDER_FILTERS.find((f) => f.id === filterId) ?? PROVIDER_FILTERS[0]
  const sub = filter.subs?.find((s) => s.id === subId) ?? null
  const statuses = sub?.statuses ?? filter.statuses
  const [attempt, setAttempt] = useState(0)
  const filterKey = `${filters.sort}#${filters.from}#${filters.to}#${filters.q}`
  const key = `${filter.id}#${sub?.id}#${filterKey}#${page}#${attempt}`
  const countsKey = `${filters.from}#${filters.to}#${filters.q}#${attempt}`
  const [result, setResult] = useState({ key: null, data: null, names: {}, error: null })
  const [counts, setCounts] = useState({ key: null, data: null })
  const iconFor = useCategoryIcons()
  const now = useNow(60_000)

  useEffect(() => {
    const controller = new AbortController()
    getProviderBookingCounts({ from: filters.from, to: filters.to, q: filters.q }, controller.signal)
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

  useEffect(() => {
    const controller = new AbortController()
    listProviderBookings({ statuses, ...filters, page: page - 1, size: BOOKING_LIMITS.PAGE_SIZE }, controller.signal)
      .then(async (data) => {
        const names = await getCustomerNames((data?.content ?? []).map((b) => b.id), controller.signal)
        if (!controller.signal.aborted) setResult({ key, data, names, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setResult({ key, data: null, names: {}, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
    // key covers the statuses, filters and page.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [key])

  const loading = result.key !== key
  const bookings = result.data?.content ?? []

  return (
    <div className={styles.page}>
      <BookingListFilters
        label="Filter bookings"
        groups={PROVIDER_FILTERS}
        groupId={filter.id}
        subId={sub?.id ?? null}
        counts={counts.key === countsKey ? counts.data : null}
        onGroup={(id) => onChange({ filter: id, sub: null, page: 1 })}
        onSub={(id) => onChange({ sub: id, page: 1 })}
        value={filters}
        onChange={(patch) => onChange({ filters: { ...filters, ...patch }, page: 1 })}
      />

      {loading && (
        <div className={styles.card} aria-busy="true" aria-label="Loading bookings">
          {[0, 1, 2].map((i) => (
            <div key={i} style={{ marginBottom: 14 }}>
              <Skeleton width={`${70 - i * 10}%`} height={16} />
            </div>
          ))}
        </div>
      )}

      {!loading && result.error && (
        <Alert
          variant="error"
          title="Bookings could not be loaded"
          action={{ label: 'Try again', onClick: () => setAttempt((n) => n + 1) }}
        >
          {result.error.message ?? 'Please check your connection and try again.'}
        </Alert>
      )}

      {!loading && !result.error && bookings.length === 0 && (
        <div className={styles.card}>
          {filters.q || filters.from || filters.to || sub ? (
            <EmptyBox icon="search" title="No bookings match" message="Try another search, date range or status." />
          ) : (
            <EmptyBox icon="inbox" title="No bookings here" message="Bookings you accept appear in this list." />
          )}
        </div>
      )}

      {!loading && bookings.length > 0 && (
        <div className={`${styles.card} ${styles.tableCard}`}>
          <table className={styles.table}>
            <thead>
              <tr>
                <th scope="col">Date &amp; time</th>
                <th scope="col">Service</th>
                <th scope="col">Customer</th>
                <th scope="col">Area</th>
                <th scope="col">Status</th>
                <th scope="col">Price</th>
                <th scope="col">
                  <span className={styles.visuallyHidden}>Actions</span>
                </th>
              </tr>
            </thead>
            <tbody>
              {bookings.map((b) => {
                const name = result.names[b.id]
                return (
                  <tr key={b.id}>
                    <td data-label="Date & time">
                      <strong>{formatDay(b.localDate, { withYear: false })}</strong>
                      <span className={styles.small} style={{ display: 'block' }}>
                        {formatTimeRange(b.localStart, b.localEnd)}
                      </span>
                    </td>
                    <td data-label="Service">
                      <span className={styles.customerCell}>
                        {iconFor(b.categoryId) && (
                          <img src={iconFor(b.categoryId)} alt="" className={styles.tableIcon} />
                        )}
                        <strong>{b.serviceTitle ?? 'Service'}</strong>
                      </span>
                      {b.seriesId && (
                        <span className={styles.rowTag} style={{ marginTop: 6 }}>
                          <BookingIcon name="repeat" size={14} /> Recurring
                        </span>
                      )}
                    </td>
                    <td data-label="Customer">
                      <span className={styles.customerCell}>
                        <span className={`${styles.avatarSmall} ${styles.avatarWarm}`} aria-hidden="true">
                          {initialsOf(name)}
                        </span>
                        {name ?? '—'}
                      </span>
                    </td>
                    <td data-label="Area">{b.district ?? '—'}</td>
                    <td data-label="Status">
                      <StatusBadge status={b.status} />
                      {startTimePassed(b, now) && (
                        <span className={`${styles.small} ${styles.noteWarn}`} style={{ display: 'block', marginTop: 4 }}>
                          Start time passed
                        </span>
                      )}
                    </td>
                    <td data-label="Price">
                      <strong>{formatMoney(b.totalPrice, b.currency)}</strong>
                    </td>
                    <td>
                      <Link
                        to={providerBookingPath(b.id)}
                        className={`${styles.linkButton} ${styles.btnLink}`}
                        aria-label={`View ${b.serviceTitle ?? 'booking'} ${b.ref ?? ''}`.trim()}
                      >
                        View
                      </Link>
                    </td>
                  </tr>
                )
              })}
            </tbody>
          </table>
        </div>
      )}

      {!loading && (result.data?.totalPages ?? 0) > 1 && (
        <div className={styles.pagination}>
          <Pagination currentPage={page} totalPages={result.data.totalPages} onPageChange={(p) => onChange({ page: p })} />
        </div>
      )}
    </div>
  )
}
