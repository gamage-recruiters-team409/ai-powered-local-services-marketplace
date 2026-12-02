import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'

import { Alert, Skeleton } from '../../../shared/components/feedback'
import { Pagination } from '../../../shared/components/forms'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { PROVIDER_FILTERS, providerBookingPath } from '../config/providerBooking'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { getCustomerNames, listProviderBookings } from '../services/providerBookingApi'
import { formatDay, formatMoney, formatTimeRange, initialsOf } from '../utils/format'
import styles from '../booking.module.css'
import { EmptyBox, StatusBadge } from './BookingParts'

/** My Bookings – provider (S15): bookings in a table with status filter and pages. */
export function ProviderBookingsListView({ filterId, page, onChange }) {
  const filter = PROVIDER_FILTERS.find((f) => f.id === filterId) ?? PROVIDER_FILTERS[0]
  const [attempt, setAttempt] = useState(0)
  const key = `${filter.id}#${page}#${attempt}`
  const [result, setResult] = useState({ key: null, data: null, names: {}, error: null })

  useEffect(() => {
    const controller = new AbortController()
    listProviderBookings({ statuses: filter.statuses, page: page - 1, size: BOOKING_LIMITS.PAGE_SIZE }, controller.signal)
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
  }, [filter.statuses, page, key])

  const loading = result.key !== key
  const bookings = result.data?.content ?? []

  return (
    <div className={styles.page}>
      <div className={styles.toolbar} role="group" aria-label="Filter bookings">
        {PROVIDER_FILTERS.map((f) => (
          <button
            key={f.id}
            type="button"
            className={`${styles.chip} ${f.id === filter.id ? styles.chipActive : ''}`}
            aria-pressed={f.id === filter.id}
            onClick={() => onChange(f.id, 1)}
          >
            {f.label}
          </button>
        ))}
      </div>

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
          <EmptyBox icon="inbox" title="No bookings here" message="Bookings you accept appear in this list." />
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
                      <strong>{b.serviceTitle ?? 'Service'}</strong>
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
          <Pagination currentPage={page} totalPages={result.data.totalPages} onPageChange={(p) => onChange(filter.id, p)} />
        </div>
      )}
    </div>
  )
}
