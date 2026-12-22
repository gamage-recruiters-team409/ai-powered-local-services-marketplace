/** WP08 review moderation (S14–S16): labels, rules and text highlighting. Mirrors the backend rules. */

export const QUEUE_FILTERS = Object.freeze([
  { value: 'ALL', label: 'All' },
  { value: 'FLAGGED', label: 'Flagged' },
  { value: 'REPORTED', label: 'Reported' },
])

/** Fired after a decision or an undo, so an open queue reloads its list and counts. */
export const MODERATION_CHANGED_EVENT = 'review-moderation-changed'

/** S14 tabs (backend ModerationQueueTab); `count` is the key in the counts response. */
export const QUEUE_TABS = Object.freeze([
  { value: 'PENDING', label: 'Pending', count: 'pending' },
  { value: 'REMOVED', label: 'Removed', count: 'removed' },
  { value: 'RESOLVED', label: 'Resolved', count: 'resolved' },
])

/** S14 source filter (backend ModerationSource). */
export const SOURCE_OPTIONS = Object.freeze([
  { value: 'ALL', label: 'Source: All' },
  { value: 'RULE_CHECK', label: 'Rule check' },
  { value: 'AI_SCORE', label: 'AI score' },
  { value: 'USER_REPORT', label: 'User report' },
  { value: 'REPLY_CHECK', label: 'Provider reply' },
])

export const RATING_OPTIONS = Object.freeze([
  { value: '', label: 'Rating' },
  ...[5, 4, 3, 2, 1].map((stars) => ({ value: String(stars), label: `${stars} star${stars === 1 ? '' : 's'}` })),
])

/** S14 date filter: submitted within the last N days ('' = any time). */
export const DATE_OPTIONS = Object.freeze([
  { value: '', label: 'Date' },
  { value: '1', label: 'Last 24 hours' },
  { value: '7', label: 'Last 7 days' },
  { value: '30', label: 'Last 30 days' },
  { value: '90', label: 'Last 90 days' },
])

/** ISO instant for a DATE_OPTIONS value, or undefined for "any time". */
export function dateFrom(days, now = Date.now()) {
  const n = Number.parseInt(days, 10)
  return Number.isFinite(n) && n > 0 ? new Date(now - n * 86_400_000).toISOString() : undefined
}

/** Backend PublishReason codes (saved in the moderation history, not shown to the customer). */
export const PUBLISH_REASONS = Object.freeze([
  { value: 'NO_POLICY_VIOLATION', label: 'Checked – no policy violation' },
  { value: 'AUTOMATIC_CHECK_WRONG', label: 'The automatic check was wrong' },
  { value: 'REPORTS_NOT_VALID', label: 'The user reports are not valid' },
  { value: 'ACCEPTABLE_IN_CONTEXT', label: 'Acceptable in this context' },
  { value: 'OTHER', label: 'Other – see the details' },
])

const SOURCE_LABELS = { RULE_CHECK: 'RULE_CHECK', AI_SCORE: 'AI_SCORE', USER_REPORT: 'USER_REPORT', REPLY_CHECK: 'REPLY_CHECK' }
export const sourceLabel = (source) => SOURCE_LABELS[source] ?? 'USER_REPORT'

/** Badge colour of the source chip: rule checks red, AI score blue, user reports amber. */
export const sourceVariant = (source) => ({ RULE_CHECK: 'error', AI_SCORE: 'info', REPLY_CHECK: 'neutral' })[source] ?? 'warning'

const AI_CATEGORY_TEXT = {
  CONTACT_SHARING: 'Likely contains contact details.',
  ABUSE: 'Likely contains abusive language.',
  SPAM: 'Likely spam or advertising.',
  FRAUD: 'Possible fraud or a payment outside the platform.',
  CLEAN: 'No risk found in the text.',
}
export const aiCategoryText = (category) => AI_CATEGORY_TEXT[category] ?? 'The AI check could not name a risk category.'

/** Risk level of an AI-004 score (same defaults as WP09: flag 0.60, high risk 0.85). */
export function riskLevel(score) {
  if (score == null) return 'none'
  if (score >= 0.85) return 'high'
  if (score >= 0.6) return 'medium'
  return 'low'
}

export const formatScore = (score) => (score == null ? '—' : Number(score).toFixed(2))

/** "2 reports · “Spam” (1) · “Fake review” (1)" style counts per reason. */
export function reportReasonCounts(reports = []) {
  const counts = new Map()
  reports.forEach((report) => counts.set(report.reason, (counts.get(report.reason) ?? 0) + 1))
  return [...counts.entries()].map(([reason, count]) => ({ reason, label: reportReasonLabel(reason), count }))
}

/** Backend RemovalReason codes; the label is what the customer sees. */
export const REMOVAL_REASONS = Object.freeze([
  { value: 'CONTACT_DETAILS', label: 'Contains contact details' },
  { value: 'OFFENSIVE', label: 'Offensive or abusive language' },
  { value: 'SPAM', label: 'Spam or advertising' },
  { value: 'FAKE', label: 'Not a genuine review of this booking' },
  { value: 'NOT_RELATED', label: 'Not about this service' },
  { value: 'OTHER', label: 'Breaks the review guidelines' },
])

const FLAG_LABELS = {
  CONTACT_DETAILS: 'Contact details',
  LINK: 'Link',
  BLOCKED_WORDS: 'Blocked words',
  AI_SCORE: 'AI check',
}

const FLAG_MESSAGES = {
  CONTACT_DETAILS: 'The text contains a phone number or e-mail address.',
  LINK: 'The text contains a web link or domain name.',
  BLOCKED_WORDS: 'The text contains a blocked word or phrase.',
  AI_SCORE: 'The AI moderation check (AI-004) asked for a manual review.',
}

const REPORT_REASONS = {
  SPAM: 'Spam',
  OFFENSIVE: 'Offensive',
  CONTACT_DETAILS: 'Contact details',
  FAKE: 'Fake review',
  OTHER: 'Other',
}

const ACTION_LABELS = {
  AUTO_FLAGGED: 'Held by the automatic checks',
  PUBLISHED: 'Published by a moderator',
  REPORTS_DISMISSED: 'Reports dismissed, review kept',
  REMOVED: 'Removed by a moderator',
  RESTORED: 'Restored by a moderator',
  REPLY_HIDDEN: "Provider's reply hidden by a moderator",
  REPLY_RESTORED: "Provider's reply shown again by a moderator",
  UNDONE: 'Decision undone by the moderator',
  REPLY_APPROVED: "Provider's reply approved by a moderator",
}

export const flagLabel = (flag) => FLAG_LABELS[flag] ?? flag
export const flagMessage = (flag) => FLAG_MESSAGES[flag] ?? 'Held for a manual check.'
export const reportReasonLabel = (reason) => REPORT_REASONS[reason] ?? reason
export const actionLabel = (action) => ACTION_LABELS[action] ?? action
export const removalReasonLabel = (code) => REMOVAL_REASONS.find((r) => r.value === code)?.label ?? code
export const publishReasonLabel = (code) => PUBLISH_REASONS.find((r) => r.value === code)?.label ?? code

/** Why the review is in the queue: 'FLAGGED' (held by the checks) or 'REPORTED' (published, open reports). */
export function queueSource(review) {
  if (review?.status === 'AWAITING_MODERATION') return 'FLAGGED'
  if (review?.status === 'PUBLISHED' && review.openReportCount > 0) return 'REPORTED'
  return null
}

/**
 * Which decisions the backend accepts for this review:
 * held → publish or remove · published with open reports → keep (dismiss reports) or remove ·
 * published without reports → remove · removed → none.
 */
export function availableActions(review) {
  switch (review?.status) {
    case 'AWAITING_MODERATION':
      return { publish: 'PUBLISH', remove: true }
    case 'PUBLISHED':
      return { publish: review.openReportCount > 0 ? 'KEEP' : null, remove: true }
    case 'REMOVED':
      return { publish: null, remove: false, restore: true }
    default:
      return { publish: null, remove: false }
  }
}

/** A provider reply held by the automatic checks: the moderator approves (shows) or hides it. */
export const isReplyHeld = (review) => Boolean(review?.providerReply?.awaitingModeration)

/** Clear message for an API error (409 conflicts and 403 get a specific text). */
export function moderationErrorMessage(error) {
  const status = error?.response?.status ?? error?.status
  const code = error?.response?.data?.error ?? error?.code
  if (status === 409 && code === 'REPLY_NOT_AWAITING_MODERATION') {
    return 'This reply is no longer waiting for a moderator. Reload the review to see its current state.'
  }
  if (status === 409 && code === 'REVIEW_UNDO_NOT_AVAILABLE') {
    return 'This decision can no longer be undone.'
  }
  if (status === 409 && code === 'REVIEW_UPDATE_CONFLICT') {
    return 'This review was changed by another moderator. It has been reloaded – please check it again.'
  }
  if (status === 403) {
    return 'You can view this review, but only a moderator can make a decision.'
  }
  return error?.response?.data?.message ?? 'Something went wrong. Please try again.'
}

export const isConflict = (error) => (error?.response?.status ?? error?.status) === 409

// Same patterns as the backend ReviewContentChecker (default blocked words only).
const EMAIL = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g
const PHONE = /\+?\d[\d\s().-]{7,}\d/g
const LINK = /(https?:\/\/\S+|www\.\S+|\b[a-z0-9-]+\.(com|lk|net|org|io|info|biz)\b)/gi
const BLOCKED = /(?<![\p{L}\p{N}])(whatsapp|telegram|viber|dm me)(?![\p{L}\p{N}])/giu

/**
 * Splits the review text into [{ text, hit }] so the parts the checks object to can be highlighted.
 * Phone candidates count only with 9 or more digits, as in the backend.
 */
export function highlightSegments(text = '') {
  const ranges = []
  const collect = (pattern, accept = () => true) => {
    for (const match of text.matchAll(pattern)) {
      if (accept(match[0])) ranges.push([match.index, match.index + match[0].length])
    }
  }
  collect(EMAIL)
  collect(PHONE, (value) => value.replace(/\D/g, '').length >= 9)
  collect(LINK)
  collect(BLOCKED)
  ranges.sort((a, b) => a[0] - b[0])

  const segments = []
  let cursor = 0
  for (const [start, end] of ranges) {
    if (end <= cursor) continue
    const from = Math.max(start, cursor)
    if (from > cursor) segments.push({ text: text.slice(cursor, from), hit: false })
    segments.push({ text: text.slice(from, end), hit: true })
    cursor = end
  }
  if (cursor < text.length) segments.push({ text: text.slice(cursor), hit: false })
  return segments
}

/** Short preview of a review text for the queue table. */
export function excerpt(text = '', max = 90) {
  const clean = text.replace(/\s+/g, ' ').trim()
  return clean.length > max ? `${clean.slice(0, max - 1)}…` : clean
}
