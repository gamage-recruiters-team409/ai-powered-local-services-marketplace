import { useCallback, useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { PageError, SkeletonTable } from '../../../shared/components/feedback'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { exportAdminAuditLogsCsv, getAdminAuditLogs, isRequestCancelled } from '../services/adminConsoleApi'
import styles from '../adminConsole.module.css'

const ACTION_OPTIONS = [
  { value: '', label: 'All Action Types' },
  { value: 'ADMIN_ACCOUNT_CREATED', label: 'Admin Account Created' },
  { value: 'ADMIN_STATUS_CHANGED', label: 'Admin Status Changed' },
  { value: 'PLATFORM_SETTINGS_UPDATED', label: 'Platform Settings Updated' },
  { value: 'DISPUTE_RESOLVED', label: 'Dispute Resolved' },
  { value: 'PROVIDER_VERIFIED', label: 'Provider Verified' },
  { value: 'USER_SUSPENDED', label: 'User Suspended' },
  { value: 'PENALTY_APPLIED', label: 'Penalty Applied' },
  { value: 'REPORT_CONTENT_HIDDEN', label: 'Report Content Hidden' },
  { value: 'APPEAL_UPHELD', label: 'Appeal Upheld' },
]

function formatTime(iso) {
  if (!iso) return '—'
  const date = new Date(iso)
  if (Number.isNaN(date.getTime())) return '—'
  try {
    return new Intl.DateTimeFormat('en-US', {
      timeZone: 'Asia/Colombo',
      month: 'short',
      day: 'numeric',
      hour: '2-digit',
      minute: '2-digit',
      second: '2-digit',
      hour12: false,
    }).format(date)
  } catch {
    return date.toLocaleString('en-US')
  }
}

function getActionLabel(action) {
  if (!action) return 'Action'
  switch (action) {
    case 'ADMIN_ACCOUNT_CREATED': return 'Admin Created'
    case 'ADMIN_STATUS_CHANGED': return 'Status Changed'
    case 'PLATFORM_SETTINGS_UPDATED': return 'Platform Settings Updated'
    case 'DISPUTE_RESOLVED': return 'Dispute Resolved'
    case 'PROVIDER_VERIFIED': return 'Provider Verified'
    case 'USER_SUSPENDED': return 'User Suspended'
    case 'PENALTY_APPLIED': return 'Penalty Applied'
    case 'REPORT_CONTENT_HIDDEN': return 'Report Content Hidden'
    case 'APPEAL_UPHELD': return 'Appeal Upheld'
    default:
      return action
        .replace(/_/g, ' ')
        .toLowerCase()
        .replace(/\b\w/g, (c) => c.toUpperCase())
  }
}

function formatRoleLabel(role) {
  if (!role) return 'Admin'
  switch (role) {
    case 'SUPER_ADMIN': return 'Super Admin'
    case 'ADMIN': return 'Admin'
    case 'SUPPORT_ADMIN': return 'Support Admin'
    case 'MODERATOR': return 'Moderator'
    case 'FINANCE_ADMIN': return 'Finance Admin'
    case 'CUSTOMER': return 'Customer'
    case 'PROVIDER': return 'Provider'
    default: return role
  }
}

function getInitials(name) {
  if (!name) return 'AD'
  const parts = name.trim().split(/\s+/)
  if (parts.length === 1) return parts[0].slice(0, 2).toUpperCase()
  return (parts[0][0] + parts[parts.length - 1][0]).toUpperCase()
}

function getRoleChipClass(role) {
  switch (role) {
    case 'SUPER_ADMIN':
    case 'Super Admin':
      return styles.avatarBlue
    case 'ADMIN':
    case 'Admin':
      return styles.avatarGreen
    default:
      return styles.avatar
  }
}

export default function AdminAuditLogPage() {
  const [params, setParams] = useSearchParams()

  const search = params.get('search') || ''
  const actorId = params.get('actorId') || ''
  const action = params.get('action') || ''
  const from = params.get('from') || ''
  const to = params.get('to') || ''
  const page = parseInt(params.get('page') || '0', 10)
  const size = 20

  const [prevSearch, setPrevSearch] = useState(search)
  const [searchInput, setSearchInput] = useState(search)
  const [result, setResult] = useState({ loading: true, data: null, error: null })
  const [reloadKey, setReloadKey] = useState(0)
  const [exporting, setExporting] = useState(false)

  if (prevSearch !== search) {
    setPrevSearch(search)
    setSearchInput(search)
  }

  const updateParams = useCallback(
    (updates) => {
      setParams((prev) => {
        const next = new URLSearchParams(prev)
        Object.entries(updates).forEach(([k, v]) => {
          if (v === null || v === undefined || v === '') next.delete(k)
          else next.set(k, String(v))
        })
        return next
      })
    },
    [setParams],
  )

  const loadData = useCallback(
    (signal) => {
      getAdminAuditLogs({ actorId, action, search, from, to, page, size }, signal)
        .then((data) => setResult({ loading: false, data, error: null }))
        .catch((err) => {
          if (!isRequestCancelled(err)) {
            const msg = err?.response?.data?.message || err?.message || 'Failed to load audit logs.'
            setResult({ loading: false, data: null, error: msg })
          }
        })
    },
    [actorId, action, search, from, to, page, size],
  )

  useEffect(() => {
    const controller = new AbortController()
    loadData(controller.signal)
    return () => controller.abort()
  }, [loadData, reloadKey])

  // Window focus auto-refresh
  useEffect(() => {
    const onFocus = () => {
      const controller = new AbortController()
      loadData(controller.signal)
    }
    window.addEventListener('focus', onFocus)
    return () => window.removeEventListener('focus', onFocus)
  }, [loadData])

  // Debounced search
  useEffect(() => {
    const timer = setTimeout(() => {
      if (searchInput !== search) {
        updateParams({ search: searchInput.trim(), page: 0 })
      }
    }, 400)
    return () => clearTimeout(timer)
  }, [searchInput, search, updateParams])

  const handleResetFilters = () => {
    setSearchInput('')
    setParams(new URLSearchParams())
  }

  const handleExportCsv = async () => {
    try {
      setExporting(true)
      const res = await exportAdminAuditLogsCsv({ actorId, action, search, from, to })
      const blob = new Blob([res.data], { type: 'text/csv;charset=utf-8;' })
      const url = window.URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.setAttribute('download', `audit-log-${new Date().toISOString().slice(0, 10)}.csv`)
      document.body.appendChild(link)
      link.click()
      link.remove()
      window.URL.revokeObjectURL(url)
    } catch {
      // Ignore or let user retry
    } finally {
      setExporting(false)
    }
  }

  const logs = useMemo(() => result.data?.content || [], [result.data])
  const totalElements = result.data?.totalElements ?? 0
  const totalPages = result.data?.totalPages ?? 1

  return (
    <AdminPage
      title={
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <span>Audit log</span>
          <span className={styles.liveBadge}>
            <span className={styles.liveDot} />
            LIVE INGESTION ACTIVE
          </span>
        </div>
      }
      subtitle="Immutable system record of administrative actions, role adjustments, and enforcement decisions."
      breadcrumbs={[{ label: 'Insights' }, { label: 'Audit log' }]}
      actions={
        <button
          type="button"
          className={`${styles.btn} ${styles.btnSuccess}`}
          onClick={handleExportCsv}
          disabled={exporting}
        >
          <Icon name="fileText" size={16} />
          {exporting ? 'Exporting...' : 'Export Log (CSV)'}
        </button>
      }
      plain
    >
      <div className={styles.container}>
        {result.error && (
          <PageError error={result.error} onRetry={() => setReloadKey((k) => k + 1)} />
        )}

        {/* Filter Controls Bar */}
        <div className={styles.filterBar}>
          <div className={styles.filterGroup}>
            <div className={styles.searchBox}>
              <span className={styles.searchIcon}>
                <Icon name="search" size={16} />
              </span>
              <input
                type="text"
                placeholder="Search target ID, details, or admin..."
                className={styles.searchInput}
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                aria-label="Search audit log"
              />
            </div>

            <select
              className={styles.filterInput}
              value={action}
              onChange={(e) => updateParams({ action: e.target.value, page: 0 })}
              aria-label="Filter by action type"
            >
              {ACTION_OPTIONS.map((opt) => (
                <option key={opt.value} value={opt.value}>
                  {opt.label}
                </option>
              ))}
            </select>

            <input
              type="date"
              className={styles.filterInput}
              value={from}
              onChange={(e) => updateParams({ from: e.target.value, page: 0 })}
              aria-label="From date"
            />

            <input
              type="date"
              className={styles.filterInput}
              value={to}
              onChange={(e) => updateParams({ to: e.target.value, page: 0 })}
              aria-label="To date"
            />
          </div>

          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
            {(search || action || from || to || actorId) && (
              <button
                type="button"
                className={`${styles.btn} ${styles.btnOutline}`}
                onClick={handleResetFilters}
              >
                Reset filters
              </button>
            )}
            <button
              type="button"
              className={`${styles.btn} ${styles.btnOutline}`}
              onClick={() => setReloadKey((k) => k + 1)}
              title="Refresh logs"
            >
              <Icon name="refresh" size={16} />
            </button>
          </div>
        </div>

        {/* Audit Log Table */}
        <div className={styles.panelCard}>
          {result.loading && logs.length === 0 ? (
            <SkeletonTable rows={8} columns={6} />
          ) : (
          <div className={styles.tableContainer}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th>TIME (Asia/Colombo)</th>
                  <th>ADMIN</th>
                  <th>ROLE</th>
                  <th>ACTION</th>
                  <th>TARGET</th>
                  <th>DETAILS</th>
                </tr>
              </thead>
              <tbody>
                {logs.length > 0 ? (
                  logs.map((row) => (
                    <tr key={row.id}>
                      <td style={{ fontWeight: 600, color: '#0f172a', whiteSpace: 'nowrap' }}>
                        {formatTime(row.createdAt)}
                      </td>
                      <td>
                        <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                          <span className={`${styles.avatar} ${getRoleChipClass(row.actorRole)}`}>
                            {getInitials(row.actorName || row.actorId)}
                          </span>
                          <span style={{ fontWeight: 600 }} title={row.actorId}>
                            {row.actorName ||
                              (/^[0-9a-f]{24}$/i.test(row.actorId || '') ? `${row.actorId.slice(0, 8)}...` : row.actorId) ||
                              'Admin'}
                          </span>
                        </div>
                      </td>
                      <td>
                        <span className={styles.chip} style={{ background: '#f1f5f9', color: '#475569' }}>
                          {formatRoleLabel(row.actorRole)}
                        </span>
                      </td>
                      <td>
                        <span style={{ fontWeight: 600, color: '#0f172a' }}>
                          {getActionLabel(row.action)}
                        </span>
                      </td>
                      <td style={{ fontWeight: 500, color: '#0f766e' }} title={row.targetUserId || undefined}>
                        {row.targetUserId && row.targetUserId.startsWith('setting:')
                          ? `CFG-${row.targetUserId.slice('setting:'.length).toUpperCase()}`
                          : row.targetName
                            ? row.targetName
                            : row.targetUserId || row.entityType || '—'}
                      </td>
                      <td style={{ color: '#475569', maxWidth: 360 }}>
                        {row.reason ||
                          (row.fromStatus || row.toStatus
                            ? `${row.fromStatus || 'None'} → ${row.toStatus || 'None'}`
                            : '—')}
                      </td>
                    </tr>
                  ))
                ) : (
                  <tr>
                    <td colSpan={6} style={{ textAlign: 'center', padding: '36px 0', color: '#94a3b8' }}>
                      No audit records found.
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>
          )}

          {/* Pagination */}
          <div className={styles.paginationBar}>
            <span className={styles.paginationInfo}>
              Showing {logs.length > 0 ? page * size + 1 : 0} to{' '}
              {Math.min((page + 1) * size, totalElements)} of {totalElements} audit records
            </span>

            {totalPages > 1 && (
              <div className={styles.paginationControls}>
                <button
                  type="button"
                  className={styles.pageBtn}
                  disabled={page === 0}
                  onClick={() => updateParams({ page: page - 1 })}
                >
                  &larr; Previous
                </button>
                {Array.from({ length: Math.min(totalPages, 5) }).map((_, i) => (
                  <button
                    key={i}
                    type="button"
                    className={`${styles.pageBtn} ${page === i ? styles.pageBtnActive : ''}`}
                    onClick={() => updateParams({ page: i })}
                  >
                    {i + 1}
                  </button>
                ))}
                <button
                  type="button"
                  className={styles.pageBtn}
                  disabled={page >= totalPages - 1}
                  onClick={() => updateParams({ page: page + 1 })}
                >
                  Next &rarr;
                </button>
              </div>
            )}
          </div>
        </div>
      </div>
    </AdminPage>
  )
}
