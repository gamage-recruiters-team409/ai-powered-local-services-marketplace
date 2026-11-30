import axios from 'axios'
import { shouldAttachToken } from '../../disputes-admin/services/apiTokenGuard'
import { getAccessToken } from '../../disputes-admin/services/authBridge'

const API_BASE_URL = import.meta.env.VITE_API_BASE_URL

const financeHttp = axios.create({ baseURL: API_BASE_URL, timeout: 15000 })

financeHttp.interceptors.request.use((config) => {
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
 * GET /admin/finance/dashboard?window=14|30|quarter
 */
export async function getFinanceDashboard(window = '14', signal) {
  const { data } = await financeHttp.get('/admin/finance/dashboard', {
    params: { window },
    signal,
  })
  return data
}

/**
 * GET /admin/finance/reports/{type}?from=&to=&category=&format=json|csv|pdf
 */
export async function getFinanceReport(type, { from, to, category, format = 'json' } = {}, signal) {
  const params = Object.fromEntries(
    Object.entries({ from, to, category, format }).filter(
      ([, v]) => v !== undefined && v !== null && v !== '',
    ),
  )

  if (format === 'csv') {
    const response = await financeHttp.get(`/admin/finance/reports/${encodeURIComponent(type)}`, {
      params,
      responseType: 'blob',
      signal,
    })
    return response
  }

  const { data } = await financeHttp.get(`/admin/finance/reports/${encodeURIComponent(type)}`, {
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
