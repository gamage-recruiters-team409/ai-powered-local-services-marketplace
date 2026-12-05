import { useCallback, useEffect, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { PageError, Skeleton, SkeletonTable } from '../../../shared/components/feedback'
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
  const historyPeriod = params.get('historyPeriod') || ''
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
      const req = historyPeriod
        ? { range, category, search, page, size, historyPeriod }
        : { range, category, search, page, size }
      getProviderAnalytics(req, signal)
        .then((data) => setResult({ loading: false, data, error: null }))
        .catch((err) => {
          if (!isRequestCancelled(err)) {
            const msg = err?.response?.data?.message || err?.message || 'Failed to load provider analytics.'
            setResult({ loading: false, data: null, error: msg })
          }
        })
    },
    [range, category, search, page, size, historyPeriod],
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
            <option value="today">Today</option>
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

        {result.loading && !d && !result.error && (
          <div aria-busy="true" aria-label="Loading provider analytics">
            <div className={styles.statCardsGrid}>
              {Array.from({ length: 4 }, (_, i) => (
                <div key={i} className={styles.statCard} style={{ gap: 12 }}>
                  <Skeleton width="45%" height={14} />
                  <Skeleton width="50%" height={28} />
                  <Skeleton width="72%" height={12} />
                </div>
              ))}
            </div>
            <div className={styles.equalColGrid} style={{ marginTop: 20 }}>
              <div className={styles.panelCard}>
                <Skeleton width="50%" height={18} />
                <div style={{ marginTop: 14 }}>
                  <Skeleton variant="rect" height={160} />
                </div>
              </div>
              <div className={styles.panelCard}>
                <Skeleton width="50%" height={18} />
                <div style={{ marginTop: 14 }}>
                  <Skeleton variant="rect" height={160} />
                </div>
              </div>
            </div>
            <div className={styles.panelCard} style={{ marginTop: 20 }}>
              <SkeletonTable rows={5} columns={6} />
            </div>
          </div>
        )}

        {d && (
        <>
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
              <span style={{ fontSize: '0.75rem', color: '#64748b', fontWeight: 500, whiteSpace: 'nowrap' }}>
                {range === 'today' ? 'Today' : range === '7d' ? 'Last 7 Days' : range === '90d' ? 'Last 90 Days' : 'Last 30 Days'}
              </span>
            </div>

            {d?.topProvidersByBookings?.available ? (
              d.topProvidersByBookings.items?.length > 0 ? (() => {
                const items = d.topProvidersByBookings.items
                const maxBookings = Math.max(...items.map((i) => i.bookings || 0), 1)
                return (
                  <div style={{ display: 'flex', flexDirection: 'column', gap: 16 }}>
                    {items.map((item) => {
                      const pct = Math.max(4, Math.round(((item.bookings || 0) / maxBookings) * 100))
                      return (
                        <div key={item.providerId}>
                          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: 6 }}>
                            <div>
                              <span style={{ fontWeight: 600, color: '#0f172a', fontSize: '0.875rem' }}>{item.name}</span>
                              <span style={{ color: '#64748b', fontSize: '0.75rem', marginLeft: 6 }}>({item.category})</span>
                            </div>
                            <span style={{ fontWeight: 700, color: '#0f172a', fontSize: '0.8125rem' }}>{item.bookings} bookings</span>
                          </div>
                          <div style={{ width: '100%', height: 10, background: '#dcfce7', borderRadius: 999, overflow: 'hidden' }}>
                            <div style={{ width: `${pct}%`, height: '100%', background: '#15803d', borderRadius: 999, transition: 'width 200ms ease' }} />
                          </div>
                        </div>
                      )
                    })}
                  </div>
                )
              })() : (
                <p style={{ margin: 0, color: '#64748b', fontSize: '0.875rem' }}>
                  No bookings recorded in this period yet.
                </p>
              )
            ) : (
              <UnavailablePlaceholder
                source={d?.topProvidersByBookings?.source || 'WP05'}
                reason={d?.topProvidersByBookings?.reason}
                label="Top providers unavailable"
              />
            )}
          </div>

          {/* Completion Rate (Last 6 Months / Today / Specific Month) */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div>
                <h2 className={styles.panelTitle}>
                  {historyPeriod === 'today'
                    ? 'Completion rate (today)'
                    : historyPeriod
                      ? `Completion rate (${historyPeriod})`
                      : 'Completion rate (last 6 months)'}
                </h2>
                <p className={styles.panelSubtitle}>Tracking fulfillment consistency against regional SLAs</p>
              </div>
              <select
                className={styles.filterInput}
                value={historyPeriod}
                onChange={(e) => updateParams({ historyPeriod: e.target.value })}
                aria-label="Completion rate period"
              >
                <option value="">Last 6 months</option>
                <option value="today">Today</option>
                {Array.from({ length: 6 }).map((_, idx) => {
                  const dt = new Date()
                  dt.setMonth(dt.getMonth() - idx)
                  const ym = `${dt.getFullYear()}-${String(dt.getMonth() + 1).padStart(2, '0')}`
                  return (
                    <option key={ym} value={ym}>
                      {ym}
                    </option>
                  )
                })}
              </select>
            </div>

            {d?.completionRateHistory?.available ? (() => {
              const pts = d.completionRateHistory.points || []
              const benchmark = d.completionRateHistory.benchmarkPct ?? 92.0
              const W = 460
              const H = 190
              const padL = 40
              const padR = 46
              const padT = 24
              const padB = 28
              const plotW = W - padL - padR
              const plotH = H - padT - padB
              const yFor = (val) => padT + plotH - (Math.max(0, Math.min(100, val)) / 100) * plotH
              const xFor = (idx) => (pts.length <= 1 ? padL + plotW / 2 : padL + (idx / (pts.length - 1)) * plotW)
              const validPts = pts
                .map((p, idx) => ({ ...p, idx, x: xFor(idx), y: p.actualPct != null ? yFor(p.actualPct) : null }))
                .filter((p) => p.y != null)
              const linePath = validPts
                .map((p, i) => `${i === 0 ? 'M' : 'L'} ${p.x.toFixed(1)} ${p.y.toFixed(1)}`)
                .join(' ')
              const areaPath = validPts.length >= 2
                ? `${linePath} L ${validPts[validPts.length - 1].x.toFixed(1)} ${(padT + plotH).toFixed(1)} L ${validPts[0].x.toFixed(1)} ${(padT + plotH).toFixed(1)} Z`
                : ''
              const benchY = yFor(benchmark)
              const yTicks = [0, 25, 50, 75, 100]
              const formatLabel = (m) => {
                if (!m || !/^\d{4}-\d{2}$/.test(m)) return m
                const [y, mo] = m.split('-')
                const names = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec']
                return names[parseInt(mo, 10) - 1] || m
              }

              return (
                <div>
                  <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 16, fontSize: '0.75rem', color: '#475569', marginBottom: 4 }}>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
                      <span style={{ width: 8, height: 8, borderRadius: '50%', background: '#15803d', display: 'inline-block' }} />
                      <strong>Actual</strong>
                    </span>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5, color: '#64748b' }}>
                      <span style={{ width: 14, borderTop: '1.5px dashed #94a3b8', display: 'inline-block' }} />
                      Benchmark ({benchmark}%)
                    </span>
                  </div>
                  <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto', display: 'block' }} role="img" aria-label="Completion rate chart">
                    <defs>
                      <linearGradient id="compRateAreaGrad" x1="0" y1="0" x2="0" y2="1">
                        <stop offset="0%" stopColor="#15803d" stopOpacity="0.18" />
                        <stop offset="100%" stopColor="#15803d" stopOpacity="0.0" />
                      </linearGradient>
                    </defs>
                    {yTicks.map((tick) => {
                      const ty = yFor(tick)
                      return (
                        <g key={tick}>
                          <line x1={padL} y1={ty} x2={W - padR} y2={ty} stroke="#f1f5f9" strokeWidth="1" />
                          <text x={padL - 8} y={ty + 3} textAnchor="end" fontSize="9.5" fill="#94a3b8">{tick}%</text>
                        </g>
                      )
                    })}
                    <line x1={padL} y1={benchY} x2={W - padR} y2={benchY} stroke="#94a3b8" strokeWidth="1.2" strokeDasharray="3 3" />
                    <text x={W - padR + 4} y={benchY + 3} fontSize="9" fill="#64748b">{benchmark}% SLA</text>

                    {areaPath && <path d={areaPath} fill="url(#compRateAreaGrad)" />}
                    {linePath && <path d={linePath} fill="none" stroke="#15803d" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" />}

                    {pts.map((p, idx) => {
                      const px = xFor(idx)
                      const hasVal = p.actualPct != null
                      const py = hasVal ? yFor(p.actualPct) : null
                      const isLast = idx === pts.length - 1
                      return (
                        <g key={p.month || idx}>
                          {hasVal && (
                            <>
                              <circle cx={px} cy={py} r={isLast ? 4 : 3.5} fill={isLast ? '#15803d' : '#ffffff'} stroke="#15803d" strokeWidth="2" />
                              <text x={px} y={py - 8} textAnchor="middle" fontSize="9.5" fontWeight="700" fill={isLast ? '#15803d' : '#0f172a'}>
                                {p.actualPct}%
                              </text>
                            </>
                          )}
                          <text x={px} y={H - 8} textAnchor="middle" fontSize="10" fontWeight={isLast ? '700' : '500'} fill={isLast ? '#15803d' : '#64748b'}>
                            {formatLabel(p.month)}
                          </text>
                        </g>
                      )
                    })}
                  </svg>
                </div>
              )
            })() : (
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
        </>
        )}
      </div>
    </AdminPage>
  )
}
