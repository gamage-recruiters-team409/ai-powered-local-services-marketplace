import { useCallback, useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { PageError, Skeleton, SkeletonTable } from '../../../shared/components/feedback'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { getAdminReport, isRequestCancelled } from '../services/adminConsoleApi'
import { UnavailablePlaceholder } from '../components/UnavailablePlaceholder'
import styles from '../adminConsole.module.css'

const DOSSIERS = [
  {
    type: 'category-performance',
    title: 'Category performance',
    desc: 'Revenue, booking volume, and demand density across all categories.',
    source: 'Catalog & Payments',
    icon: 'grid',
  },
  {
    type: 'provider-performance',
    title: 'Provider performance',
    desc: 'SLA compliance, cancellation rates, rating shifts, and completion.',
    source: 'Bookings & Reviews',
    icon: 'users',
  },
  {
    type: 'dispute',
    title: 'Dispute',
    desc: 'Dispute causes, resolution velocity, refund volumes, and appeals.',
    source: 'Dispute & Ops Data',
    icon: 'alertCircle',
  },
  {
    type: 'moderation',
    title: 'Moderation',
    desc: 'Reported content queues, AI filter precision, and offensive user flags.',
    source: 'Moderation & Safety',
    icon: 'shield',
  },
  {
    type: 'search-and-ai',
    title: 'Search and AI',
    desc: 'Query intent, zero-result terms, AI recommendations, and client-reported match clicks.',
    source: 'Search & Discovery',
    icon: 'search',
  },
]

const CURRENCY_KEYS = new Set(['grossRevenue', 'netRevenue', 'refundVolume', 'capturedCommission'])
const PCT_KEYS = new Set(['zeroResultRatePct', 'aiMatchConversionPct'])
const HOURS_KEYS = new Set(['avgResolutionHours'])

function formatMetricLabel(key) {
  return key
    .replace(/([A-Z])/g, ' $1')
    .replace(/^./, (c) => c.toUpperCase())
    .trim()
}

function formatMetricValue(key, val) {
  if (val === null || val === undefined || val === '') return '—'
  if (typeof val === 'boolean') {
    if (key === 'revenueAvailable') return val ? 'Connected' : 'Unavailable'
    return val ? 'Yes' : 'No'
  }
  if (typeof val === 'number') {
    if (CURRENCY_KEYS.has(key)) return `LKR ${val.toLocaleString()}`
    if (PCT_KEYS.has(key)) return `${val}%`
    if (HOURS_KEYS.has(key)) return `${val}h`
    return val.toLocaleString()
  }
  return String(val)
}

function formatCellValue(key, val) {
  if (val === null || val === undefined || val === '') return '—'
  if (typeof val === 'boolean') {
    if (key === 'active') return val ? 'Active' : 'Inactive'
    return val ? 'Yes' : 'No'
  }
  if (typeof val === 'number') {
    if (CURRENCY_KEYS.has(key)) return `LKR ${val.toLocaleString()}`
    if (PCT_KEYS.has(key)) return `${val}%`
    if (HOURS_KEYS.has(key)) return `${val}h`
    return val.toLocaleString()
  }
  return String(val)
}

export default function AdminReportsPage() {
  const [params, setParams] = useSearchParams()

  const type = params.get('type') || 'dispute'
  const from = params.get('from') || ''
  const to = params.get('to') || ''
  const region = params.get('region') || ''
  const aggregation = params.get('aggregation') || 'daily'
  const page = parseInt(params.get('page') || '0', 10)
  const size = 20

  const [reloadKey, setReloadKey] = useState(0)
  const activeSelectionKey = JSON.stringify({ type, from, to, region, aggregation, page, size, reloadKey })
  const [result, setResult] = useState({ data: null, error: null, selectionKey: null })
  const [csvError, setCsvError] = useState(null)
  const [pdfNotice, setPdfNotice] = useState(null)
  const [exportingCsv, setExportingCsv] = useState(false)
  const requestSeqRef = useRef(0)
  const focusControllerRef = useRef(null)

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

  const loadReport = useCallback(
    (signal) => {
      const requestId = ++requestSeqRef.current
      const selectionKey = activeSelectionKey
      getAdminReport(type, { from, to, region, aggregation, page, size, format: 'json' }, signal)
        .then((data) => {
          if (requestId === requestSeqRef.current) {
            setCsvError(null)
            setPdfNotice(null)
            setResult({ data, error: null, selectionKey })
          }
        })
        .catch((err) => {
          if (!isRequestCancelled(err) && requestId === requestSeqRef.current) {
            const msg = err?.response?.data?.message || err?.message || 'Failed to generate report'
            setResult({ data: null, error: msg, selectionKey })
          }
        })
    },
    [activeSelectionKey, type, from, to, region, aggregation, page, size],
  )

  useEffect(() => {
    const controller = new AbortController()
    loadReport(controller.signal)
    return () => controller.abort()
  }, [loadReport])

  // Window focus auto-refresh
  useEffect(() => {
    const onFocus = () => {
      if (focusControllerRef.current) {
        focusControllerRef.current.abort()
      }
      const controller = new AbortController()
      focusControllerRef.current = controller
      loadReport(controller.signal)
    }
    window.addEventListener('focus', onFocus)
    return () => {
      window.removeEventListener('focus', onFocus)
      if (focusControllerRef.current) {
        focusControllerRef.current.abort()
        focusControllerRef.current = null
      }
    }
  }, [loadReport])

  const handleExportCsv = async () => {
    setCsvError(null)
    setExportingCsv(true)
    try {
      const res = await getAdminReport(type, { from, to, region, aggregation, format: 'csv' })
      const blob = new Blob([res.data], { type: 'text/csv;charset=utf-8;' })
      const url = window.URL.createObjectURL(blob)
      const link = document.createElement('a')
      link.href = url
      link.setAttribute('download', `report-${type}-${new Date().toISOString().slice(0, 10)}.csv`)
      document.body.appendChild(link)
      link.click()
      link.remove()
      window.URL.revokeObjectURL(url)
    } catch (err) {
      if (err?.response?.status === 503) {
        setCsvError('Report source is not available yet. CSV export cannot be generated without real data.')
      } else {
        setCsvError(err?.response?.data?.message || err?.message || 'CSV export failed.')
      }
    } finally {
      setExportingCsv(false)
    }
  }

  const handlePrintOrPdf = () => {
    setPdfNotice('Opening browser print dialog. You can print or choose "Save as PDF" to export the current report view.')
    setTimeout(() => {
      window.print()
    }, 150)
  }

  const isLoading = result.selectionKey !== activeSelectionKey
  const report = !isLoading ? result.data : null
  const isAvailable = Boolean(report?.available)
  const rows = report?.rows || []
  const summary = report?.totals || report?.summary || {}
  const totalElements = report?.totalElements ?? 0
  const totalPages = report?.totalPages ?? 1

  return (
    <AdminPage
      title={
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <span>Reports</span>
        </div>
      }
      subtitle="Generate and export business intelligence, dispute trends, and marketplace operational reports."
      breadcrumbs={[{ label: 'Insights' }, { label: 'Reports' }]}
      plain
    >
      <div className={styles.container}>
        {result.error && (
          <PageError error={result.error} onRetry={() => setReloadKey((k) => k + 1)} />
        )}

        {csvError && (
          <div
            style={{
              padding: '12px 16px',
              borderRadius: 8,
              background: '#fee2e2',
              color: '#b91c1c',
              fontSize: '0.875rem',
            }}
          >
            {csvError}
          </div>
        )}

        {pdfNotice && (
          <div
            style={{
              padding: '12px 16px',
              borderRadius: 8,
              background: '#eff6ff',
              color: '#1d4ed8',
              fontSize: '0.875rem',
            }}
          >
            {pdfNotice}
          </div>
        )}

        {/* Report Dossier Selector */}
        <div>
          <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', marginBottom: 12 }}>
            <h2 style={{ fontSize: '1rem', fontWeight: 700, color: '#0f172a', margin: 0 }}>
              Select Report Dossier <span style={{ color: '#64748b', fontSize: '0.8125rem', fontWeight: 400 }}>5 Types</span>
            </h2>
            <span style={{ fontSize: '0.75rem', color: '#64748b' }}>
              Instant compilation & multi-format export
            </span>
          </div>

          <div className={styles.dossierGrid}>
            {DOSSIERS.map((dossier) => {
              const active = type === dossier.type
              return (
                <div
                  key={dossier.type}
                  className={`${styles.dossierCard} ${active ? styles.dossierCardActive : ''}`}
                  onClick={() => updateParams({ type: dossier.type, page: 0 })}
                  role="button"
                  tabIndex={0}
                  onKeyDown={(e) => e.key === 'Enter' && updateParams({ type: dossier.type, page: 0 })}
                >
                  {active && <span className={styles.dossierSelectedPill}>SELECTED</span>}
                  <div>
                    <div style={{ color: active ? '#0f766e' : '#64748b' }}>
                      <Icon name={dossier.icon} size={20} />
                    </div>
                    <div className={styles.dossierTitle}>{dossier.title}</div>
                    <p className={styles.dossierDesc}>{dossier.desc}</p>
                  </div>
                  <div className={styles.dossierFooter}>
                    <span>{dossier.source}</span>
                    <span>&rarr;</span>
                  </div>
                </div>
              )
            })}
          </div>
        </div>

        {/* Report Preview Panel */}
        <div className={styles.panelCard}>
          <div className={styles.panelHeader}>
            <div>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <span className={styles.statCardBadge}>ACTIVE SNAPSHOT</span>
              </div>
              <h2 className={styles.panelTitle} style={{ marginTop: 8 }}>
                Report Preview: {DOSSIERS.find((d) => d.type === type)?.title || type}
              </h2>
            </div>

            {isAvailable && (
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <button
                  type="button"
                  className={`${styles.btn} ${styles.btnOutline}`}
                  onClick={handleExportCsv}
                  disabled={exportingCsv || isLoading}
                >
                  <Icon name="fileText" size={16} />
                  {exportingCsv ? 'Exporting...' : 'Export CSV'}
                </button>

                <button
                  type="button"
                  className={`${styles.btn} ${styles.btnSuccess}`}
                  onClick={handlePrintOrPdf}
                  disabled={isLoading}
                >
                  <Icon name="reports" size={16} /> Print / Save PDF
                </button>
              </div>
            )}
          </div>

          {/* Conditional Rendering Based on loading and available flag */}
          {isLoading ? (
            <div aria-busy="true" aria-label="Loading report" style={{ padding: '12px 0' }}>
              <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))', gap: 16, marginBottom: 20 }}>
                {Array.from({ length: 4 }, (_, i) => (
                  <div key={i} style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                    <Skeleton width="55%" height={12} />
                    <Skeleton width="45%" height={24} />
                  </div>
                ))}
              </div>
              <SkeletonTable rows={6} columns={5} />
            </div>
          ) : isAvailable ? (
            <div>
              {/* Header metric summary tiles */}
              {(() => {
                const visibleSummaryEntries = Object.entries(summary).filter(([k, v]) => {
                  if (v === null || v === undefined) return false
                  if (k === 'revenueAvailable' && v === false) return false
                  return true
                })
                if (visibleSummaryEntries.length === 0) return null
                return (
                <div style={{ paddingBottom: 20, marginBottom: 20, borderBottom: '1px solid #e2e8f0' }}>
                  <div
                    style={{
                      fontSize: '0.75rem',
                      fontWeight: 700,
                      letterSpacing: '0.04em',
                      color: '#475569',
                      textTransform: 'uppercase',
                      marginBottom: 12,
                    }}
                  >
                    Summary Overview
                  </div>
                  <div
                    style={{
                      display: 'grid',
                      gridTemplateColumns: 'repeat(auto-fit, minmax(190px, 1fr))',
                      gap: 12,
                    }}
                  >
                    {visibleSummaryEntries.map(([k, v]) => {
                      const isRange = typeof v === 'string' && v.includes(' to ')
                      const formatted = formatMetricValue(k, v)
                      return (
                        <div
                          key={k}
                          style={{
                            background: '#f8fafc',
                            border: '1px solid #e2e8f0',
                            borderRadius: 10,
                            padding: '12px 14px',
                          }}
                        >
                          <div
                            style={{
                              fontSize: '0.6875rem',
                              fontWeight: 600,
                              color: '#64748b',
                              textTransform: 'uppercase',
                              letterSpacing: '0.03em',
                            }}
                          >
                            {formatMetricLabel(k)}
                          </div>
                          <div
                            style={{
                              fontSize: isRange ? '1rem' : '1.375rem',
                              fontWeight: 700,
                              color: formatted === '—' ? '#94a3b8' : '#0f172a',
                              marginTop: 6,
                              lineHeight: 1.3,
                            }}
                          >
                            {formatted}
                          </div>
                        </div>
                      )
                    })}
                  </div>
                </div>
                )
              })()}

              {type === 'search-and-ai' && (
                <p style={{ margin: '0 0 16px', color: '#64748b', fontSize: '0.75rem' }}>
                  AI match clicks are client-reported best-effort events. Conversion is clicks
                  divided by AI recommendations shown, not a verified booking conversion.
                </p>
              )}

              {/* Data Table */}
              <div
                style={{
                  display: 'flex',
                  alignItems: 'center',
                  justifyContent: 'space-between',
                  marginBottom: 12,
                }}
              >
                <div
                  style={{
                    fontSize: '0.75rem',
                    fontWeight: 700,
                    letterSpacing: '0.04em',
                    color: '#475569',
                    textTransform: 'uppercase',
                  }}
                >
                  Detailed Breakdown
                </div>
                <span style={{ fontSize: '0.75rem', color: '#64748b' }}>
                  {totalElements} {totalElements === 1 ? 'record' : 'records'}
                </span>
              </div>

              {(() => {
                const visibleCols =
                  rows.length > 0
                    ? Object.keys(rows[0]).filter((col) => {
                        if (col === 'revenueAvailable' && rows.every((r) => r[col] === false)) return false
                        if (type === 'category-performance' && rows.every((r) => r[col] === null || r[col] === undefined)) {
                          return false
                        }
                        return true
                      })
                    : []
                return (
                  <div className={styles.tableContainer}>
                    <table className={styles.table}>
                      <thead>
                        <tr>
                          {visibleCols.map((col) => (
                            <th key={col}>{formatMetricLabel(col)}</th>
                          ))}
                        </tr>
                      </thead>
                      <tbody>
                        {rows.length === 0 ? (
                          <tr>
                            <td colSpan={1} style={{ textAlign: 'center', color: '#64748b', padding: '24px 12px' }}>
                              No records found for the selected range.
                            </td>
                          </tr>
                        ) : (
                          rows.map((row, idx) => (
                            <tr key={idx}>
                              {visibleCols.map((colKey) => (
                                <td key={colKey}>{formatCellValue(colKey, row[colKey])}</td>
                              ))}
                            </tr>
                          ))
                        )}
                      </tbody>
                    </table>
                  </div>
                )
              })()}

              {/* F9: Pagination Controls */}
              {totalPages > 1 && (
                <div className={styles.paginationBar} style={{ marginTop: 16 }}>
                  <span className={styles.paginationInfo}>
                    Showing {rows.length > 0 ? page * size + 1 : 0} to{' '}
                    {Math.min((page + 1) * size, totalElements)} of {totalElements} records
                  </span>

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
                </div>
              )}
            </div>
          ) : (
            <div style={{ padding: '40px 0', textAlign: 'center' }}>
              <UnavailablePlaceholder
                source={report?.source || DOSSIERS.find((d) => d.type === type)?.source}
                reason={report?.reason}
                label={`Report "${DOSSIERS.find((d) => d.type === type)?.title}" is not available yet`}
              />
            </div>
          )}
        </div>
      </div>
    </AdminPage>
  )
}
