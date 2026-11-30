import { formatDay, formatDuration, formatMoney, formatTimeRange } from '../utils/format'
import styles from '../booking.module.css'
import { ServiceLine } from './BookingParts'
import { BookingIcon } from './BookingIcon'

/**
 * Right-hand "Booking summary" card of the booking flow. The price shown is the listing price; the server locks
 * the final price into the booking when the request is sent (FR-BOOK-003).
 */
export function BookingSummaryCard({ listing, provider, dateKey, slot, showTotal = false, children }) {
  const duration = formatDuration(listing?.durationMin)
  const price = formatMoney(listing?.basePrice, 'LKR')
  const hourly = listing?.pricingModel === 'HOURLY'

  return (
    <aside className={styles.card} aria-label="Booking summary">
      <h2 className={styles.cardTitle}>Booking summary</h2>
      <ServiceLine
        title={listing?.title}
        imageUrl={listing?.coverImageUrl}
        provider={provider}
        durationText={duration}
        compact
      />
      <hr className={styles.divider} />
      <dl className={styles.rows}>
        <div className={styles.row}>
          <dt>Date</dt>
          <dd>{dateKey ? formatDay(dateKey) : '—'}</dd>
        </div>
        <div className={styles.row}>
          <dt>Time</dt>
          <dd>{slot ? formatTimeRange(slot.localStart, slot.localEnd) : '—'}</dd>
        </div>
        <div className={styles.row}>
          <dt>Duration</dt>
          <dd>{duration || '—'}</dd>
        </div>
      </dl>
      <hr className={styles.divider} />
      <dl className={styles.rows}>
        <div className={styles.row}>
          <dt>Service price</dt>
          <dd>
            {price}
            {hourly ? ' / hour' : ''}
          </dd>
        </div>
      </dl>
      {showTotal && (
        <>
          <div className={styles.totalRow} style={{ marginTop: 18 }}>
            <span>Total</span>
            <span className={styles.totalAmount}>{price}</span>
          </div>
          <p className={styles.small} style={{ margin: '6px 0 0' }}>
            Price is locked when you send the request.
          </p>
        </>
      )}
      <div style={{ marginTop: 22 }}>{children}</div>
      <p className={styles.hint}>
        <BookingIcon name="info" size={16} />
        <span>You won&apos;t be charged now. Pay after the provider accepts.</span>
      </p>
    </aside>
  )
}
