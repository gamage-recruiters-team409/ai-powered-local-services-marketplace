import { Link } from 'react-router-dom'

import '../../../shared/components/forms/forms.css'
import { CANCELLATION_POLICY, statusMeta } from '../config/bookingStatus'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'

export function StatusBadge({ status }) {
  const meta = statusMeta(status)
  return <span className={`${styles.badge} ${styles[`tone-${meta.tone}`]}`}>{meta.label}</span>
}

const STEPS = [
  { id: 1, label: 'Date & time' },
  { id: 2, label: 'Your details' },
  { id: 3, label: 'Request sent' },
]

/** Date & time → Your details → Request sent. {@code current} is 1, 2 or 3. */
export function BookingStepper({ current }) {
  return (
    <ol className={styles.stepper} aria-label="Booking steps">
      {STEPS.map((step, index) => {
        const done = step.id < current
        const active = step.id === current
        const stateClass = done ? styles.stepDone : active ? styles.stepCurrent : ''
        return (
          <li key={step.id} style={{ display: 'contents' }}>
            {index > 0 && <span className={`${styles.stepLine} ${step.id <= current ? styles.stepLineDone : ''}`} />}
            <span className={`${styles.step} ${stateClass}`} aria-current={active ? 'step' : undefined}>
              <span className={styles.stepMark}>{done ? <BookingIcon name="check" size={16} strokeWidth={2.5} /> : step.id}</span>
              <span className={styles.stepLabel}>{step.label}</span>
            </span>
          </li>
        )
      })}
    </ol>
  )
}

/**
 * Service name with provider, rating and duration ("Kamal Services · ★ 4.8 (120) · 3 hours").
 * With {@code profileTo} the service and provider names open the provider's profile, the rating opens their
 * reviews ({@code reviewsTo}) and a "View profile" link is shown.
 */
export function ServiceLine({ title, imageUrl, provider, durationText, compact = false, profileTo = null, reviewsTo = null }) {
  const rating =
    provider?.rating != null ? (
      <>
        <BookingIcon name="star" size={15} filled className={styles.star} />
        <span>
          <strong>{provider.rating.toFixed(1)}</strong>
          {provider.reviewCount != null ? ` (${provider.reviewCount})` : ''}
        </span>
      </>
    ) : null
  return (
    <div className={styles.service}>
      <span className={styles.serviceThumb} style={compact ? { width: 56, height: 56 } : undefined}>
        {imageUrl ? <img src={imageUrl} alt="" /> : <BookingIcon name="wrench" size={26} />}
      </span>
      <div style={{ minWidth: 0, flex: 1 }}>
        <p className={styles.serviceName}>
          {profileTo ? (
            <Link to={profileTo} className={styles.plainLink}>
              {title || 'Service'}
            </Link>
          ) : (
            title || 'Service'
          )}
        </p>
        <p className={styles.serviceMeta}>
          {provider?.name &&
            (profileTo ? (
              <Link to={profileTo} className={styles.plainLink}>
                <strong>{provider.name}</strong>
              </Link>
            ) : (
              <strong>{provider.name}</strong>
            ))}
          {rating && (
            <>
              {provider?.name && <span aria-hidden="true">·</span>}
              {reviewsTo ? (
                <Link
                  to={reviewsTo}
                  className={`${styles.plainLink} ${styles.inlineRow}`}
                  aria-label={`${provider.rating.toFixed(1)} stars – read reviews`}
                >
                  {rating}
                </Link>
              ) : (
                rating
              )}
            </>
          )}
          {durationText && (
            <>
              {(provider?.name || provider?.rating != null) && <span aria-hidden="true">·</span>}
              <span>{durationText}</span>
            </>
          )}
        </p>
      </div>
      {profileTo && !compact && (
        <Link to={profileTo} className={`shared-btn shared-btn--outline shared-btn--small ${styles.btnLink} ${styles.serviceAction}`}>
          <span>View profile</span>
        </Link>
      )}
    </div>
  )
}

/** BR-006 refund table. {@code highlight} marks the row that applies now ("you are here"). */
export function CancellationPolicyList({ highlight = null, short = false }) {
  const dot = { ok: styles.dotOk, warn: styles.dotWarn, danger: styles.dotDanger }
  return (
    <ul className={styles.policyList}>
      {CANCELLATION_POLICY.map((rule) => (
        <li key={rule.id} className={`${styles.policyItem} ${highlight === rule.id ? styles.policyHere : ''}`}>
          <span className={`${styles.dot} ${dot[rule.tone]}`} aria-hidden="true" />
          <span>
            {short ? rule.shortLabel : rule.label}
            {highlight === rule.id ? ' · you are here' : ''}
          </span>
          <strong>{rule.refund}</strong>
        </li>
      ))}
    </ul>
  )
}

/** Centered empty / not-found box with an optional action (button or link). */
export function EmptyBox({ icon = 'inbox', title, message, actionLabel, onAction, actionTo }) {
  return (
    <div className={styles.emptyBox}>
      <span className={styles.emptyIcon}>
        <BookingIcon name={icon} size={26} />
      </span>
      <p className={styles.emptyTitle}>{title}</p>
      {message && <p className={styles.emptyText}>{message}</p>}
      {actionLabel && actionTo && (
        <Link to={actionTo} className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`}>
          <span>{actionLabel}</span>
        </Link>
      )}
      {actionLabel && !actionTo && onAction && (
        <button type="button" className={`shared-btn shared-btn--primary shared-btn--medium ${styles.btnLink}`} onClick={onAction}>
          <span>{actionLabel}</span>
        </button>
      )}
    </div>
  )
}
