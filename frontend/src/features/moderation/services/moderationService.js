import axios from 'axios'

import { shouldAttachToken } from '../../disputes-admin/services/apiTokenGuard'
import { getAccessToken } from '../../disputes-admin/services/authBridge'

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL

/**
 * Moderation console HTTP client (WP09, FR-ADM-005). Same rules as the other admin clients: the token is read through
 * the auth bridge and attached only when the request goes to the API origin. Wired to /api/v1/admin/moderation.
 */
const modHttp = axios.create({ baseURL: API_BASE_URL, timeout: 15000 })

modHttp.interceptors.request.use((config) => {
  if (!API_BASE_URL) {
    throw new Error('VITE_API_BASE_URL is not configured')
  }
  const token = getAccessToken()
  if (token && shouldAttachToken(config.url, config.baseURL, API_BASE_URL)) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

const BASE = '/admin/moderation'

/** Drops empty filters so the request URL stays clean. */
function cleanParams(params) {
  return Object.fromEntries(
    Object.entries(params).filter(([, value]) => value !== undefined && value !== null && value !== ''),
  )
}

/** GET /admin/moderation/dashboard -> real dashboard counts and distributions. */
export async function getDashboard(signal) {
  const { data } = await modHttp.get(`${BASE}/dashboard`, { signal })
  return data
}

/** GET /admin/moderation -> ModerationPageResponse. page is 0-based. */
export async function getQueue({ status, type, minScore, search, page = 0, size } = {}, signal) {
  const { data } = await modHttp.get(BASE, {
    params: cleanParams({ status, type, minScore, search, page, size }),
    signal,
  })
  return data
}

/**
 * GET /admin/moderation/insights -> per-status ModerationInsightsResponse { status, total, perDay[], byReason[] }.
 * Same status/type/score/search filters as the queue, so the charts mirror the table for the active tab.
 */
export async function getInsights({ status, type, minScore, search } = {}, signal) {
  const { data } = await modHttp.get(`${BASE}/insights`, {
    params: cleanParams({ status, type, minScore, search }),
    signal,
  })
  return data
}

/** GET /admin/moderation/{id} -> ModerationCaseDetailResponse. */
export async function getCase(id, signal) {
  const { data } = await modHttp.get(`${BASE}/${encodeURIComponent(id)}`, { signal })
  return data
}

/** PATCH /admin/moderation/{id} { action: 'HIDE' | 'REJECT', reason?, note } -> updated case detail. */
export async function decideCase(id, { action, reason, note }) {
  const { data } = await modHttp.patch(`${BASE}/${encodeURIComponent(id)}`, { action, reason, note })
  return data
}

/** Total count for one status (used for the Pending/Hidden/Rejected pill counts), via a size-1 query. */
export async function getStatusCount(status, { type, minScore, search } = {}, signal) {
  const data = await getQueue({ status, type, minScore, search, page: 0, size: 1 }, signal)
  return data?.totalElements ?? 0
}

export function exportCsv({ status, type, minScore, search } = {}) {
  return downloadCsv(`${BASE}/export.csv`, cleanParams({ status, type, minScore, search }), 'moderation-cases')
}

// ---- Shared helpers (shape-compatible with the other WP09 admin clients) ----

export function filenameFromDisposition(header) {
  if (!header) return null
  const match = /filename\*?=(?:UTF-8'')?"?([^";]+)"?/i.exec(header)
  return match ? decodeURIComponent(match[1]) : null
}

export function fallbackExportName(prefix, now = new Date()) {
  return `${prefix}-${now.toISOString().slice(0, 10)}.csv`
}

async function downloadCsv(path, params, prefix) {
  const response = await modHttp.get(path, { params, responseType: 'blob' })
  const headers = response.headers ?? {}
  const getHeader = (name) => headers[name.toLowerCase()] ?? headers[name]
  const filename = filenameFromDisposition(getHeader('content-disposition')) ?? fallbackExportName(prefix)
  const truncated = String(getHeader('x-export-truncated')).toLowerCase() === 'true'
  const rowsRaw = getHeader('x-export-rows')
  const rows = rowsRaw != null && !Number.isNaN(Number(rowsRaw)) ? Number(rowsRaw) : null
  return { blob: response.data, filename, truncated, rows }
}

export function isRequestCancelled(error) {
  return axios.isCancel(error)
}
