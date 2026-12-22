import { Icon } from '../../../shared/layouts/admin'
import { formatNumber } from '../utils/format'
import styles from '../moderation.module.css'

/**
 * One metric card. {@code available === false} shows the reason instead of a number (never a fabricated zero).
 *
 * @param {{ label, value, available?, reason?, icon?, tone?, foot?, badge?, loading? }} props
 */
export function StatCard({ label, value, available = true, reason, icon = 'flag', tone = 'primary', foot, badge, loading }) {
  const danger = tone === 'danger'
  return (
    <article className={styles.statCard}>
      <div className={styles.statTop}>
        <span className={`${styles.statIcon} ${danger ? styles.statIcon_danger : ''}`}>
          <Icon name={icon} size={18} />
        </span>
        {badge && <span className={styles.statBadge}>{badge}</span>}
      </div>
      <p className={styles.statLabel}>{label}</p>
      {loading ? (
        <span className={styles.statSkeleton} aria-hidden="true" />
      ) : available ? (
        <p className={`${styles.statValue} ${danger ? styles.statValue_danger : ''}`}>{formatNumber(value)}</p>
      ) : (
        <p className={styles.statFoot}>{reason || 'Not available yet.'}</p>
      )}
      {available && foot && !loading && <p className={styles.statFoot}>{foot}</p>}
    </article>
  )
}

export function StatCards({ cards, loading }) {
  return (
    <div className={styles.statGrid}>
      {cards.map((card) => (
        <StatCard key={card.label} {...card} loading={loading} />
      ))}
    </div>
  )
}
