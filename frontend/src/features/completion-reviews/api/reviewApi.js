/**
 * WP08 – Review API (real backend, PR #17).
 * Customer: POST /reviews, PUT /reviews/{id}, GET /reviews/me
 * Provider: GET /providers/me/reviews, PUT /reviews/{id}/reply, GET /providers/{providerId}/rating-summary
 * Report (customer or provider): POST /reviews/{id}/reports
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
 * S09 "To review" needs the customer's completed bookings that have no review yet.
 * That list comes from the booking module (WP05 My Bookings), which is not available yet,
 * so the real API reports it as unsupported and the page shows a short notice instead.
 */
export const supportsToReview = false

export async function getBookingsToReview() {
  return []
}

/**
 * Booking title, provider name and completion date shown on the review cards.
 * Also comes from WP05; until then the cards show the booking reference only.
 */
export async function getBookingSummary() {
  return null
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
 * S10 – body: { reason (SPAM | OFFENSIVE | CONTACT_DETAILS | FAKE | OTHER), details (optional, max 500) }.
 * 201 ReviewReportResponse. 409 REVIEW_ALREADY_REPORTED / REVIEW_REPORT_NOT_ALLOWED / review not published.
 */
export async function reportReview(reviewId, { reason, details }) {
  const body = { reason }
  const trimmed = details?.trim()
  if (trimmed) {
    body.details = trimmed
  }
  const { data } = await http.post(`/reviews/${encodeURIComponent(reviewId)}/reports`, body)
  return data
}
