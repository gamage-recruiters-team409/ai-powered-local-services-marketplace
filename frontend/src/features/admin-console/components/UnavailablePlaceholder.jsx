import styles from '../adminConsole.module.css'

export function UnavailablePlaceholder({ source, reason, label = 'Not available yet' }) {
  const displaySource = source ? `needs ${source}` : reason || 'dependency pending'
  return (
    <div className={styles.unavailablePlaceholder} data-testid="unavailable-placeholder">
      <span className={styles.placeholderText}>
        {label} — {displaySource}
      </span>
      {source && <span className={styles.placeholderSource}>{source}</span>}
    </div>
  )
}
