import { Icon } from '../../../shared/layouts/admin'
import styles from '../adminConsole.module.css'
import { UnavailablePlaceholder } from './UnavailablePlaceholder'

const numberFmt = new Intl.NumberFormat('en-US')

export function StatCard({
  title,
  icon,
  iconAlert = false,
  badgeText,
  badgeType = 'default', // 'default' | 'danger' | 'warning'
  metric, // { value, available, source, reason, deltaPct, metadata }
  fallbackValue,
  subtext,
  subtextAlert = false,
}) {
  const isAvailable = metric?.available ?? (metric?.value !== undefined && metric?.value !== null)
  const value = metric?.value ?? fallbackValue
  const source = metric?.source
  const reason = metric?.reason

  let badgeClass = styles.statCardBadge
  if (badgeType === 'danger') badgeClass = `${styles.statCardBadge} ${styles.statCardBadgeDanger}`
  if (badgeType === 'warning') badgeClass = `${styles.statCardBadge} ${styles.statCardBadgeWarning}`

  return (
    <div className={styles.statCard}>
      <div className={styles.statCardHeader}>
        <div className={`${styles.statCardIcon} ${iconAlert ? styles.statCardIconAlert : ''}`}>
          <Icon name={icon || 'barChart'} size={20} />
        </div>
        {badgeText && <span className={badgeClass}>{badgeText}</span>}
      </div>

      <div>
        {isAvailable ? (
          <p className={styles.statCardValue}>
            {typeof value === 'number' ? numberFmt.format(value) : value ?? '—'}
          </p>
        ) : (
          <UnavailablePlaceholder source={source} reason={reason} />
        )}
        <h3 className={styles.statCardTitle}>{title}</h3>
      </div>

      {subtext && (
        <p className={`${styles.statCardSubtext} ${subtextAlert ? styles.statCardSubtextAlert : ''}`}>
          {subtext}
        </p>
      )}
    </div>
  )
}
