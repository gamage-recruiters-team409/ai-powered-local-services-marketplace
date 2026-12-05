import { useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'
import { PageError, Skeleton, SkeletonTable } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { getFinanceReport, isRequestCancelled } from '../services/financeApi'
import { downloadBlob } from '../../support-operations/utils/download'
import styles from '../financeAdmin.module.css'

const numberFormat = new Intl.NumberFormat('en-US')

function fmtCurrency(v) {
  if (v === null || v === undefined || Number.isNaN(Number(v))) return '—'
  const num = Number(v)
  if (num >= 1_000_000) {
    return `LKR ${(num / 1_000_000).toFixed(1)}M`
  }
  if (num >= 1_000) {
    return `LKR ${(num / 1_000).toFixed(0)}K`
  }
  return `LKR ${numberFormat.format(num)}`
}

const REPORT_TYPES = [
  {
    id: 'transaction',
    title: 'Transaction',
    tag: 'Ledger',
    desc: 'Detailed itemized transaction log, settlement states, and payment gateway fees.',
    footer: 'Includes platform fees & surcharges',
    icon: 'fileText',
  },
  {
    id: 'payout',
    title: 'Payout',
    tag: 'Disbursements',
    desc: 'Provider disbursement summaries, pending withdrawal queues, and bank account transfers.',
    footer: 'ACH & Instant bank rails',
    icon: 'clock',
  },
  {
    id: 'category-performance',
    title: 'Category performance',
    tag: 'Analytics',
    desc: 'Gross service volume, platform commission rate, and refund breakdown by service category.',
    footer: 'Volume, GMV & Margins',
    icon: 'barChart',
  },
]

export default function FinanceReportsPage() {
  const [searchParams, setSearchParams] = useSearchParams()

  const currentType = searchParams.get('type') || 'transaction'
  const fromDate = searchParams.get('from') || ''
  const toDate = searchParams.get('to') || ''
  const categoryFilter = searchParams.get('category') || ''
  const quickFilter = searchParams.get('quick') || ''

  const [reloadKey, setReloadKey] = useState(0)
  const [result, setResult] = useState({ key: null, data: null, error: null })
  const currentKey = `${reloadKey}-${currentType}-${fromDate}-${toDate}-${categoryFilter}`
  const loading = result.key !== currentKey
  const [exporting, setExporting] = useState(false)

  const updateParam = (key, val) => {
    setSearchParams((prev) => {
      const next = new URLSearchParams(prev)
      if (val) {
        next.set(key, val)
      } else {
        next.delete(key)
      }
      return next
    })
  }

  const handleQuickFilter = (q) => {
    const now = new Date()
    let from = ''
    let to = now.toISOString().slice(0, 10)

    if (q === 'MTD') {
      from = new Date(now.getFullYear(), now.getMonth(), 1).toISOString().slice(0, 10)
    } else if (q === 'Q1') {
      from = new Date(now.getFullYear(), 0, 1).toISOString().slice(0, 10)
      to = new Date(now.getFullYear(), 2, 31).toISOString().slice(0, 10)
    } else if (q === 'YTD') {
      from = new Date(now.getFullYear(), 0, 1).toISOString().slice(0, 10)
    }

    setSearchParams((prev) => {
      const next = new URLSearchParams(prev)
      next.set('quick', q)
      next.set('from', from)
      next.set('to', to)
      return next
    })
  }

  useEffect(() => {
    const ctrl = new AbortController()
    const fromIso = fromDate ? new Date(fromDate).toISOString() : undefined
    const toIso = toDate ? new Date(toDate + 'T23:59:59Z').toISOString() : undefined
    const effectiveCategory = currentType === 'payout' ? '' : categoryFilter
    getFinanceReport(
      currentType,
      { from: fromIso, to: toIso, category: effectiveCategory, format: 'json' },
      ctrl.signal,
    )
      .then((data) => setResult({ key: currentKey, data, error: null }))
      .catch((err) => {
        if (!isRequestCancelled(err)) {
          const msg = err?.response?.data?.message || err?.message || 'Failed to generate report'
          setResult({ key: currentKey, data: null, error: msg })
        }
      })
    return () => ctrl.abort()
  }, [currentType, fromDate, toDate, categoryFilter, currentKey])

  const reportData = loading ? null : result.data
  const error = result.error

  const handleExportCsv = async () => {
    setExporting(true)
    try {
      const fromIso = fromDate ? new Date(fromDate).toISOString() : undefined
      const toIso = toDate ? new Date(toDate + 'T23:59:59Z').toISOString() : undefined
      const effectiveCategory = currentType === 'payout' ? '' : categoryFilter
      const res = await getFinanceReport(currentType, {
        from: fromIso,
        to: toIso,
        category: effectiveCategory,
        format: 'csv',
      })
      downloadBlob(res.data, `finance-${currentType}-report.csv`)
    } catch (err) {
      alert(err?.response?.data?.message || 'Export failed: Report source unavailable')
    } finally {
      setExporting(false)
    }
  }

  const handleExportPdf = () => {
    window.print()
  }

  const breadcrumbs = useMemo(
    () => [{ label: 'Finance Admin' }, { label: 'Reports' }],
    [],
  )

  return (
    <AdminPage
      title="Reports"
      subtitle="Generate and export financial statements, payout reconciliation, and revenue analytics"
      breadcrumbs={breadcrumbs}
      plain
    >
      {error && <PageError error={error} onRetry={() => setReloadKey((k) => k + 1)} />}

      {/* 3 Selectable Report Type Cards */}
      <div className={styles.reportCardsGrid}>
        {REPORT_TYPES.map((rt) => {
          const isActive = currentType === rt.id
          return (
            <div
              key={rt.id}
              className={`${styles.reportTypeCard} ${isActive ? styles.reportTypeCardActive : ''}`}
              onClick={() => updateParam('type', rt.id)}
              role="button"
              tabIndex={0}
              onKeyDown={(e) => e.key === 'Enter' && updateParam('type', rt.id)}
            >
              <div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8, marginBottom: 12 }}>
                  <div className={styles.statCardIcon} style={{ width: 32, height: 32 }}>
                    <Icon name={rt.icon} size={18} />
                  </div>
                  <div>
                    <span style={{ fontWeight: 700, fontSize: '1rem', color: '#0f172a' }}>
                      {rt.title}{' '}
                    </span>
                    <span
                      style={{
                        background: '#f1f5f9',
                        color: '#475569',
                        fontSize: '0.6875rem',
                        padding: '2px 6px',
                        borderRadius: 4,
                        fontWeight: 600,
                      }}
                    >
                      {rt.tag}
                    </span>
                  </div>
                </div>
                <p style={{ fontSize: '0.8125rem', color: '#64748b', margin: '0 0 16px 0', lineHeight: 1.4 }}>
                  {rt.desc}
                </p>
              </div>
              <div style={{ fontSize: '0.75rem', color: '#0f766e', display: 'flex', alignItems: 'center', gap: 4 }}>
                <span>✓</span> {rt.footer}
              </div>
            </div>
          )
        })}
      </div>

      {/* Filter Bar */}
      <div className={styles.filterBar}>
        <div className={styles.filterControls}>
          <div className={styles.filterGroup}>
            <label className={styles.filterLabel}>From Date</label>
            <input
              type="date"
              className={styles.filterInput}
              value={fromDate}
              onChange={(e) => updateParam('from', e.target.value)}
            />
          </div>

          <div className={styles.filterGroup}>
            <label className={styles.filterLabel}>To Date</label>
            <input
              type="date"
              className={styles.filterInput}
              value={toDate}
              onChange={(e) => updateParam('to', e.target.value)}
            />
          </div>

          <div className={styles.filterGroup}>
            <label className={styles.filterLabel}>
              Service Category {currentType === 'payout' && <span style={{ fontSize: '11px', color: 'var(--adm-color-subtle, #64748b)' }}>(Not applicable for payouts)</span>}
            </label>
            <select
              className={styles.filterInput}
              value={currentType === 'payout' ? '' : categoryFilter}
              onChange={(e) => updateParam('category', e.target.value)}
              disabled={currentType === 'payout'}
              title={currentType === 'payout' ? 'Category filtering is not supported for payout reports' : 'Filter by service category'}
            >
              <option value="">{currentType === 'payout' ? 'N/A — All Providers' : 'All Categories'}</option>
              <option value="cleaning">Cleaning</option>
              <option value="electrical">Electrical</option>
              <option value="plumbing">Plumbing</option>
              <option value="hvac">HVAC & AC</option>
              <option value="painting">Painting</option>
              <option value="pest-control">Pest Control</option>
            </select>
          </div>
        </div>

        <div>
          <Button variant="primary" onClick={() => setReloadKey((k) => k + 1)} disabled={loading}>
            <Icon name="refresh" size={16} /> {loading ? 'Generating...' : 'Generate report'}
          </Button>
        </div>
      </div>

      {/* Report Preview */}
      <div className={styles.tableCard}>
        <div className={styles.chartHeader}>
          <div>
            <h2 className={styles.chartTitle}>
              Report Preview: {REPORT_TYPES.find((r) => r.id === currentType)?.title}
            </h2>
            <p className={styles.chartSubtitle}>
              Summary of platform earnings, settlement records, and performance for the selected period
            </p>
          </div>

          {/* Header metrics: Gross GMV, Commission, Refund Rate */}
          <div style={{ display: 'flex', gap: 16 }}>
            {reportData?.headerMetrics?.grossGmv?.available && (
              <div style={{ textAlign: 'right' }}>
                <div style={{ fontSize: '0.6875rem', color: '#64748b', textTransform: 'uppercase' }}>
                  Gross GMV
                </div>
                <div style={{ fontWeight: 700, color: '#0f172a' }}>
                  {fmtCurrency(reportData.headerMetrics.grossGmv.value)}
                </div>
              </div>
            )}
            {reportData?.headerMetrics?.commission?.available && (
              <div style={{ textAlign: 'right' }}>
                <div style={{ fontSize: '0.6875rem', color: '#64748b', textTransform: 'uppercase' }}>
                  Commission
                </div>
                <div style={{ fontWeight: 700, color: '#0f172a' }}>
                  {fmtCurrency(reportData.headerMetrics.commission.value)}
                </div>
              </div>
            )}
            {reportData?.headerMetrics?.refundRate?.available && (
              <div style={{ textAlign: 'right' }}>
                <div style={{ fontSize: '0.6875rem', color: '#64748b', textTransform: 'uppercase' }}>
                  Refund Rate
                </div>
                <div style={{ fontWeight: 700, color: '#0f172a' }}>
                  {reportData.headerMetrics.refundRate.value}%
                </div>
              </div>
            )}
          </div>
        </div>

        {/* Content area: Loading Skeleton, Table, or Unavailable Placeholder */}
        {loading ? (
          <div aria-busy="true" aria-label="Loading finance report" style={{ padding: '12px 0' }}>
            <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: 16, marginBottom: 20 }}>
              {Array.from({ length: 3 }, (_, i) => (
                <div key={i} style={{ display: 'flex', flexDirection: 'column', gap: 8 }}>
                  <Skeleton width="50%" height={12} />
                  <Skeleton width="45%" height={24} />
                </div>
              ))}
            </div>
            <SkeletonTable rows={6} columns={5} />
          </div>
        ) : reportData?.available ? (
          <div>
            {reportData.rows && reportData.rows.length > 0 ? (
              <div style={{ overflowX: 'auto', marginBottom: 20 }}>
                <table style={{ width: '100%', borderCollapse: 'collapse', textAlign: 'left' }}>
                  <thead>
                    <tr style={{ borderBottom: '1px solid #e2e8f0', color: '#64748b', fontSize: '0.75rem', textTransform: 'uppercase' }}>
                      {Object.keys(reportData.rows[0]).map((key) => (
                        <th key={key} style={{ padding: '12px 16px' }}>
                          {key}
                        </th>
                      ))}
                    </tr>
                  </thead>
                  <tbody>
                    {reportData.rows.map((row, idx) => (
                      <tr key={idx} style={{ borderBottom: '1px solid #f1f5f9', fontSize: '0.875rem' }}>
                        {Object.values(row).map((val, cellIdx) => (
                          <td key={cellIdx} style={{ padding: '12px 16px' }}>
                            {String(val ?? '—')}
                          </td>
                        ))}
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            ) : (
              <div className={styles.chartEmptyState}>
                <p>No records found for the selected date range and filter criteria.</p>
              </div>
            )}
          </div>
        ) : (
          <div className={styles.chartEmptyState} style={{ padding: '48px 16px' }}>
            <Icon name="reports" size={40} style={{ color: '#94a3b8', marginBottom: 12 }} />
            <h3 style={{ fontSize: '1rem', color: '#1e293b', marginBottom: 6 }}>
              Report Source Unavailable
            </h3>
            <p style={{ color: '#64748b', maxWidth: 440, margin: '0 auto', fontSize: '0.875rem' }}>
              Connects once finance data is available ({reportData?.source || 'WP07 reporting dependency'})
            </p>
          </div>
        )}

        {/* Footer actions: Export CSV + Export PDF */}
        <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 12, paddingTop: 16, borderTop: '1px solid #e2e8f0' }}>
          <Button
            variant="secondary"
            onClick={handleExportCsv}
            disabled={exporting || !reportData?.available}
          >
            <Icon name="fileText" size={16} /> Export CSV
          </Button>
          <Button
            variant="secondary"
            onClick={handleExportPdf}
            disabled={!reportData?.available}
          >
            <Icon name="reports" size={16} /> Export PDF
          </Button>
        </div>
      </div>
    </AdminPage>
  )
}
