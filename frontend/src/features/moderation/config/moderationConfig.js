/** Moderation console config (WP09, FR-ADM-005). Labels, options, thresholds and copy live here only. */

export const PAGE_SIZE = 6
export const SEARCH_MAX = 120
export const NOTE_MIN = 1
export const NOTE_MAX = 500

export const ADVISORY_BANNER = 'AI scores are advisory. A Moderator makes the final decision.'
export const ADVISORY_NOTE =
  'AI scores are advisory signals. The human moderator holds final authority for enforcement decisions.'

/** AI flag threshold (matches the backend platform setting ai_flag_threshold default). */
export const FLAG_THRESHOLD = 0.6
export const HIGH_RISK_THRESHOLD = 0.85

/** Human labels for the report-reason codes shown in the by-reason charts and tables. Unknown codes show verbatim. */
export const REASON_LABELS = Object.freeze({
  ABUSIVE: 'Abusive language',
  INAPPROPRIATE: 'Inappropriate language',
  HARASSMENT: 'Harassment',
  SPAM: 'Spam',
  FRAUD: 'Fraud / Scam',
  OFF_PLATFORM: 'Off-platform',
  CONTACT_DETAILS: 'Contact details',
  OFFENSIVE: 'Offensive',
  FAKE: 'Fake',
  OTHER: 'Other',
  UNSPECIFIED: 'Unspecified',
})

export function reasonLabel(code) {
  return REASON_LABELS[code] ?? code ?? 'Unspecified'
}

/** The three status tabs — identical switcher, identical position on every tab. */
export const STATUS_TABS = Object.freeze([
  { key: 'PENDING', label: 'Pending' },
  { key: 'HIDDEN', label: 'Hidden' },
  { key: 'REJECTED', label: 'Rejected' },
])

export const CONTENT_TYPES = Object.freeze([
  { value: 'MESSAGE', label: 'Chat message', icon: 'message' },
  { value: 'REVIEW', label: 'Review', icon: 'star' },
  { value: 'LISTING', label: 'Service listing', icon: 'grid' },
  { value: 'PROVIDER_PROFILE', label: 'Provider profile', icon: 'userCircle' },
  { value: 'COMMENT', label: 'Comment', icon: 'message' },
])

export const CONTENT_TYPE_LABEL = Object.fromEntries(CONTENT_TYPES.map((t) => [t.value, t.label]))
export const CONTENT_TYPE_ICON = Object.fromEntries(CONTENT_TYPES.map((t) => [t.value, t.icon]))

export const TYPE_FILTER_OPTIONS = Object.freeze([
  { value: '', label: 'Type: All Types' },
  ...CONTENT_TYPES.map((t) => ({ value: t.value, label: t.label })),
])

/**
 * AI-score filter options, derived from the effective backend thresholds (F8) so the labels and cut-off values match
 * the configured policy. Falls back to the config defaults before the thresholds have loaded.
 */
export function scoreFilterOptions(thresholds) {
  const flag = thresholds?.flag ?? FLAG_THRESHOLD
  const highRisk = thresholds?.highRisk ?? HIGH_RISK_THRESHOLD
  const elevated = Math.round(((flag + highRisk) / 2) * 100) / 100
  const fmt = (n) => n.toFixed(2)
  return Object.freeze([
    { value: '', label: 'AI Score: All Scores' },
    { value: fmt(flag), label: `Flagged (≥ ${fmt(flag)})` },
    { value: fmt(elevated), label: `Elevated (≥ ${fmt(elevated)})` },
    { value: fmt(highRisk), label: `High risk (≥ ${fmt(highRisk)})` },
  ])
}

/** Default filter options (used before thresholds load / by callers without them). */
export const SCORE_FILTER_OPTIONS = scoreFilterOptions()

export const STATUS_CHIP = Object.freeze({
  PENDING: { label: 'Pending', variant: 'warning' },
  HIDDEN: { label: 'Hidden', variant: 'danger' },
  REJECTED: { label: 'Rejected', variant: 'success' },
})

/**
 * Reason options for the Hide content modal. Sent as the case `reason` string (backend accepts any ≤100 chars; for
 * REVIEW it maps to a WP08 removal reason server-side). Advisory labels only.
 */
export const HIDE_REASON_OPTIONS = Object.freeze([
  { value: 'ABUSIVE', label: 'Abusive or harassing language' },
  { value: 'CONTACT_DETAILS', label: 'Shared contact details' },
  { value: 'OFF_PLATFORM', label: 'Off-platform / payment circumvention' },
  { value: 'SPAM', label: 'Spam or advertising' },
  { value: 'FRAUD', label: 'Fraud or scam' },
  { value: 'OTHER', label: 'Other policy violation' },
])

/** Administrative-note presets for the decision panel. */
export const NOTE_PRESETS = Object.freeze([
  { key: 'violation', label: 'Violation confirmed', text: 'Violation confirmed after review of the reported content and AI signals.' },
  { key: 'false-positive', label: 'False positive', text: 'Reviewed and found to be a false positive; content is within policy.' },
  { key: 'warning', label: 'Needs warning', text: 'Borderline content; a warning is warranted but removal is not required.' },
])

/** Tone for an AI score chip. Uses authoritative backend thresholds when provided. */
export function scoreTone(score, thresholds) {
  if (score == null) return 'neutral'
  const highRisk = thresholds?.highRisk ?? HIGH_RISK_THRESHOLD
  const flag = thresholds?.flag ?? FLAG_THRESHOLD
  if (score >= highRisk) return 'danger'
  if (score >= flag) return 'warning'
  return 'neutral'
}
