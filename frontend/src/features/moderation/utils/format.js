const numberFormat = new Intl.NumberFormat('en-US')

export function formatNumber(value) {
  if (value === null || value === undefined || Number.isNaN(Number(value))) return '—'
  return numberFormat.format(Number(value))
}

export function formatDate(iso) {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleDateString('en-US', { year: 'numeric', month: 'short', day: 'numeric' })
}

export function formatDateTime(iso) {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return '—'
  return date.toLocaleString('en-US', { year: 'numeric', month: 'short', day: 'numeric', hour: 'numeric', minute: '2-digit' })
}

/** AI score to two decimals, e.g. 0.88. Returns '—' when absent. */
export function formatScore(score) {
  if (score == null || Number.isNaN(Number(score))) return '—'
  return Number(score).toFixed(2)
}

/** AI score as a percentage, e.g. 88%. */
export function formatPercent(fraction) {
  if (fraction == null || Number.isNaN(Number(fraction))) return '—'
  return `${Math.round(Number(fraction) * 100)}%`
}

/** A short, readable id for display (cases carry ids, not names). */
export function shortId(id) {
  if (!id) return '—'
  return id.length > 14 ? `${id.slice(0, 8)}…${id.slice(-4)}` : id
}

/** Truncate an excerpt for a table cell without cutting mid-entity. */
export function truncate(text, max = 80) {
  if (!text) return ''
  const clean = String(text).replace(/\s+/g, ' ').trim()
  return clean.length > max ? `${clean.slice(0, max)}…` : clean
}

/** Human-readable relative lag between a report and the content, e.g. "4 min latency". */
export function formatLag(fromIso, toIso) {
  if (!fromIso || !toIso) return null
  const from = new Date(fromIso).getTime()
  const to = new Date(toIso).getTime()
  if (Number.isNaN(from) || Number.isNaN(to)) return null
  const mins = Math.max(0, Math.round(Math.abs(to - from) / 60000))
  if (mins < 60) return `${mins} min latency`
  const hours = Math.round(mins / 60)
  return `${hours} hr latency`
}
