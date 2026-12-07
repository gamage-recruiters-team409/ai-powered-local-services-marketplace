/**
 * WP08 – Review moderation API (real backend, PR #41). MODERATOR decides, SUPER_ADMIN views only.
 *   GET  /admin/reviews?tab=PENDING|REMOVED|RESOLVED&source=&rating=&from=&q=&page=&size= → ModerationPageResponse
 *   GET  /admin/reviews/counts?source=&rating=&from=&q=            → { pending, removed, resolved }
 *   GET  /admin/reviews/{id}                                       → { review, openReports, history }
 *   POST /admin/reviews/{id}/publish  { reasonCode, note?, revision } → ModerationReviewResponse
 *   POST /admin/reviews/{id}/remove   { reasonCode, note?, revision } → ModerationReviewResponse
 *   POST /admin/reviews/{id}/restore  { note?, revision }          → ModerationReviewResponse
 *   POST /admin/reviews/{id}/undo     { revision }                 → ModerationReviewResponse (own last decision)
 *   POST /admin/reviews/{id}/reply/approve { note?, revision }     → ModerationReviewResponse (held reply shown)
 *   POST /admin/reviews/{id}/reply/hide    { reasonCode, note?, revision } → ModerationReviewResponse
 * `revision` is the review's moderationRevision the moderator saw; an outdated one returns 409.
 */
import axios from 'axios'

// Same rules as the other admin clients (token through the auth bridge, only sent to the API origin).
import { shouldAttachToken } from '../../disputes-admin/services/apiTokenGuard'
import { getAccessToken } from '../../disputes-admin/services/authBridge'

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL

const http = axios.create({ baseURL: API_BASE_URL, timeout: 15000 })

http.interceptors.request.use((config) => {
  if (!API_BASE_URL) {
    throw new Error('VITE_API_BASE_URL is not configured')
  }
  const token = getAccessToken()
  if (token && shouldAttachToken(config.url, config.baseURL, API_BASE_URL)) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

const BASE = '/admin/reviews'
const item = (reviewId) => `${BASE}/${encodeURIComponent(reviewId)}`

/** Only the filters that are set (empty values are left out of the query string). */
function filterParams({ source, rating, from, q } = {}) {
  const params = {}
  if (source && source !== 'ALL') params.source = source
  if (rating) params.rating = rating
  if (from) params.from = from
  if (q && q.trim()) params.q = q.trim()
  return params
}

/** S14 – one page of a tab with the filters. page is 0-based. */
export async function getQueue({ tab = 'PENDING', page = 0, size = 10, ...filters } = {}) {
  const { data } = await http.get(BASE, { params: { tab, ...filterParams(filters), page, size } })
  return data
}

/** S14 – number of reviews in each tab for the same filters. */
export async function getQueueCounts(filters = {}) {
  const { data } = await http.get(`${BASE}/counts`, { params: filterParams(filters) })
  return data
}

/** S15 – the review, its open reports and its moderation history. */
export async function getReview(reviewId) {
  const { data } = await http.get(item(reviewId))
  return data
}

/** Publishes a held review, or keeps a reported one (dismisses its reports). */
export async function publishReview(reviewId, { reasonCode, note, revision }) {
  const { data } = await http.post(`${item(reviewId)}/publish`, { reasonCode, note: note || null, revision })
  return data
}

/** Removes a review with a reason (shown to the customer). */
export async function removeReview(reviewId, { reasonCode, note, revision }) {
  const { data } = await http.post(`${item(reviewId)}/remove`, { reasonCode, note: note || null, revision })
  return data
}

/** Puts a removed review back (REMOVED → PUBLISHED). */
export async function restoreReview(reviewId, { note, revision }) {
  const { data } = await http.post(`${item(reviewId)}/restore`, { note: note || null, revision })
  return data
}

/** Undoes the moderator's own last decision; revision = the one that decision returned. */
export async function undoDecision(reviewId, { revision }) {
  const { data } = await http.post(`${item(reviewId)}/undo`, { revision })
  return data
}

/** Approves a provider reply held by the automatic checks: customers see it from now on. */
export async function approveReply(reviewId, { note, revision }) {
  const { data } = await http.post(`${item(reviewId)}/reply/approve`, { note: note || null, revision })
  return data
}

/** Hides a provider reply (also one held by the automatic checks); a reason is required. */
export async function hideReply(reviewId, { reasonCode, note, revision }) {
  const { data } = await http.post(`${item(reviewId)}/reply/hide`, { reasonCode, note: note || null, revision })
  return data
}
