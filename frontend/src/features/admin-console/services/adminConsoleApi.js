import axios from 'axios'
import { shouldAttachToken } from '../../disputes-admin/services/apiTokenGuard'
import { getAccessToken } from '../../disputes-admin/services/authBridge'

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL

const adminHttp = axios.create({ baseURL: API_BASE_URL, timeout: 15000 })

adminHttp.interceptors.request.use((config) => {
  if (!API_BASE_URL) {
    throw new Error('VITE_API_BASE_URL is not configured')
  }
  const token = getAccessToken()
  if (token && shouldAttachToken(config.url, config.baseURL, API_BASE_URL)) {
    config.headers.Authorization = `Bearer ${token}`
  }
  return config
})

/**
 * GET /api/v1/admin/dashboard?range=30d
 */
export async function getAdminDashboard(range = '30d', signal) {
  const { data } = await adminHttp.get('/admin/dashboard', {
    params: { range },
    signal,
  })
  return data
}

/**
 * GET /api/v1/admin/audit-logs?actorId=&targetUserId=&action=&search=&from=&to=&page=0&size=20&format=json|csv
 */
export async function getAdminAuditLogs(
  { actorId, targetUserId, action, search, from, to, page = 0, size = 20 } = {},
  signal,
) {
  const params = Object.fromEntries(
    Object.entries({ actorId, targetUserId, action, search, from, to, page, size }).filter(
      ([, v]) => v !== undefined && v !== null && v !== '',
    ),
  )
  const { data } = await adminHttp.get('/admin/audit-logs', {
    params,
    signal,
  })
  return data
}

/**
 * GET /api/v1/admin/audit-logs/export or ?format=csv
 */
export async function exportAdminAuditLogsCsv(
  { actorId, targetUserId, action, search, from, to } = {},
  signal,
) {
  const params = Object.fromEntries(
    Object.entries({ actorId, targetUserId, action, search, from, to, format: 'csv' }).filter(
      ([, v]) => v !== undefined && v !== null && v !== '',
    ),
  )
  const response = await adminHttp.get('/admin/audit-logs/export', {
    params,
    responseType: 'blob',
    signal,
  })
  return response
}

/**
 * GET /api/v1/admin/provider-analytics?range=30d&category=&search=&page=0&size=20
 */
export async function getProviderAnalytics(
  { range = '30d', category, search, page = 0, size = 20, historyPeriod } = {},
  signal,
) {
  const params = Object.fromEntries(
    Object.entries({ range, category, search, page, size, historyPeriod }).filter(
      ([, v]) => v !== undefined && v !== null && v !== '',
    ),
  )
  const { data } = await adminHttp.get('/admin/provider-analytics', {
    params,
    signal,
  })
  return data
}

/**
 * GET /api/v1/admin/provider-analytics/export
 */
export async function exportProviderAnalyticsCsv(
  { range = '30d', category, search } = {},
  signal,
) {
  const params = Object.fromEntries(
    Object.entries({ range, category, search, format: 'csv' }).filter(
      ([, v]) => v !== undefined && v !== null && v !== '',
    ),
  )
  const response = await adminHttp.get('/admin/provider-analytics/export', {
    params,
    responseType: 'blob',
    signal,
  })
  return response
}

/**
 * GET /api/v1/admin/reports/{type}?from=&to=&region=&aggregation=&page=0&size=20&format=json|csv|pdf
 */
export async function getAdminReport(
  type,
  { from, to, region, aggregation, page = 0, size = 20, format = 'json' } = {},
  signal,
) {
  const params = Object.fromEntries(
    Object.entries({ from, to, region, aggregation, page, size, format }).filter(
      ([, v]) => v !== undefined && v !== null && v !== '',
    ),
  )

  if (format === 'csv' || format === 'pdf') {
    const response = await adminHttp.get(`/admin/reports/${encodeURIComponent(type)}`, {
      params,
      responseType: 'blob',
      signal,
    })
    return response
  }

  const { data } = await adminHttp.get(`/admin/reports/${encodeURIComponent(type)}`, {
    params,
    signal,
  })
  return data
}

export function isRequestCancelled(err) {
  return (
    axios.isCancel(err) ||
    err?.name === 'CanceledError' ||
    err?.code === 'ERR_CANCELED' ||
    err?.message === 'canceled'
  )
}
