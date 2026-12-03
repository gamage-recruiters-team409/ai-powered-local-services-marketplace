import { Link } from 'react-router-dom'

import styles from './ProviderLayout.module.css'
import { ProviderIcon } from './ProviderIcon'

function normalizeCount(value) {
  const number = Number(value)
  if (!Number.isFinite(number) || number <= 0) {
    return 0
  }
  return Math.floor(number)
}

/**
 * Header icon link with an unread corner badge for the Provider Common Layout.
 */
export function ProviderHeaderIconLink({
  to,
  icon,
  label,
  count = 0,
  capped = false,
}) {
  const safeCount = normalizeCount(count)
  const accessibleLabel = safeCount > 0 ? `${label}, ${safeCount} unread` : label
  const badgeText = safeCount > 99 ? '99+' : (capped ? `${safeCount}+` : String(safeCount))

  return (
    <Link
      to={to}
      className={styles.iconButton}
      aria-label={accessibleLabel}
      title={accessibleLabel}
    >
      <ProviderIcon name={icon} size={19} />
      {safeCount > 0 && (
        <span className={styles.notificationBadge} aria-hidden="true">
          {badgeText}
        </span>
      )}
    </Link>
  )
}
