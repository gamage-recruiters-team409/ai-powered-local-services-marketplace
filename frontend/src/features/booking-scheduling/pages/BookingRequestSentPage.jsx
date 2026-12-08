import { useEffect, useState } from 'react'
import { Link, useLocation, useParams } from 'react-router-dom'

import { Alert, PageLoader } from '../../../shared/components/feedback'
import { CustomerPage } from '../../../shared/layouts/customer'
import { BookingStepper, EmptyBox, ServiceLine, StatusBadge } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { useBookingDetails } from '../hooks/useBookingDetails'
import { seriesFrequency } from '../config/scheduling'
import { bookingDetailsPath, CUSTOMER_BOOKINGS_PATH, providerProfilePath, seriesDetailsPath } from '../routes/bookingPaths'
import { isRequestCancelled } from '../services/bookingApi'
import { getSeriesDetails } from '../services/schedulingApi'
import {
  formatAddress,
  formatClock,
  formatDateTime,
  formatDay,
  formatDuration,
  formatMoney,
  formatTimeRange,
} from '../utils/format'
import styles from '../booking.module.css'

/**
 * Visits of the recurring booking this request belongs to (null for a single booking). If they cannot be loaded
 * the page still shows the first visit and links to the recurring booking.
 */
function useSeriesVisits(seriesId) {
  const [state, setState] = useState({ key: null, series: null })

  useEffect(() => {
    if (!seriesId) return undefined
    const controller = new AbortController()
    getSeriesDetails(seriesId, controller.signal)
      .then((series) => {
        if (!controller.signal.aborted) setState({ key: seriesId, series })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) setState({ key: seriesId, series: null })
      })
    return () => controller.abort()
  }, [seriesId])

  if (!seriesId) return { loading: false, series: null }
  return state.key === seriesId ? { loading: false, series: state.series } : { loading: true, series: null }
}

/** Step 3 – Booking Request Sent (S04). Always shows the booking (or recurring booking) as stored by the server. */
export function BookingRequestSentPage() {
  const { bookingId } = useParams()
  const location = useLocation()
  const { status, booking, provider, reload } = useBookingDetails(bookingId)
  const seriesVisits = useSeriesVisits(status === 'ready' ? booking.seriesId : null)

  if (status === 'loading' || seriesVisits.loading) {
    return <PageLoader label="Loading your booking" />
  }

  if (status !== 'ready') {
    // PR #81 R2: a 403/404 means the booking is not there for this customer; anything else is temporary.
    const justSent = location.state?.booking?.id === bookingId ? location.state.booking : null
    return (
      <CustomerPage title="Booking request" breadcrumbs={[{ label: 'Home', to: '/' }, { label: 'My Bookings', to: CUSTOMER_BOOKINGS_PATH }]}>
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
            <>
              {justSent && (
                <div style={{ marginBottom: 16 }}>
                  <Alert variant="success" title="Your booking request was sent">
                    Reference <strong>{justSent.ref}</strong>. Please don&apos;t send it again.
                  </Alert>
                </div>
              )}
              <EmptyBox
                icon="warning"
                title="The booking details could not be loaded"
                message={
                  justSent
                    ? 'Please check your connection and try again. You can also find it in My Bookings.'
                    : 'Please check your connection and try again.'
                }
                actionLabel="Try again"
                onAction={reload}
              />
              <p className={styles.small} style={{ textAlign: 'center', margin: '12px 0 0' }}>
                <Link to={CUSTOMER_BOOKINGS_PATH} className={styles.linkButton}>
                  Go to My Bookings
                </Link>
              </p>
            </>
          )}
        </div>
      </CustomerPage>
    )
  }

  const providerName = provider?.name ?? 'The provider'
  const price = booking.price ?? {}
  const recurring = Boolean(booking.seriesId)
  const series = seriesVisits.series
  const visits = series?.visits ?? []
  const frequency = series ? seriesFrequency(series.frequency) : null
  // Every visit of a series is priced from the same listing snapshot taken when the request was sent, so the
  // total is the visit price × visits. Without the visit list only the price per visit is shown (never as a total).
  const total = recurring && visits.length > 0 && price.totalPrice != null ? Number(price.totalPrice) * visits.length : price.totalPrice
  const totalLabel = !recurring ? 'Total' : visits.length > 0 ? 'Total for all visits' : 'Price per visit'

  return (
    <CustomerPage
      title={recurring ? 'Recurring request sent' : 'Booking request sent'}
      breadcrumbs={[
        { label: 'Home', to: '/' },
        {
          label: booking.serviceTitle ?? 'Service',
          to: booking.providerId ? providerProfilePath(booking.providerId) : undefined,
        },
        { label: 'Request sent' },
      ]}
    >
      <div className={styles.page}>
        <BookingStepper current={3} />

        <section className={`${styles.card} ${styles.centerCard}`} aria-labelledby="bk-sent-title">
          <span className={styles.successIcon}>
            <BookingIcon name="check" size={38} strokeWidth={2.6} />
          </span>
          <div>
            <h2 id="bk-sent-title" className={styles.sentTitle}>
              {recurring ? 'Recurring booking request sent!' : 'Booking request sent!'}
            </h2>
            <p className={styles.muted} style={{ margin: '8px 0 10px' }}>
              Reference <strong>{recurring && series?.ref ? series.ref : booking.ref}</strong>
            </p>
            <StatusBadge status={booking.status} />
          </div>

          <div className={styles.inset}>
            <ServiceLine
              title={booking.serviceTitle}
              provider={provider}
              durationText={formatDuration(booking.durationMinutes)}
              compact
            />
            <hr className={styles.divider} />
            <dl className={styles.rows}>
              {recurring && visits.length > 0 ? (
                <div className={styles.row}>
                  <dt>{frequency?.label ?? 'Repeats'}</dt>
                  <dd>
                    {visits.length} visits
                  </dd>
                </div>
              ) : (
                <div className={styles.row}>
                  <dt>Date &amp; time</dt>
                  <dd>
                    {formatDay(booking.localDate, { withYear: false })} · {formatTimeRange(booking.localStart, booking.localEnd)}
                  </dd>
                </div>
              )}
              <div className={styles.row}>
                <dt>Address</dt>
                <dd>{formatAddress(booking.address) || '—'}</dd>
              </div>
              <div className={styles.row}>
                <dt>{totalLabel}</dt>
                <dd>{formatMoney(total, price.currency)}</dd>
              </div>
            </dl>
            {recurring && visits.length > 0 && (
              <>
                <hr className={styles.divider} />
                <ol className={styles.visitList} aria-label="Visits">
                  {visits.map((visit) => (
                    <li key={visit.bookingId} className={styles.visitItem}>
                      <div className={styles.visitText}>
                        <p className={styles.visitTitle}>
                          Visit {visit.index} · {formatDay(visit.localDate, { withYear: false })} · {formatClock(visit.localStart)}
                        </p>
                        <p className={styles.small}>{visit.ref}</p>
                      </div>
                    </li>
                  ))}
                </ol>
              </>
            )}
          </div>

          {booking.responseDeadline && (
            <p className={`${styles.hint} ${styles.inset}`} style={{ marginTop: 0, background: '#eff6ff', borderColor: '#bfdbfe' }}>
              <BookingIcon name="info" size={18} />
              <span>
                {providerName} will respond by <strong>{formatDateTime(booking.responseDeadline)}</strong>. We&apos;ll
                notify you.
              </span>
            </p>
          )}

          <h3 className={styles.nextTitle}>What happens next</h3>
          <ol className={styles.nextSteps}>
            <li>
              <span className={styles.nextNumber}>1</span>The provider accepts or declines
            </li>
            <li>
              <span className={styles.nextNumber}>2</span>You pay to confirm the booking
            </li>
            <li>
              <span className={styles.nextNumber}>3</span>Booking confirmed – add it to your calendar
            </li>
          </ol>

          <div className={styles.centerActions}>
            <Link to={CUSTOMER_BOOKINGS_PATH} className={`shared-btn shared-btn--outline shared-btn--medium ${styles.btnLink}`}>
              <span>Go to My Bookings</span>
            </Link>
            {recurring ? (
              <Link
                to={seriesDetailsPath(booking.seriesId)}
                className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`}
              >
                <span>View recurring booking</span>
              </Link>
            ) : (
              <Link to={bookingDetailsPath(booking.id)} className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`}>
                <span>View booking</span>
              </Link>
            )}
          </div>
        </section>
      </div>
    </CustomerPage>
  )
}
