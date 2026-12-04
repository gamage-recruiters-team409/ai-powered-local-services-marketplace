import { useCallback, useEffect, useRef, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { PageError } from '../../../shared/components/feedback'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { getAdminReport, isRequestCancelled } from '../services/adminConsoleApi'
import { UnavailablePlaceholder } from '../components/UnavailablePlaceholder'
import styles from '../adminConsole.module.css'

const DOSSIERS = [
  {
    type: 'category-performance',
    title: 'Category performance',
    desc: 'Revenue, booking volume, and demand density across all categories.',
    source: 'WP03 / WP07',
    icon: 'grid',
  },
  {
    type: 'provider-performance',
    title: 'Provider performance',
    desc: 'SLA compliance, cancellation rates, rating shifts, and completion.',
    source: 'WP05 / WP08',
    icon: 'users',
  },
  {
    type: 'dispute',
    title: 'Dispute',
    desc: 'Dispute causes, resolution velocity, refund volumes, and appeals.',
    source: 'REAL (Dispute & Ops Data)',
    icon: 'alertCircle',
  },
  {
    type: 'moderation',
    title: 'Moderation',
    desc: 'Reported content queues, AI filter precision, and offensive user flags.',
    source: 'WP06 / WP08',
    icon: 'shield',
  },
  {
    type: 'search-and-ai',
    title: 'Search and AI',
    desc: 'Query intent, zero-result terms, AI recommendations, and client-reported match clicks.',
    source: 'WP04',
    icon: 'search',
  },
]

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

        {/* Filter Controls Bar */}
        <div className={styles.filterBar}>
          <div className={styles.filterGroup}>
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

            <select
              className={styles.filterInput}
              value={region}
              onChange={(e) => updateParams({ region: e.target.value, page: 0 })}
              aria-label="Service Region"
              disabled
              title="Region filtering — coming soon"
            >
              <option value="">All Regions (National)</option>
              <option value="Western">Western Province</option>
              <option value="Central">Central Province</option>
              <option value="Southern">Southern Province</option>
            </select>

            <select
              className={styles.filterInput}
              value={aggregation}
              onChange={(e) => updateParams({ aggregation: e.target.value, page: 0 })}
              aria-label="Aggregation"
              disabled
              title="Aggregation grouping — coming soon"
            >
              <option value="daily">Daily breakdown</option>
              <option value="weekly">Weekly summary</option>
              <option value="monthly">Monthly rollup</option>
            </select>
          </div>

          <button
            type="button"
            className={`${styles.btn} ${styles.btnPrimary}`}
            onClick={() => setReloadKey((k) => k + 1)}
          >
            <Icon name="refresh" size={16} /> Generate
          </button>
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
            <div style={{ padding: '40px 0', textAlign: 'center', color: '#64748b', fontSize: '0.875rem' }}>
              Loading report...
            </div>
          ) : isAvailable ? (
            <div>
              {/* Header metric summary tiles */}
              <div
                style={{
                  display: 'grid',
                  gridTemplateColumns: 'repeat(auto-fit, minmax(180px, 1fr))',
                  gap: 16,
                  padding: '16px 0',
                  borderBottom: '1px solid #f1f5f9',
                  marginBottom: 20,
                }}
              >
                {Object.entries(summary).map(([k, v]) => (
                  <div key={k}>
                    <div style={{ fontSize: '0.6875rem', fontWeight: 600, color: '#64748b', textTransform: 'uppercase' }}>
                      {k.replace(/([A-Z])/g, ' $1')}
                    </div>
                    <div style={{ fontSize: '1.5rem', fontWeight: 700, color: '#0f172a', marginTop: 2 }}>
                      {typeof v === 'number' ? v.toLocaleString() : String(v)}
                    </div>
                  </div>
                ))}
              </div>

              {type === 'search-and-ai' && (
                <p style={{ margin: '-8px 0 16px', color: '#64748b', fontSize: '0.75rem' }}>
                  AI match clicks are client-reported best-effort events. Conversion is clicks
                  divided by AI recommendations shown, not a verified booking conversion.
                </p>
              )}

              {/* Data Table */}
              <div className={styles.tableContainer}>
                <table className={styles.table}>
                  <thead>
                    <tr>
                      {rows.length > 0 &&
                        Object.keys(rows[0]).map((col) => (
                          <th key={col}>{col.replace(/([A-Z])/g, ' $1')}</th>
                        ))}
                    </tr>
                  </thead>
                  <tbody>
                    {rows.map((row, idx) => (
                      <tr key={idx}>
                        {Object.values(row).map((val, cellIdx) => (
                          <td key={cellIdx}>
                            {typeof val === 'number' ? val.toLocaleString() : String(val ?? '—')}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>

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
