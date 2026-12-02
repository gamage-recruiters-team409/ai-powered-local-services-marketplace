import { formatDay, formatDuration, formatMoney, formatTimeRange } from '../utils/format'
import { estimateBookingPrice, PRICING_MODEL } from '../utils/pricing'
import styles from '../booking.module.css'
import { ServiceLine } from './BookingParts'
import { BookingIcon } from './BookingIcon'

/**
 * Right-hand "Booking summary" card of the booking flow. The amount shown is an estimate worked out with the
 * same rule the server uses (see utils/pricing.js); the server locks the final price when the request is sent
 * (FR-BOOK-003).
 */
export function BookingSummaryCard({ listing, provider, dateKey, slot, showTotal = false, children }) {
  const duration = formatDuration(listing?.durationMin)
  const estimate = estimateBookingPrice(listing)
  const amount = estimate.total === null ? null : formatMoney(estimate.total, 'LKR')
  const platformFee =
    estimate.platformFee === null ? null : formatMoney(estimate.platformFee, 'LKR')
  const hourly = estimate.pricingModel === PRICING_MODEL.HOURLY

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
          <dt>{duration ? `Service price (${duration})` : 'Service price'}</dt>
          <dd>{amount ?? 'Shown when you send the request'}</dd>
        </div>
        <div className={styles.row}>
          <dt>Platform fee (included)</dt>
          <dd>
            {platformFee ??
              (estimate.commissionRate === null ? 'Shown when you send the request' : '—')}
          </dd>
        </div>
      </dl>
      {hourly && amount && (
        <p className={styles.small} style={{ margin: '6px 0 0' }}>
          Hourly service – this price covers the full {duration}.
        </p>
      )}
      {showTotal && (
        <>
          <div className={styles.totalRow} style={{ marginTop: 18 }}>
            <span>Estimated total</span>
            <span className={styles.totalAmount}>{amount ?? '—'}</span>
          </div>
          <p className={styles.small} style={{ margin: '6px 0 0' }}>
            The final price is checked and locked when you send the request.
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
