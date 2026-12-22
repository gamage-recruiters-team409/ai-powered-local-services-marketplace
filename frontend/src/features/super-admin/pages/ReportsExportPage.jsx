import { useCallback, useEffect, useMemo, useState } from 'react'
import { useSearchParams } from 'react-router-dom'

import { PageError, Skeleton, SkeletonTable } from '../../../shared/components/feedback'
import { Button, DataTable } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { getReport, exportReportCsv, isRequestCancelled } from '../services/superAdminService'
import { downloadBlob } from '../../support-operations/utils/download'
import styles from '../superAdmin.module.css'

const REPORT_OPTIONS = [
  { value: 'bookings', label: 'Bookings' },
  { value: 'disputes', label: 'Disputes' },
  { value: 'transactions', label: 'Transactions' },
  { value: 'payouts', label: 'Payouts' },
]

const numberFmt = new Intl.NumberFormat('en-US')
function fmt(v) {
  if (v === null || v === undefined) return '—'
  return numberFmt.format(Number(v))
}

function todayISO() {
  return new Date().toISOString().slice(0, 10)
}
function thirtyDaysAgoISO() {
  const d = new Date()
  d.setDate(d.getDate() - 30)
  return d.toISOString().slice(0, 10)
}

function formatShortDate(dateStr) {
  if (!dateStr) return ''
  try {
    const parts = dateStr.split('-')
    if (parts.length === 3) {
      const d = new Date(Date.UTC(Number(parts[0]), Number(parts[1]) - 1, Number(parts[2])))
      return d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' })
    }
    return dateStr
  } catch {
    return dateStr
  }
}

function formatTrendSubtitle(from, to, rows) {
  let startDate = from
  let endDate = to
  if (rows && rows.length > 0) {
    const dates = rows.map((r) => r.date).filter(Boolean).sort()
    if (dates.length > 0) {
      startDate = dates[0]
      endDate = dates[dates.length - 1]
    }
  }
  if (!startDate || !endDate) return 'Daily trend'
  try {
    const d1 = new Date(startDate)
    const d2 = new Date(endDate)
    const m1 = d1.toLocaleDateString('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' })
    const m2 = d2.toLocaleDateString('en-US', { month: 'short', day: 'numeric', timeZone: 'UTC' })
    const y2 = d2.getUTCFullYear()
    return `Daily trend (${m1} - ${m2}, ${y2})`
  } catch {
    return `Daily trend (${startDate} - ${endDate})`
  }
}

const DISPUTE_COLUMNS = [
  { key: 'date', header: 'Date' },
  { key: 'opened', header: 'Opened', render: (v) => fmt(v) },
  { key: 'resolved', header: 'Resolved', render: (v) => fmt(v) },
  { key: 'underReview', header: 'Under Review', render: (v) => fmt(v) },
  { key: 'fullRefund', header: 'Full Refund', render: (v) => fmt(v) },
  { key: 'partialRefund', header: 'Partial Refund', render: (v) => fmt(v) },
  { key: 'noRefund', header: 'No Refund', render: (v) => fmt(v) },
  { key: 'avgResolutionHours', header: 'Avg Resolution', render: (v) => (v != null ? `${Number(v).toFixed(1)}h` : '—') },
]

const BOOKING_COLUMNS = [
  { key: 'date', header: 'Date', render: (v, r) => (r?._isTotal ? <strong>Totals:</strong> : v) },
  { key: 'bookings', header: 'Bookings', render: (v, r) => (r?._isTotal ? <strong>{fmt(v)}</strong> : fmt(v)) },
  { key: 'completed', header: 'Completed', render: (v, r) => (r?._isTotal ? <strong>{fmt(v)}</strong> : fmt(v)) },
  {
    key: 'cancelled',
    header: 'Cancelled',
    render: (v, r) => {
      const isDanger = Number(v) > 0
      const style = { color: isDanger ? '#ef4444' : 'inherit', fontWeight: isDanger || r?._isTotal ? 600 : 400 }
      return <span style={style}>{fmt(v)}</span>
    },
  },
  {
    key: 'bookingValue',
    header: 'Booking Value',
    render: (v, r) => {
      const formatted = v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'
      return r?._isTotal ? <strong>{formatted}</strong> : formatted
    },
  },
  {
    key: 'commission',
    header: 'Commission',
    render: (v, r) => {
      const formatted = v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'
      return <span style={{ color: '#16a34a', fontWeight: r?._isTotal ? 700 : 600 }}>{formatted}</span>
    },
  },
]

const TRANSACTION_COLUMNS = [
  { key: 'date', header: 'Date' },
  { key: 'transactions', header: 'Transactions', render: (v) => fmt(v) },
  { key: 'paid', header: 'Paid', render: (v) => fmt(v) },
  {
    key: 'refunded',
    header: 'Refunded',
    render: (v) => {
      const isDanger = Number(v) > 0
      return <span style={{ color: isDanger ? '#ef4444' : 'inherit', fontWeight: isDanger ? 600 : 400 }}>{fmt(v)}</span>
    },
  },
  {
    key: 'grossAmount',
    header: 'Gross Volume',
    render: (v) => (v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'),
  },
  {
    key: 'commission',
    header: 'Commission',
    render: (v) => {
      const formatted = v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'
      return <span style={{ color: '#16a34a', fontWeight: 600 }}>{formatted}</span>
    },
  },
  {
    key: 'refundedAmount',
    header: 'Refunded Amount',
    render: (v) => (v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'),
  },
]

const PAYOUT_COLUMNS = [
  { key: 'date', header: 'Date' },
  { key: 'payouts', header: 'Payouts', render: (v) => fmt(v) },
  { key: 'paid', header: 'Paid', render: (v) => fmt(v) },
  { key: 'pending', header: 'Pending', render: (v) => fmt(v) },
  {
    key: 'failed',
    header: 'Failed',
    render: (v) => {
      const isDanger = Number(v) > 0
      return <span style={{ color: isDanger ? '#ef4444' : 'inherit', fontWeight: isDanger ? 600 : 400 }}>{fmt(v)}</span>
    },
  },
  {
    key: 'totalAmount',
    header: 'Total Amount',
    render: (v) => (v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'),
  },
  {
    key: 'paidAmount',
    header: 'Paid Amount',
    render: (v) => {
      const formatted = v != null ? `LKR ${numberFmt.format(Number(v))}` : '—'
      return <span style={{ color: '#16a34a', fontWeight: 600 }}>{formatted}</span>
    },
  },
]

function UnavailablePlaceholder({ reason, icon = 'reports' }) {
  return (
    <div className={styles.placeholder}>
      <Icon name={icon} size={22} />
      <p>{reason || 'This report will appear when the data source is connected.'}</p>
    </div>
  )
}

/**
 * 14-period daily bar chart (NO line/area charts permitted per design specification).
 */
function TrendBarChart({ rows, metricKey = 'bookings' }) {
  const bars = useMemo(() => {
    if (!rows || rows.length === 0) return []
    // Chronological order for chart from left to right (up to 14 periods)
    const chronological = [...rows].reverse().slice(0, 14)
    const values = chronological.map((r) => Number(r[metricKey] ?? r.opened ?? 0))
    const maxVal = Math.max(...values, 1)

    return chronological.map((r) => {
      const val = Number(r[metricKey] ?? r.opened ?? 0)
      const heightPercent = Math.max(6, Math.round((val / maxVal) * 100))
      return { val, date: r.date, heightPercent }
    })
  }, [rows, metricKey])

  if (bars.length === 0) return null

  return (
    <div className={styles.barChartContainer} role="img" aria-label="Daily trend bar chart">
      <div className={styles.barChartTrack}>
        {bars.map((b, i) => (
          <div key={i} className={styles.barCol} title={`${b.date}: ${b.val}`}>
            <span className={styles.barValue}>{b.val > 0 ? b.val : ''}</span>
            <div className={styles.barTrack}>
              <div
                className={styles.barFill}
                style={{ height: `${b.heightPercent}%` }}
              />
            </div>
            <span className={styles.barDate}>{formatShortDate(b.date)}</span>
          </div>
        ))}
      </div>
    </div>
  )
}

export default function ReportsExportPage() {
  const [params, setParams] = useSearchParams()

  const reportType = params.get('type') || 'bookings'
  const from = params.get('from') || thirtyDaysAgoISO()
  const to = params.get('to') || todayISO()
  const page = parseInt(params.get('page') || '0', 10)

  // Local state for dates to support live debounced typing/selection
  const [prevFrom, setPrevFrom] = useState(from)
  const [localFrom, setLocalFrom] = useState(from)
  if (prevFrom !== from) {
    setPrevFrom(from)
    setLocalFrom(from)
  }

  const [prevTo, setPrevTo] = useState(to)
  const [localTo, setLocalTo] = useState(to)
  if (prevTo !== to) {
    setPrevTo(to)
    setLocalTo(to)
  }

  const [result, setResult] = useState({ loading: true, data: null, error: null })
  const [reloadKey, setReloadKey] = useState(0)
  const [exporting, setExporting] = useState(false)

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

  // Live debounced date changes (instant update on date change without refresh click)
  useEffect(() => {
    const timer = setTimeout(() => {
      if (localFrom !== from || localTo !== to) {
        updateParams({ from: localFrom, to: localTo, page: 0 })
      }
    }, 400)
    return () => clearTimeout(timer)
  }, [localFrom, localTo, from, to, updateParams])

  // Re-fetch on window focus so data stays fresh
  useEffect(() => {
    const onFocus = () => {
      setReloadKey((k) => k + 1)
    }
    window.addEventListener('focus', onFocus)
    return () => window.removeEventListener('focus', onFocus)
  }, [])

  const handlePreview = useCallback(() => {
    updateParams({ type: reportType, from: localFrom, to: localTo, page: 0 })
    setReloadKey((k) => k + 1)
  }, [reportType, localFrom, localTo, updateParams])

  // Fetch report on mount and whenever parameters change
  useEffect(() => {
    const controller = new AbortController()
    getReport(reportType, { from, to, page, size: 20 }, controller.signal)
      .then((data) => setResult({ loading: false, data, error: null }))
      .catch((err) => {
        if (!isRequestCancelled(err)) {
          const msg = err?.response?.data?.message || err?.message || 'Failed to load report.'
          const status = err?.response?.status ?? 0
          setResult({ loading: false, data: null, error: { status, message: msg } })
        }
      })
    return () => controller.abort()
  }, [reportType, from, to, page, reloadKey])

  const handleExport = useCallback(async () => {
    setExporting(true)
    try {
      const { blob, filename } = await exportReportCsv(reportType, { from, to })
      downloadBlob(blob, filename)
    } catch (err) {
      const msg = err?.response?.data?.message || err?.message || 'Export failed.'
      alert(msg)
    } finally {
      setExporting(false)
    }
  }, [reportType, from, to])

  const data = result.data
  const isAvailable = data?.available !== false

  // Determine active columns
  const isBookings = reportType === 'bookings' || reportType === 'bookings-summary' || reportType === 'bookings_summary'
  const isTransactions = reportType === 'transactions'
  const isPayouts = reportType === 'payouts'
  const activeColumns = isBookings
    ? BOOKING_COLUMNS
    : isTransactions
      ? TRANSACTION_COLUMNS
      : isPayouts
        ? PAYOUT_COLUMNS
        : DISPUTE_COLUMNS

  // Prepare table rows
  const displayRows = useMemo(() => {
    if (!data?.rows) return []
    return data.rows
  }, [data])

  // Totals calculations for trend card
  const totalVolume = useMemo(() => {
    if (!data) return 0
    if (isBookings) {
      return Number(data.totals?.totalBookings ?? data.totals?.bookings ?? 0)
    }
    if (isTransactions) {
      return Number(data.totals?.totalTransactions ?? data.totals?.transactions ?? 0)
    }
    if (isPayouts) {
      return Number(data.totals?.totalPayouts ?? data.totals?.payouts ?? 0)
    }
    return Number(data.totals?.opened ?? 0)
  }, [data, isBookings, isTransactions, isPayouts])

  const avgPerDay = useMemo(() => {
    if (!data?.rows || data.rows.length === 0) return 0
    return (totalVolume / Math.max(data.rows.length, 1)).toFixed(1)
  }, [data, totalVolume])

  // Pagination calculations
  const totalElements = data?.totalElements ?? displayRows.length
  const totalPages = data?.totalPages ?? 1
  const startItem = totalElements === 0 ? 0 : page * 20 + 1
  const endItem = Math.min((page + 1) * 20, totalElements)

  return (
    <AdminPage
      title="Reports"
      subtitle="Preview platform reports"
      plain
    >
      {/* Controls matching screenshot */}
      <div className={styles.reportControls}>
        <div className={styles.controlGroup}>
          <label htmlFor="report-type">Report</label>
          <select
            id="report-type"
            value={reportType}
            onChange={(e) => updateParams({ type: e.target.value, page: 0 })}
          >
            {REPORT_OPTIONS.map((o) => (
              <option key={o.value} value={o.value}>{o.label}</option>
            ))}
          </select>
        </div>

        <div className={styles.controlGroup}>
          <label htmlFor="report-from">From date</label>
          <input
            id="report-from"
            type="date"
            value={localFrom}
            onChange={(e) => setLocalFrom(e.target.value)}
          />
        </div>

        <div className={styles.controlGroup}>
          <label htmlFor="report-to">To date</label>
          <input
            id="report-to"
            type="date"
            value={localTo}
            onChange={(e) => setLocalTo(e.target.value)}
          />
        </div>

        <div className={styles.controlSpacer} />

        <div className={styles.controlActions}>
          <Button
            variant="outline"
            onClick={handleExport}
            loading={exporting}
            disabled={!isAvailable || result.loading}
            icon={<Icon name="fileText" size={15} />}
          >
            Export CSV
          </Button>
        </div>
      </div>

      {/* Results */}
      {result.error ? (
        <section className={styles.card}>
          <PageError
            statusCode={result.error.status}
            title="Report could not be loaded"
            message={result.error.message}
            onRetry={handlePreview}
          />
        </section>
      ) : result.loading && !data ? (
        <section className={styles.card} aria-label="Loading report">
          <div className={styles.trendChartCard}>
            <Skeleton width="28%" height={18} />
            <div style={{ marginTop: 12 }}>
              <Skeleton variant="rect" height={170} />
            </div>
          </div>
          <div style={{ marginTop: 16 }}>
            <SkeletonTable rows={6} columns={6} />
          </div>
        </section>
      ) : !isAvailable ? (
        <section className={styles.card}>
          <UnavailablePlaceholder reason={data?.reason || `Not available yet — connects once ${reportType} data source is available.`} />
        </section>
      ) : data ? (
        <section className={styles.card}>
          {/* Trend bar chart card (Bar chart only, NO line or area charts) */}
          {data.rows && data.rows.length > 0 && (
            <div className={styles.trendChartCard}>
              <div className={styles.trendChartHead}>
                <div>
                  <h3 className={styles.trendChartTitle}>
                    {isBookings
                      ? 'Bookings per day'
                      : isTransactions
                        ? 'Transactions per day'
                        : isPayouts
                          ? 'Payouts per day'
                          : 'Disputes per day'}
                  </h3>
                  <p className={styles.trendChartSubtitle}>
                    {formatTrendSubtitle(from, to, data.rows)}
                  </p>
                </div>
                <div className={styles.trendChartStats}>
                  <div>
                    <p className={styles.trendStatLabel}>
                      {isBookings
                        ? 'TOTAL BOOKINGS'
                        : isTransactions
                          ? 'TOTAL TRANSACTIONS'
                          : isPayouts
                            ? 'TOTAL PAYOUTS'
                            : 'TOTAL DISPUTES'}
                    </p>
                    <p className={styles.trendStatValue}>{fmt(totalVolume)}</p>
                  </div>
                  <div>
                    <p className={styles.trendStatLabel}>AVG / DAY</p>
                    <p className={styles.trendStatValue}>{avgPerDay}</p>
                  </div>
                </div>
              </div>

              <TrendBarChart
                rows={data.rows}
                metricKey={
                  isBookings
                    ? 'bookings'
                    : isTransactions
                      ? 'transactions'
                      : isPayouts
                        ? 'payouts'
                        : 'opened'
                }
              />
            </div>
          )}

          {/* Data table */}
          <DataTable
            columns={activeColumns}
            data={displayRows}
            loading={result.loading}
            emptyMessage="No data for the selected range."
          />

          {/* Totals row */}
          {data.totals && (
            <div className={styles.reportTotalsRow}>
              <div>
                <strong style={{ marginRight: 10 }}>Totals: </strong>
                {isBookings ? (
                  <span>
                    Bookings: <strong>{fmt(data.totals.totalBookings ?? data.totals.bookings)}</strong> · Completed:{' '}
                    <strong>{fmt(data.totals.totalCompleted ?? data.totals.completed)}</strong> · Cancelled:{' '}
                    <strong style={{ color: '#ef4444' }}>{fmt(data.totals.totalCancelled ?? data.totals.cancelled)}</strong> · Value:{' '}
                    <strong>LKR {numberFmt.format(data.totals.totalBookingValue ?? data.totals.bookingValue ?? 0)}</strong> · Commission:{' '}
                    <strong style={{ color: '#16a34a' }}>LKR {numberFmt.format(data.totals.totalCommission ?? data.totals.commission ?? 0)}</strong>
                  </span>
                ) : isTransactions ? (
                  <span>
                    Transactions: <strong>{fmt(data.totals.totalTransactions ?? 0)}</strong> · Paid:{' '}
                    <strong>{fmt(data.totals.totalPaid ?? 0)}</strong> · Refunded:{' '}
                    <strong style={{ color: '#ef4444' }}>{fmt(data.totals.totalRefunded ?? 0)}</strong> · Gross Volume:{' '}
                    <strong>LKR {numberFmt.format(data.totals.totalGrossAmount ?? 0)}</strong> · Commission:{' '}
                    <strong style={{ color: '#16a34a' }}>LKR {numberFmt.format(data.totals.totalCommission ?? 0)}</strong> · Refunded Amount:{' '}
                    <strong>LKR {numberFmt.format(data.totals.totalRefundedAmount ?? 0)}</strong>
                  </span>
                ) : isPayouts ? (
                  <span>
                    Payouts: <strong>{fmt(data.totals.totalPayouts ?? 0)}</strong> · Paid:{' '}
                    <strong>{fmt(data.totals.totalPaid ?? 0)}</strong> · Pending:{' '}
                    <strong>{fmt(data.totals.totalPending ?? 0)}</strong> · Failed:{' '}
                    <strong style={{ color: '#ef4444' }}>{fmt(data.totals.totalFailed ?? 0)}</strong> · Total Amount:{' '}
                    <strong>LKR {numberFmt.format(data.totals.totalAmount ?? 0)}</strong> · Paid Amount:{' '}
                    <strong style={{ color: '#16a34a' }}>LKR {numberFmt.format(data.totals.totalPaidAmount ?? 0)}</strong>
                  </span>
                ) : (
                  Object.entries(data.totals).map(([k, v]) => (
                    <span key={k} style={{ marginRight: 16 }}>
                      {k}: <strong>{fmt(v)}</strong>
                    </span>
                  ))
                )}
              </div>
            </div>
          )}

          {/* Pagination bar */}
          <div className={styles.paginationRow}>
            <p className={styles.subtle}>
              Showing {startItem} to {endItem} of {totalElements} results
            </p>
            <div className={styles.pageBtnGroup}>
              <button
                type="button"
                className={styles.pageBtn}
                disabled={page === 0}
                onClick={() => updateParams({ page: page - 1 })}
              >
                Previous
              </button>
              {Array.from({ length: Math.min(totalPages, 5) }, (_, i) => (
                <button
                  key={i}
                  type="button"
                  className={`${styles.pageBtn} ${i === page ? styles.pageBtn_active : ''}`}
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
                Next
              </button>
            </div>
          </div>
        </section>
      ) : null}
    </AdminPage>
  )
}
