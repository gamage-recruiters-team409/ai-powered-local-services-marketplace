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

export async function findDecidedDispute(bookingId, signal) {
  if (!bookingId) return null
  try {
    const page = await fetchMyDisputes({ statuses: [...DECIDED_DISPUTE_STATUSES], page: 0, size: LOOKUP_PAGE_SIZE }, signal)
    const summary = (page?.content ?? [])
      .filter((item) => item.bookingId === bookingId)
      .sort((a, b) => String(b.updatedAt ?? '').localeCompare(String(a.updatedAt ?? '')))[0]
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
    const page = await fetchMyDisputes({ statuses: [...OPEN_DISPUTE_STATUSES], page: 0, size: LOOKUP_PAGE_SIZE }, signal)
    const summary = (page?.content ?? [])
      .filter((item) => item.bookingId === bookingId)
      .sort((a, b) => String(b.updatedAt ?? '').localeCompare(String(a.updatedAt ?? '')))[0]
    return summary ? { id: summary.id, status: 'OPEN', disputeStatus: summary.status } : null
  } catch {
    return null
  }
}

