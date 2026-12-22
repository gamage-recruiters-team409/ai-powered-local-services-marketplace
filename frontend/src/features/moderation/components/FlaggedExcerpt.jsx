import { Fragment } from 'react'

import styles from '../moderation.module.css'

// High-precision patterns highlighted inline in the reported content (phone, email, off-platform / cash-deal phrases).
const PATTERNS = [
  { name: 'phone', re: /(?:\+?\d[\d\-.\s]{7,}\d)/g, tone: 'danger' },
  { name: 'email', re: /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g, tone: 'danger' },
  { name: 'phrase', re: /\b(?:whats\s?app|telegram|outside the platform|off platform|off-platform|direct discount|cash deal|cash discount|pay in cash|call me directly|contact me directly)\b/gi, tone: 'warn' },
]

/** Builds [{text, tone?}] segments by scanning for the highest-precision pattern matches. */
function segment(text) {
  const marks = []
  for (const { re, tone } of PATTERNS) {
    re.lastIndex = 0
    let m
    while ((m = re.exec(text)) !== null) {
      marks.push({ start: m.index, end: m.index + m[0].length, tone })
      if (m.index === re.lastIndex) re.lastIndex++
    }
  }
  marks.sort((a, b) => a.start - b.start)
  const parts = []
  let cursor = 0
  for (const mark of marks) {
    if (mark.start < cursor) continue
    if (mark.start > cursor) parts.push({ text: text.slice(cursor, mark.start) })
    parts.push({ text: text.slice(mark.start, mark.end), tone: mark.tone })
    cursor = mark.end
  }
  if (cursor < text.length) parts.push({ text: text.slice(cursor) })
  return parts
}

/**
 * Renders the reported content excerpt with flagged signals highlighted (phone / email in red, off-platform & cash
 * phrases in amber). Highlighting is a visual aid; `mark` keeps it meaningful to assistive tech.
 */
export function FlaggedExcerpt({ text }) {
  if (!text) {
    return <p className={styles.excerptUnavailable}>Content unavailable</p>
  }
  const parts = segment(String(text))
  return (
    <p className={styles.flaggedExcerpt}>
      {parts.map((part, i) =>
        part.tone ? (
          <mark key={i} className={part.tone === 'danger' ? styles.markDanger : styles.markWarn}>
            {part.text}
          </mark>
        ) : (
          <Fragment key={i}>{part.text}</Fragment>
        ),
      )}
    </p>
  )
}
