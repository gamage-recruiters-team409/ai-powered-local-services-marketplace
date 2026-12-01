import { Icon } from '../../../shared/layouts/admin'
import { CONTENT_TYPE_ICON, CONTENT_TYPE_LABEL, STATUS_CHIP, scoreTone } from '../config/moderationConfig'
import { formatScore } from '../utils/format'
import styles from '../moderation.module.css'

export function Chip({ variant = 'neutral', plain = false, children }) {
  return (
    <span className={`${styles.chip} ${styles[`chip_${variant}`]} ${plain ? styles.chip_plain : ''}`}>{children}</span>
  )
}

export function StatusChip({ status }) {
  const chip = STATUS_CHIP[status] ?? { label: status ?? '—', variant: 'neutral' }
  return <Chip variant={chip.variant}>{chip.label}</Chip>
}

/** AI risk chip: warning triangle for flagged/high-risk scores, muted for low or absent scores. */
export function AiScoreChip({ score, thresholds }) {
  if (score == null) {
    return <span className={styles.subtle}>—</span>
  }
  const tone = scoreTone(score, thresholds)
  const danger = tone === 'danger' || tone === 'warning'
  return (
    <Chip variant={tone} plain>
      {danger && <Icon name="alertCircle" size={13} />}
      {formatScore(score)}
    </Chip>
  )
}

/** Content type with its icon, used in the first table column. */
export function ContentTypeCell({ type }) {
  return (
    <span className={styles.typeCell}>
      <Icon name={CONTENT_TYPE_ICON[type] ?? 'fileText'} size={15} />
      {CONTENT_TYPE_LABEL[type] ?? type ?? '—'}
    </span>
  )
}
