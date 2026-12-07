/**
 * The booking's decided dispute for the completion card (WP08 → WP09), read with the existing dispute API.
 * After an admin decided a dispute, the card shows the decision and, while the appeal window is open,
 * "Open appeal", which leads to the Dispute Details screen (WP09) where the appeal is submitted; a different
 * admin reviews it.
 *
 * Returns { id, status: 'RESOLVED', disputeStatus, resolvedAt, outcome, canAppeal } or null (no decided dispute,
 * or the dispute service could not be read – the card then simply shows no dispute notice).
 */
import { fetchDispute, fetchMyDisputes } from '../../disputes/services/disputesApi'
import { outcomeText } from '../../disputes/utils/outcome'

/** Dispute statuses after an admin decision: decided, appealed, and final after the appeal. */
export const DECIDED_DISPUTE_STATUSES = Object.freeze(['RESOLVED', 'APPEALED', 'RESOLVED_FINAL'])

const LOOKUP_PAGE_SIZE = 100

/** Loop guard only (LOOKUP_PAGE_SIZE × this many disputes); the lookup normally stops at the server's totalPages. */
export const MAX_LOOKUP_PAGES = 200

/**
 * The booking's newest dispute with one of `statuses`, read page by page from GET /disputes/my until the server's
 * last page (TL F4): a matching dispute on any page is found, also when the server uses a smaller page size than
 * requested. WP09 has no booking-specific lookup yet, so the party's own list is used (same authorization).
 * `signal` cancels the lookup; a lookup that cannot finish throws instead of returning a partial answer.
 */
async function latestBookingDispute(statuses, bookingId, signal) {
  const matches = []
  for (let page = 0; page < MAX_LOOKUP_PAGES; page += 1) {
    const result = await fetchMyDisputes({ statuses: [...statuses], page, size: LOOKUP_PAGE_SIZE }, signal)
    const content = result?.content ?? []
    matches.push(...content.filter((item) => item.bookingId === bookingId))
    const totalPages = Number(result?.totalPages ?? 0)
    if (content.length === 0 || page + 1 >= totalPages) {
      return matches.sort((a, b) => String(b.updatedAt ?? '').localeCompare(String(a.updatedAt ?? '')))[0] ?? null
    }
  }
  throw new Error('The dispute list is too long to search completely')
}

export async function findDecidedDispute(bookingId, signal) {
  if (!bookingId) return null
  try {
    const summary = await latestBookingDispute(DECIDED_DISPUTE_STATUSES, bookingId, signal)
    if (!summary) return null
    const detail = await fetchDispute(summary.id, signal)
    return {
      id: detail.id,
      // The completion sections show the notice for a decided dispute ('RESOLVED'); disputeStatus keeps the real one
      status: 'RESOLVED',
      disputeStatus: detail.status,
      resolvedAt: detail.outcome?.decidedAt ?? detail.updatedAt ?? null,
      outcome: outcomeText(detail.outcome) || null,
      canAppeal: detail.appealEligible === true,
      appealDeadline: detail.appealDeadline ?? null,
    }
  } catch {
    return null
  }
}

/** Dispute statuses before an admin decision. */
export const OPEN_DISPUTE_STATUSES = Object.freeze(['OPEN', 'AWAITING_RESPONSE', 'UNDER_REVIEW'])

/**
 * The booking's open dispute (before a decision), for the "View dispute" link while the booking is DISPUTED.
 * Needed when the completion record has no dispute id – for example a dispute raised from the dispute pages
 * (WP09) instead of the completion card. Returns { id, status: 'OPEN', disputeStatus } or null.
 */
export async function findOpenDispute(bookingId, signal) {
  if (!bookingId) return null
  try {
    const summary = await latestBookingDispute(OPEN_DISPUTE_STATUSES, bookingId, signal)
    return summary ? { id: summary.id, status: 'OPEN', disputeStatus: summary.status } : null
  } catch {
    return null
  }
}

