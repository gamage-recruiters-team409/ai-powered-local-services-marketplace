import { Icon } from '../../../shared/layouts/admin'
import { truncate } from '../utils/format'
import styles from '../moderation.module.css'

/**
 * Neutral placeholder for a section whose source is unavailable (available === false). Shows only the reason — never a
 * number, a zero or a fabricated chart.
 */
export function UnavailableSection({ reason, icon = 'barChart', title }) {
  return (
    <div className={styles.placeholder}>
      <Icon name={icon} size={22} />
      {title && <strong>{title}</strong>}
      <p>{reason || 'This information is not available yet.'}</p>
    </div>
  )
}

/**
 * Excerpt cell for a table row. When the owning module did not return the content (available === false, e.g. WP06/WP08/
 * WP03 not wired for that type), it shows a muted "Content unavailable" note instead of inventing text.
 */
export function ExcerptCell({ content, max = 72 }) {
  if (!content || content.available === false || !content.excerpt) {
    return <span className={styles.excerptUnavailable}>Content unavailable</span>
  }
  return (
    <span className={styles.excerpt} title={content.excerpt}>
      “{truncate(content.excerpt, max)}”
    </span>
  )
}
