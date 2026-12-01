import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { PageError } from '../../../shared/components/feedback'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { exportProviderAnalyticsCsv, getProviderAnalytics, isRequestCancelled } from '../services/adminConsoleApi'
import { StatCard } from '../components/StatCard'
import { UnavailablePlaceholder } from '../components/UnavailablePlaceholder'
import styles from '../adminConsole.module.css'

export default function AdminProviderAnalyticsPage() {
  const [params, setParams] = useSearchParams()

  const range = params.get('range') || '30d'
  const category = params.get('category') || ''
  const search = params.get('search') || ''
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
      getProviderAnalytics({ range, category, search, page, size }, signal)
        .then((data) => setResult({ loading: false, data, error: null }))
        .catch((err) => {
          if (!isRequestCancelled(err)) {
            const msg = err?.response?.data?.message || err?.message || 'Failed to load provider analytics.'
            setResult({ loading: false, data: null, error: msg })
          }
        })
    },
    [range, category, search, page, size],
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

  const handleExportCsv = async () => {
    try {
      setExporting(true)
      const res = await exportProviderAnalyticsCsv({ range, category, search })
      const blob = new Blob([res.data], { type: 'text/csv;charset=utf-8;' })
      const url = window.URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.setAttribute('download', `provider-analytics-${new Date().toISOString().slice(0, 10)}.csv`)
      document.body.appendChild(link)
      link.click()
      link.remove()
      window.URL.revokeObjectURL(url)
    } catch {
      // Ignore
    } finally {
      setExporting(false)
    }
  }

  const d = result.data
  const directory = d?.providerDirectory
  const rows = directory?.rows || []
  const totalElements = directory?.totalElements ?? 0
  const totalPages = directory?.totalPages ?? 1

  return (
    <AdminPage
      title="Provider analytics"
      subtitle="Comprehensive performance metrics, fulfillment rates, and service reliability across all active providers."
      breadcrumbs={[{ label: 'Management' }, { label: 'Provider analytics' }]}
      actions={
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
          <select
            className={styles.filterInput}
            value={range}
            onChange={(e) => updateParams({ range: e.target.value, page: 0 })}
            aria-label="Date range"
          >
            <option value="7d">Last 7 Days</option>
            <option value="30d">Last 30 Days</option>
            <option value="90d">Last 90 Days</option>
          </select>

          <button
            type="button"
            className={`${styles.btn} ${styles.btnSuccess}`}
            onClick={handleExportCsv}
            disabled={exporting}
          >
            <Icon name="fileText" size={16} />
            {exporting ? 'Exporting...' : 'Export Report'}
          </button>
        </div>
      }
      plain
    >
      <div className={styles.container}>
        {result.error && (
          <PageError error={result.error} onRetry={() => setReloadKey((k) => k + 1)} />
        )}

        {/* 4 Stat Cards — strictly reflecting available flag */}
        <div className={styles.statCardsGrid}>
          <StatCard
            title="ACTIVE PROVIDERS"
            icon="users"
            metric={d?.activeProviders}
            fallbackValue="—"
            subtext="Platform provider accounts"
          />

          <StatCard
            title="AVERAGE RATING"
            icon="star"
            metric={d?.averageRating}
            fallbackValue="—"
            subtext="Blended review score"
          />

          <StatCard
            title="COMPLETION RATE"
            icon="checkCircle"
            metric={d?.completionRate}
            fallbackValue="—"
            subtext="Orders fulfilled vs scheduled"
          />

          <StatCard
            title="CANCELLATION RATE"
            icon="xCircle"
            metric={d?.cancellationRate}
            fallbackValue="—"
            subtext="Provider-initiated cancellations"
          />
        </div>

        {/* Middle row: Top providers by bookings & Completion rate 6-month */}
        <div className={styles.equalColGrid}>
          {/* Top Providers By Bookings */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div>
                <h2 className={styles.panelTitle}>Top providers by bookings</h2>
                <p className={styles.panelSubtitle}>Top 5 high-volume certified partners ranked by total completed engagements</p>
              </div>
            </div>

            {d?.topProvidersByBookings?.available ? (
              <div style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
                {d.topProvidersByBookings.items?.map((item) => (
                  <div key={item.providerId} style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div>
                      <span style={{ fontWeight: 600, color: '#0f172a' }}>{item.name}</span>
                      <span style={{ color: '#64748b', fontSize: '0.75rem', marginLeft: 6 }}>({item.category})</span>
                    </div>
                    <span style={{ fontWeight: 700, color: '#0f766e' }}>{item.bookings} bookings</span>
                  </div>
                ))}
              </div>
            ) : (
              <UnavailablePlaceholder
                source={d?.topProvidersByBookings?.source || 'WP05'}
                reason={d?.topProvidersByBookings?.reason}
                label="Top providers unavailable"
              />
            )}
          </div>

          {/* Completion Rate (Last 6 Months) */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div>
                <h2 className={styles.panelTitle}>Completion rate (last 6 months)</h2>
                <p className={styles.panelSubtitle}>Tracking fulfillment consistency against regional SLAs</p>
              </div>
            </div>

            {d?.completionRateHistory?.available ? (
              <div>
                {/* Chart or points */}
                <div style={{ fontSize: '0.875rem', color: '#64748b' }}>
                  Benchmark: {d.completionRateHistory.benchmarkPct}%
                </div>
              </div>
            ) : (
              <UnavailablePlaceholder
                source={d?.completionRateHistory?.source || 'WP05'}
                reason={d?.completionRateHistory?.reason}
                label="Completion rate history unavailable"
              />
            )}
          </div>
        </div>

        {/* Provider Performance Directory Table */}
        <div className={styles.panelCard}>
          <div className={styles.panelHeader}>
            <div>
              <h2 className={styles.panelTitle}>Provider Performance Directory</h2>
              <p className={styles.panelSubtitle}>Active supplier registry with dispute logs, quality feedback, and breach checks · <strong>Lifetime metrics</strong> (date range does not apply to directory)</p>
            </div>
          </div>

          {/* Directory Filter Bar */}
          <div className={styles.filterBar} style={{ marginBottom: 16 }}>
            <div className={styles.searchBox}>
              <span className={styles.searchIcon}>
                <Icon name="search" size={16} />
              </span>
              <input
                type="text"
                placeholder="Search provider name..."
                className={styles.searchInput}
                value={searchInput}
                onChange={(e) => setSearchInput(e.target.value)}
                aria-label="Search provider name"
              />
            </div>

            <select
              className={styles.filterInput}
              value={category}
              onChange={(e) => updateParams({ category: e.target.value, page: 0 })}
              aria-label="Filter by category"
            >
              <option value="">All Categories</option>
              <option value="Plumbing">Plumbing</option>
              <option value="Cleaning">Cleaning</option>
              <option value="Electrical">Electrical</option>
              <option value="Carpentry">Carpentry</option>
              <option value="Painting">Painting</option>
            </select>
          </div>

          <div className={styles.tableContainer}>
            <table className={styles.table}>
              <thead>
                <tr>
                  <th>PROVIDER</th>
                  <th>CATEGORY</th>
                  <th>BOOKINGS</th>
                  <th>RATING</th>
                  <th>CANCELLATION RATE</th>
                  <th>DISPUTES (MINE)</th>
                </tr>
              </thead>
              <tbody>
                {rows.length > 0 ? (
                  rows.map((row) => (
                    <tr key={row.providerId}>
                      <td>
                        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
                          <span className={`${styles.avatar} ${styles.avatarGreen}`}>
                            {row.name ? row.name.slice(0, 2).toUpperCase() : 'PR'}
                          </span>
                          <div>
                            <div style={{ fontWeight: 600, color: '#0f172a' }}>
                              {row.name}
                              {row.verified && (
                                <span style={{ marginLeft: 4, color: '#10b981', fontSize: '0.75rem' }} title="Verified">
                                  ✓
                                </span>
                              )}
                            </div>
                            <div style={{ fontSize: '0.6875rem', color: '#64748b' }}>
                              ID: {row.providerId?.slice(0, 8)}...
                            </div>
                          </div>
                        </div>
                      </td>
                      <td style={{ color: '#475569' }}>{row.category || 'Uncategorized'}</td>
                      <td>
                        {row.bookings?.available ? (
                          <span style={{ fontWeight: 600 }}>{row.bookings.value}</span>
                        ) : (
                          <span className={styles.placeholderText}>Needs {row.bookings?.source || 'WP05'}</span>
                        )}
                      </td>
                      <td>
                        {row.rating?.available ? (
                          <span style={{ fontWeight: 600, color: '#eab308' }}>
                            ★ {row.rating.average} <span style={{ color: '#94a3b8', fontWeight: 400 }}>({row.rating.reviewCount})</span>
                          </span>
                        ) : (
                          <span className={styles.placeholderText}>Needs {row.rating?.source || 'WP08'}</span>
                        )}
                      </td>
                      <td>
                        {row.cancellationRate?.available ? (
                          <span style={{ fontWeight: 600 }}>{row.cancellationRate.value}%</span>
                        ) : (
                          <span className={styles.placeholderText}>Needs {row.cancellationRate?.source || 'WP05'}</span>
                        )}
                      </td>
                      <td>
                        {row.disputes?.available ? (
                          <span style={{ fontWeight: 600, color: '#0f172a' }}>
                            • {row.disputes.total} dispute{row.disputes.total !== 1 ? 's' : ''}{' '}
                            <span style={{ color: '#64748b', fontSize: '0.75rem', fontWeight: 400 }}>
                              ({row.disputes.resolved} resolved{row.disputes.underReview > 0 ? `, ${row.disputes.underReview} under review` : ''})
                            </span>
                          </span>
                        ) : (
                          <span className={styles.placeholderText}>—</span>
                        )}
                      </td>
                    </tr>
                  ))
                ) : (
                  <tr>
                    <td colSpan={6} style={{ textAlign: 'center', padding: '36px 0', color: '#94a3b8' }}>
                      {result.loading ? 'Loading providers...' : 'No providers registered yet.'}
                    </td>
                  </tr>
                )}
              </tbody>
            </table>
          </div>

          {/* Pagination */}
          <div className={styles.paginationBar}>
            <span className={styles.paginationInfo}>
              Showing {rows.length > 0 ? page * size + 1 : 0} to{' '}
              {Math.min((page + 1) * size, totalElements)} of {totalElements} providers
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
