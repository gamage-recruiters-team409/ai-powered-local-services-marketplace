import { Link, useLocation, useParams } from 'react-router-dom'

import { Alert, PageLoader } from '../../../shared/components/feedback'
import { CustomerPage } from '../../../shared/layouts/customer'
import { BookingStepper, EmptyBox, ServiceLine, StatusBadge } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { useBookingDetails } from '../hooks/useBookingDetails'
import { bookingDetailsPath, bookServicePath, CUSTOMER_BOOKINGS_PATH } from '../routes/bookingPaths'
import { formatAddress, formatDateTime, formatDay, formatDuration, formatMoney, formatTimeRange } from '../utils/format'
import styles from '../booking.module.css'

/** Step 3 – Booking Request Sent (S04). Always shows the booking as stored by the server. */
export function BookingRequestSentPage() {
  const { bookingId } = useParams()
  const location = useLocation()
  const { status, booking, provider, reload } = useBookingDetails(bookingId)

  if (status === 'loading') {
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

  return (
    <CustomerPage
      title="Booking request sent"
      breadcrumbs={[
        { label: 'Home', to: '/' },
        { label: booking.serviceTitle ?? 'Service', to: bookServicePath(booking.listingId) },
        { label: 'Book' },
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
              Booking request sent!
            </h2>
            <p className={styles.muted} style={{ margin: '8px 0 10px' }}>
              Reference <strong>{booking.ref}</strong>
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
              <div className={styles.row}>
                <dt>Date &amp; time</dt>
                <dd>
                  {formatDay(booking.localDate, { withYear: false })} · {formatTimeRange(booking.localStart, booking.localEnd)}
                </dd>
              </div>
              <div className={styles.row}>
                <dt>Address</dt>
                <dd>{formatAddress(booking.address) || '—'}</dd>
              </div>
              <div className={styles.row}>
                <dt>Total</dt>
                <dd>{formatMoney(price.totalPrice, price.currency)}</dd>
              </div>
            </dl>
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
            <Link to={bookingDetailsPath(booking.id)} className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`}>
              <span>View booking</span>
            </Link>
          </div>
        </section>
      </div>
    </CustomerPage>
  )
}
