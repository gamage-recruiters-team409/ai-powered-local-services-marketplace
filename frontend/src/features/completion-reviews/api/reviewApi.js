/**
 * WP08 – Review API (real backend, PR #17).
 * Customer: POST /reviews, PUT /reviews/{id}, GET /reviews/me, GET /reviews/me/to-review
 * Provider: GET /providers/me/reviews, PUT /reviews/{id}/reply, GET /providers/{providerId}/rating-summary
 * Report (customer or provider): POST /reports (WP09 moderation — opens a PENDING moderation case)
 * Response shape: ReviewResponse { id, bookingId, listingId, providerId, rating, comment, status,
 *                                  providerReply, edited, editedAt, createdAt }
 */
import axios from 'axios'

// Temporary: the dev token helper lives in the admin feature until a shared auth client exists (WP01).
import { getAccessToken } from '../../disputes-admin/services/authBridge'
import { REVIEW_PAGE_SIZE, collectReviewPages } from '../utils/reviewPaging'

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL

const http = axios.create({ baseURL: API_BASE_URL, timeout: 15000 })

http.interceptors.request.use((config) => {
  if (!API_BASE_URL) {
    throw new Error('VITE_API_BASE_URL is not configured')
  }
  const token = getAccessToken()
  if (token) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

/** One page of the customer's own reviews, newest first (ReviewPageResponse). */
export async function getMyReviewsPage(page = 0, size = REVIEW_PAGE_SIZE) {
  const { data } = await http.get('/reviews/me', { params: { page, size } })
  return data
}

/** S08/S09 – all of the customer's reviews, page by page: { reviews, total, complete } (see reviewPaging.js). */
export function getMyReviews() {
  return collectReviewPages(getMyReviewsPage)
}

/** S07 – body: { bookingId, rating (1–5), comment (optional, max 1000) }. */
export async function createReview({ bookingId, rating, comment }) {
  const { data } = await http.post('/reviews', { bookingId, rating, comment })
  return data
}

/** S08 – body: { rating, comment }. Allowed within 48 hours and before the provider replies. */
export async function updateReview(reviewId, { rating, comment }) {
  const { data } = await http.put(`/reviews/${encodeURIComponent(reviewId)}`, { rating, comment })
  return data
}

/**
 * Booking title and reference from Booking Details (WP05, GET /bookings/{id}; the customer may read their own
 * bookings). Cached per booking for this page session; null when it cannot be read (the card then shows the
 * booking reference only).
 */
const summaryCache = new Map()

export async function getBookingSummary(bookingId) {
  if (!bookingId) return null
  if (!summaryCache.has(bookingId)) {
    const request = http
      .get(`/bookings/${encodeURIComponent(bookingId)}`)
      .then(({ data }) => ({ id: data.id ?? bookingId, ref: data.ref ?? null, title: data.serviceTitle ?? null }))
      .catch(() => {
        summaryCache.delete(bookingId) // try again next time
        return null
      })
    summaryCache.set(bookingId, request)
  }
  return summaryCache.get(bookingId)
}

/**
 * S09 "To review": GET /reviews/me/to-review – completed bookings without a review, still inside the 7-day
 * window, newest first ({ bookingId, listingId, providerId, providerName, completedAt, reviewableUntil }).
 * Each item gets the booking title and reference from Booking Details.
 */
export const supportsToReview = true

export async function getBookingsToReview() {
  const { data } = await http.get('/reviews/me/to-review')
  const items = Array.isArray(data) ? data : []
  const summaries = await Promise.all(items.map((item) => getBookingSummary(item.bookingId)))
  return items.map((item, i) => ({
    id: item.bookingId,
    ref: summaries[i]?.ref ?? null,
    title: summaries[i]?.title ?? null,
    listingId: item.listingId,
    providerId: item.providerId,
    providerName: item.providerName ?? null,
    completedAt: item.completedAt,
    reviewableUntil: item.reviewableUntil,
  }))
}

// ---------------------------------------------------------------- provider (S11–S12)

/** One page of the signed-in provider's published reviews, newest first (ReviewPageResponse). */
export async function getProviderReviewsPage(page = 0, size = REVIEW_PAGE_SIZE) {
  const { data } = await http.get('/providers/me/reviews', { params: { page, size } })
  return data
}

/** S11 – all of the provider's reviews, page by page: { reviews, total, complete } (see reviewPaging.js). */
export function getProviderReviews() {
  return collectReviewPages(getProviderReviewsPage)
}

/** S11 – average, count and per-star counts from PUBLISHED reviews only. */
export async function getRatingSummary(providerId) {
  const { data } = await http.get(`/providers/${encodeURIComponent(providerId)}/rating-summary`)
  return data
}

/** S12 – body: { text } (max 1000). Only for PUBLISHED reviews of this provider. */
export async function replyToReview(reviewId, { text }) {
  const { data } = await http.put(`/reviews/${encodeURIComponent(reviewId)}/reply`, { text })
  return data
}

// ---------------------------------------------------------------- report (S10)

/**
 * S10 – report a review for moderation (WP09, FR-ADM-005).
 *
 * Posts to the WP09 reporting endpoint so the report opens a PENDING moderation_case that shows up in the
 * moderation Reported-content queue and increments the dashboard Pending / Reports-per-day / Reports-by-reason
 * counts. WP09 resolves the review through the WP08 read facade (existence → 404) before creating the case; it
 * never hides the review, so the review stays visible until a moderator decides.
 *
 * reason: SPAM | OFFENSIVE | CONTACT_DETAILS | FAKE | OTHER. details optional (max 500) → reporterNote.
 * 201 ReportAcknowledgementResponse { reportId, status, createdAt }.
 * 409 MODERATION_ALREADY_REPORTED when this user already has an open report on the review.
 */
export async function reportReview(reviewId, { reason, details }) {
  const body = { contentType: 'REVIEW', contentRef: reviewId, reason }
  const trimmed = details?.trim()
  if (trimmed) {
    body.reporterNote = trimmed
  }
  const { data } = await http.post('/reports', body)
  return data
}
