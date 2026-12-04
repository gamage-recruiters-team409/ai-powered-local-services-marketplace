/**
 * WP08 – Service Completion API (real backend).
 * Endpoints: /api/v1/bookings/{bookingId}/completion[...]
 * Response shape: ServiceCompletionResponse from the backend completion module.
 */
import axios from 'axios'

// Temporary: the dev token helper lives in the admin feature until a shared auth client exists (WP01).
import { getAccessToken } from '../../disputes-admin/services/authBridge'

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

const base = (bookingId) => `/bookings/${encodeURIComponent(bookingId)}/completion`

export async function getCompletion(bookingId) {
  const { data } = await http.get(base(bookingId))
  return data
}

export async function startService(bookingId) {
  const { data } = await http.post(`${base(bookingId)}/start`)
  return data
}

export async function markCompleted(bookingId, { completionNote, photoUrls }) {
  const { data } = await http.post(`${base(bookingId)}/mark-completed`, { completionNote, photoUrls })
  return data
}

export async function confirmCompletion(bookingId) {
  const { data } = await http.post(`${base(bookingId)}/confirm`)
  return data
}

/** S05 – body: { reason } (10–500 characters). Moves the booking to DISPUTED. */
export async function raiseIssue(bookingId, { reason }) {
  const { data } = await http.post(`${base(bookingId)}/raise-issue`, { reason })
  return data
}

/** S06 – body: { note } (optional, max 500). Returns { bookingId, type, bookingStatus, reportedAt }. */
export async function reportNoShow(bookingId, { note }) {
  const { data } = await http.post(`${base(bookingId)}/no-show`, note ? { note } : {})
  return data
}

/**
 * Evidence photos for Raise Issue / Report No-Show belong to the dispute (WP09).
 * The backend does not accept them yet, so the evidence picker is hidden for the real API.
 */
export const supportsEvidence = false

export async function uploadEvidence() {
  throw new Error('Evidence upload is not available yet')
}

/**
 * Completion photos (S02): POST /bookings/{bookingId}/completion/photos (multipart field "file").
 * Photos are stored privately; the response's photoRef is what mark-completed accepts in photoUrls,
 * and completions return short-lived links to show them.
 */
export const supportsCompletionPhotos = true

/**
 * Uploads one photo for the booking and returns its reference for mark-completed.
 * `uploadKey` identifies the selected file: sending the same file again with the same key returns the
 * same photo instead of a new upload (PR #89 F3/F4).
 */
export async function uploadCompletionPhoto(bookingId, file, uploadKey) {
  const form = new FormData()
  form.append('file', file)
  if (uploadKey) {
    form.append('uploadKey', uploadKey)
  }
  const { data } = await http.post(`${base(bookingId)}/photos`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
  return data.photoRef
}
