/**
 * In-memory moderation API for local work (VITE_USE_COMPLETION_MOCK=true). Same rules as the backend:
 * Pending = held reviews + published reviews with open reports; Removed; Resolved = published after a decision.
 * Decisions need the current revision; a moderator can undo their own last decision for 10 minutes.
 */
import { REMOVAL_REASONS } from '../utils/moderationUtils'

let reviews = []
let reports = []

const MOCK_MODERATOR = 'mock-moderator'
const UNDO_WINDOW_MS = 10 * 60_000
const RULE_FLAGS = ['CONTACT_DETAILS', 'LINK', 'BLOCKED_WORDS']

const wait = (value) => new Promise((resolve) => setTimeout(() => resolve(structuredClone(value)), 250))

function apiError(status, error, message) {
  const err = new Error(message)
  err.response = { status, data: { status, error, message } }
  return err
}

const hoursAgo = (h) => new Date(Date.now() - h * 3600_000).toISOString()

function sourceOf(review) {
  if (review.providerReply?.awaitingModeration) return 'REPLY_CHECK'
  const flags = review.moderationFlags ?? []
  if (flags.some((flag) => RULE_FLAGS.includes(flag))) return 'RULE_CHECK'
  if (flags.includes('AI_SCORE')) return 'AI_SCORE'
  return 'USER_REPORT'
}

function toResponse(review) {
  return { ...review, source: sourceOf(review) }
}

function demoReview(id, fields) {
  return {
    id, listingId: 'ls-1', edited: false, providerReply: null, removalReason: null, openReportCount: 0,
    moderationFlags: [], history: [], moderationRevision: 0, ...fields, updatedAt: fields.updatedAt ?? fields.createdAt,
  }
}

export function seedDemoModeration() {
  reviews = [
    demoReview('mrv-1', {
      bookingId: 'BK-2041', providerId: 'p-1', providerName: 'Bright Home Cleaning', customerId: 'c-88', customerName: 'Nimal P.',
      rating: 2, comment: 'Call me on 077 123 4567 for a discount next time.', status: 'AWAITING_MODERATION',
      moderationFlags: ['CONTACT_DETAILS', 'AI_SCORE'], aiRiskScore: 0.91, aiRiskCategory: 'CONTACT_SHARING', createdAt: hoursAgo(30),
    }),
    demoReview('mrv-2', {
      bookingId: 'BK-2038', providerId: 'p-2', providerName: 'Kamal Fixers', customerId: 'c-2', customerName: 'Kasun Perera',
      rating: 1, comment: 'Worst service, total scam. They asked for an advance payment.', status: 'AWAITING_MODERATION',
      moderationFlags: ['AI_SCORE'], aiRiskScore: 0.78, aiRiskCategory: 'FRAUD', createdAt: hoursAgo(28),
    }),
    demoReview('mrv-3', {
      bookingId: 'BK-2001', providerId: 'p-3', providerName: 'CoolFix', customerId: 'c-3', customerName: 'Amaya R.',
      rating: 3, comment: 'Visit www.cheapfix.lk for better deals', status: 'AWAITING_MODERATION',
      moderationFlags: ['LINK'], aiRiskScore: 0.66, aiRiskCategory: 'SPAM', createdAt: hoursAgo(50),
    }),
    demoReview('mrv-4', {
      bookingId: 'BK-1990', providerId: 'p-4', providerName: 'Shine Cleaners', customerId: 'c-4', customerName: 'Nimali F.',
      rating: 2, comment: 'Rude staff, they are all cheats.', status: 'PUBLISHED', openReportCount: 2,
      aiRiskScore: 0.12, aiRiskCategory: 'CLEAN', createdAt: hoursAgo(70), moderationRevision: 2,
    }),
    demoReview('mrv-5', {
      bookingId: 'BK-1950', providerId: 'p-5', providerName: 'Green Hands', customerId: 'c-5', customerName: 'Ruwan S.',
      rating: 1, comment: 'Message me on WhatsApp for cheaper rates', status: 'REMOVED', removalReason: 'Contains contact details',
      moderationFlags: ['BLOCKED_WORDS'], aiRiskScore: 0.8, aiRiskCategory: 'CONTACT_SHARING', createdAt: hoursAgo(120), updatedAt: hoursAgo(100),
      moderationRevision: 1,
      history: [{ action: 'REMOVED', fromStatus: 'AWAITING_MODERATION', toStatus: 'REMOVED', reasonCode: 'CONTACT_DETAILS', actorId: 'mod-x', at: hoursAgo(100) }],
    }),
    demoReview('mrv-6', {
      bookingId: 'BK-1901', providerId: 'p-1', providerName: 'Bright Home Cleaning', customerId: 'c-6', customerName: 'Dilini K.',
      rating: 5, comment: 'Lovely work, see our photos at example.com', status: 'PUBLISHED',
      moderationFlags: ['LINK'], aiRiskScore: 0.2, aiRiskCategory: 'CLEAN', createdAt: hoursAgo(200), updatedAt: hoursAgo(180),
      moderationRevision: 1,
      history: [{ action: 'PUBLISHED', fromStatus: 'AWAITING_MODERATION', toStatus: 'PUBLISHED', publishReason: 'AUTOMATIC_CHECK_WRONG', actorId: 'mod-x', at: hoursAgo(180) }],
    }),
    demoReview('mrv-7', {
      bookingId: 'BK-2050', providerId: 'p-2', providerName: 'Kamal Fixers', customerId: 'c-7', customerName: 'Sanduni W.',
      rating: 4, comment: 'Good work, came on time.', status: 'PUBLISHED', aiRiskScore: 0.05, aiRiskCategory: 'CLEAN',
      createdAt: hoursAgo(20), moderationRevision: 1,
      providerReply: { text: 'Thanks! Call me on 071 555 1234 for your next job.', repliedAt: hoursAgo(10), awaitingModeration: true, flags: ['CONTACT_DETAILS'] },
    }),
  ]
  reports = [
    { id: 'rp-1', reviewId: 'mrv-4', reporterRole: 'PROVIDER', reason: 'OFFENSIVE', details: 'Calls us cheats.', status: 'OPEN', createdAt: hoursAgo(40) },
    { id: 'rp-2', reviewId: 'mrv-4', reporterRole: 'CUSTOMER', reason: 'FAKE', details: null, status: 'OPEN', createdAt: hoursAgo(36) },
  ]
}

function inTab(review, tab) {
  if (tab === 'REMOVED') return review.status === 'REMOVED'
  if (tab === 'RESOLVED') {
    return review.status === 'PUBLISHED' && !(review.openReportCount > 0) && !review.providerReply?.awaitingModeration
      && (review.history ?? []).some((entry) => ['PUBLISHED', 'REPORTS_DISMISSED', 'RESTORED'].includes(entry.action))
  }
  return review.status === 'AWAITING_MODERATION' || (review.status === 'PUBLISHED' && review.openReportCount > 0)
    || Boolean(review.providerReply?.awaitingModeration)
}

function matchesFilters(review, { source, rating, from, q } = {}) {
  if (source && source !== 'ALL' && sourceOf(review) !== source) return false
  if (rating && review.rating !== Number(rating)) return false
  if (from && review.createdAt < from) return false
  if (q && q.trim()) {
    const needle = q.trim().toLowerCase()
    const haystack = [review.comment, review.providerName, review.customerName].join(' ').toLowerCase()
    if (!haystack.includes(needle)) return false
  }
  return true
}

export async function getQueue({ tab = 'PENDING', page = 0, size = 10, ...filters } = {}) {
  const all = reviews
    .filter((r) => inTab(r, tab) && matchesFilters(r, filters))
    .sort((a, b) => (tab === 'PENDING' ? a.createdAt.localeCompare(b.createdAt) : b.updatedAt.localeCompare(a.updatedAt)))
  const content = all.slice(page * size, page * size + size).map(toResponse)
  return wait({ content, page, size, totalElements: all.length, totalPages: Math.ceil(all.length / size) })
}

export async function getQueueCounts(filters = {}) {
  const count = (tab) => reviews.filter((r) => inTab(r, tab) && matchesFilters(r, filters)).length
  return wait({ pending: count('PENDING'), removed: count('REMOVED'), resolved: count('RESOLVED') })
}

export async function getReview(reviewId) {
  const review = reviews.find((r) => r.id === reviewId)
  if (!review) throw apiError(404, 'REVIEW_NOT_FOUND', 'Review not found')
  return wait({
    review: toResponse(review),
    openReports: reports.filter((p) => p.reviewId === reviewId && p.status === 'OPEN'),
    history: review.history ?? [],
  })
}

function find(reviewId, revision) {
  const review = reviews.find((r) => r.id === reviewId)
  if (!review) throw apiError(404, 'REVIEW_NOT_FOUND', 'Review not found')
  if (review.moderationRevision !== revision) {
    throw apiError(409, 'REVIEW_UPDATE_CONFLICT', 'This review was changed by another request at the same time. Please reload it and try again')
  }
  return review
}

function decide(reviewId, revision, action, toStatus, extra = {}) {
  const review = find(reviewId, revision)
  const at = new Date().toISOString()
  const closed = reports.filter((p) => p.reviewId === reviewId && p.status === 'OPEN')
  closed.forEach((p) => Object.assign(p, { status: 'RESOLVED', resolution: action, resolvedAt: at }))
  review.history = [...(review.history ?? []), { action, fromStatus: review.status, toStatus, actorId: MOCK_MODERATOR, at, ...extra }]
  review.status = toStatus
  review.openReportCount = 0
  review.moderationRevision += 1
  review.updatedAt = at
  return review
}

export async function publishReview(reviewId, { reasonCode, note, revision }) {
  if (!reasonCode) throw apiError(400, 'VALIDATION_FAILED', 'Please choose a reason')
  const current = reviews.find((r) => r.id === reviewId)
  const action = current?.status === 'PUBLISHED' ? 'REPORTS_DISMISSED' : 'PUBLISHED'
  return wait(toResponse(decide(reviewId, revision, action, 'PUBLISHED', { publishReason: reasonCode, note: note || null })))
}

export async function removeReview(reviewId, { reasonCode, note, revision }) {
  const review = decide(reviewId, revision, 'REMOVED', 'REMOVED', { reasonCode, note: note || null })
  review.removalReason = REMOVAL_REASONS.find((r) => r.value === reasonCode)?.label ?? reasonCode
  return wait(toResponse(review))
}

export async function restoreReview(reviewId, { note, revision }) {
  const current = reviews.find((r) => r.id === reviewId)
  if (current && current.status !== 'REMOVED') throw apiError(409, 'REVIEW_NOT_REMOVED', 'Only a removed review can be restored')
  const review = decide(reviewId, revision, 'RESTORED', 'PUBLISHED', { note: note || null })
  review.removalReason = null
  return wait(toResponse(review))
}

export async function undoDecision(reviewId, { revision }) {
  const review = reviews.find((r) => r.id === reviewId)
  if (!review) throw apiError(404, 'REVIEW_NOT_FOUND', 'Review not found')
  const history = review.history ?? []
  const last = history[history.length - 1]
  const undoable = last && ['PUBLISHED', 'REPORTS_DISMISSED', 'REMOVED', 'RESTORED'].includes(last.action)
    && last.actorId === MOCK_MODERATOR && Date.now() - Date.parse(last.at) <= UNDO_WINDOW_MS && review.status === last.toStatus
  if (!undoable) throw apiError(409, 'REVIEW_UNDO_NOT_AVAILABLE', 'This decision can no longer be undone')
  find(reviewId, revision)

  const reopened = reports.filter((p) => p.reviewId === reviewId && p.status === 'RESOLVED' && p.resolution === last.action && p.resolvedAt === last.at)
  reopened.forEach((p) => Object.assign(p, { status: 'OPEN', resolution: null, resolvedAt: null }))
  const at = new Date().toISOString()
  review.history = [...history, { action: 'UNDONE', undoneAction: last.action, fromStatus: review.status, toStatus: last.fromStatus, actorId: MOCK_MODERATOR, at }]
  review.status = last.fromStatus
  review.openReportCount = reopened.length
  if (review.status === 'REMOVED') {
    const removal = [...history].reverse().find((entry) => entry.action === 'REMOVED')
    review.removalReason = REMOVAL_REASONS.find((r) => r.value === removal?.reasonCode)?.label ?? 'Breaks the review guidelines'
  } else {
    review.removalReason = null
  }
  review.moderationRevision += 1
  review.updatedAt = at
  return wait(toResponse(review))
}

function decideReply(reviewId, revision, action, change, extra = {}) {
  const review = reviews.find((r) => r.id === reviewId)
  if (!review) throw apiError(404, 'REVIEW_NOT_FOUND', 'Review not found')
  if (!review.providerReply?.awaitingModeration) {
    throw apiError(409, 'REPLY_NOT_AWAITING_MODERATION', 'This reply is not waiting for a moderator')
  }
  find(reviewId, revision)
  const at = new Date().toISOString()
  review.history = [...(review.history ?? []), { action, fromStatus: review.status, toStatus: review.status, actorId: MOCK_MODERATOR, at, ...extra }]
  review.providerReply = change(review.providerReply)
  review.moderationRevision += 1
  review.updatedAt = at
  return wait(toResponse(review))
}

export async function approveReply(reviewId, { note, revision }) {
  return decideReply(reviewId, revision, 'REPLY_APPROVED', (reply) => ({ ...reply, awaitingModeration: false }), { note: note || null })
}

export async function hideReply(reviewId, { reasonCode, note, revision }) {
  // A hidden reply is left out of the moderation view, as in the backend
  return decideReply(reviewId, revision, 'REPLY_HIDDEN', () => null, { reasonCode, note: note || null })
}
