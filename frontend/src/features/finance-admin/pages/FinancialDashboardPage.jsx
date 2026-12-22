import { useEffect, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { PageError, Skeleton, SkeletonTable } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { getFinanceDashboard, isRequestCancelled } from '../services/financeApi'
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

function fmtCount(v) {
  if (v === null || v === undefined || Number.isNaN(Number(v))) return '—'
  return numberFormat.format(Number(v))
}

function StatCard({ title, icon, available, value, displayValue, placeholder, footer }) {
  return (
    <div className={styles.statCard}>
      <div className={styles.statCardHeader}>
        <h3 className={styles.statCardTitle}>{title}</h3>
        <div className={styles.statCardIcon}>
          <Icon name={icon} size={20} />
        </div>
      </div>
      <div>
        {available ? (
          <div className={styles.statCardValue}>{displayValue ?? value}</div>
        ) : (
          <div className={styles.statCardPlaceholder}>
            {placeholder || 'Connects once finance data is available'}
          </div>
        )}
      </div>
      <div className={styles.statCardFooter}>{available && footer ? footer : null}</div>
    </div>
  )
}

function BarChart({ data, windowDays }) {
  if (!data || data.length === 0) {
    return (
      <div className={styles.chartEmptyState}>
        <Icon name="barChart" size={32} style={{ color: '#94a3b8', marginBottom: 8 }} />
        <p>No transaction volume data available for the past {windowDays} days</p>
      </div>
    )
  }

  const maxVal = Math.max(...data.map((d) => Number(d.volume) || 0), 1)

  return (
    <div
      style={{
        display: 'flex',
        alignItems: 'flex-end',
        gap: 6,
        height: 180,
        width: '100%',
        paddingTop: 16,
      }}
    >
      {data.map((d, i) => {
        const heightPct = Math.round(((Number(d.volume) || 0) / maxVal) * 100)
        return (
          <div
            key={i}
            style={{
              flex: 1,
              display: 'flex',
              flexDirection: 'column',
              alignItems: 'center',
              height: '100%',
              justifyContent: 'flex-end',
            }}
            title={`${d.date}: ${fmtCurrency(d.volume)}`}
          >
            <div
              style={{
                width: '100%',
                maxWidth: 24,
                height: `${Math.max(heightPct, 4)}%`,
                background: '#0f766e',
                borderRadius: '4px 4px 0 0',
                transition: 'height 0.3s ease',
              }}
            />
            <span
              style={{
                fontSize: '0.6875rem',
                color: '#64748b',
                marginTop: 6,
                whiteSpace: 'nowrap',
                overflow: 'hidden',
                textOverflow: 'ellipsis',
                maxWidth: 40,
              }}
            >
              {d.date ? d.date.slice(5) : ''}
            </span>
          </div>
        )
      })}
    </div>
  )
}

function DonutChart({ distribution }) {
  if (!distribution || Object.keys(distribution).length === 0) {
    return (
      <div className={styles.chartEmptyState}>
        <Icon name="reports" size={32} style={{ color: '#94a3b8', marginBottom: 8 }} />
        <p>No payment status data available</p>
      </div>
    )
  }

  const statusColors = {
    paid: '#10b981',
    pending: '#f59e0b',
    refunded: '#64748b',
    failed: '#ef4444',
  }

  const normalized = {
    paid: Number(distribution.PAID ?? distribution.paid ?? 0),
    pending: Number(distribution.PENDING ?? distribution.pending ?? 0),
    refunded: Number(distribution.REFUNDED ?? distribution.refunded ?? 0),
    failed: Number(distribution.FAILED ?? distribution.failed ?? 0),
  }

  const total = Object.values(normalized).reduce((a, b) => a + b, 0)

  if (total === 0) {
    return (
      <div className={styles.chartEmptyState}>
        <p>0 Total Transactions</p>
      </div>
    )
  }

  // Calculate SVG stroke dashes for circle
  let accumulatedAngle = 0
  const radius = 60
  const circumference = 2 * Math.PI * radius

  return (
    <div className={styles.donutContainer}>
      <div className={styles.donutSvgWrapper}>
        <svg viewBox="0 0 160 160" width="160" height="160">
          <circle cx="80" cy="80" r={radius} fill="none" stroke="#f1f5f9" strokeWidth="20" />
          {Object.entries(normalized).map(([key, count]) => {
            if (count === 0) return null
            const strokeDasharray = `${(count / total) * circumference} ${circumference}`
            const strokeDashoffset = -accumulatedAngle
            accumulatedAngle += (count / total) * circumference
            return (
              <circle
                key={key}
                cx="80"
                cy="80"
                r={radius}
                fill="none"
                stroke={statusColors[key]}
                strokeWidth="20"
                strokeDasharray={strokeDasharray}
                strokeDashoffset={strokeDashoffset}
                style={{ transform: 'rotate(-90deg)', transformOrigin: '50% 50%' }}
              />
            )
          })}
        </svg>
        <div className={styles.donutCenterLabel}>
          <div className={styles.donutCenterValue}>{fmtCount(total)}</div>
          <div className={styles.donutCenterText}>Total Txns</div>
        </div>
      </div>

      <div className={styles.donutLegend}>
        {Object.entries(normalized).map(([key, count]) => (
          <div key={key} className={styles.legendItem}>
            <span className={styles.legendName}>
              <span className={styles.legendDot} style={{ background: statusColors[key] }} />
              {key.charAt(0).toUpperCase() + key.slice(1)}
            </span>
            <span className={styles.legendCount}>
              {fmtCount(count)} ({Math.round((count / total) * 100)}%)
            </span>
          </div>
        ))}
      </div>
    </div>
  )
}

export default function FinancialDashboardPage() {
  const [searchParams, setSearchParams] = useSearchParams()
  const windowDays = searchParams.get('window') || '7'
  const [reloadKey, setReloadKey] = useState(0)

  const [result, setResult] = useState({ key: null, data: null, error: null })
  const currentKey = `${reloadKey}-${windowDays}`
  const loading = result.key !== currentKey
  const [searchTerm, setSearchTerm] = useState('')

  const handleWindowChange = (val) => {
    setSearchParams((prev) => {
      const next = new URLSearchParams(prev)
      next.set('window', val)
      return next
    })
  }

  useEffect(() => {
    const ctrl = new AbortController()
    getFinanceDashboard(windowDays, ctrl.signal)
      .then((data) => setResult({ key: currentKey, data, error: null }))
      .catch((err) => {
        if (!isRequestCancelled(err)) {
          const msg = err?.response?.data?.message || err?.message || 'Failed to load dashboard'
          setResult({ key: currentKey, data: null, error: msg })
        }
      })
    return () => ctrl.abort()
  }, [windowDays, currentKey])

  const dashboard = loading ? null : result.data
  const error = result.error

  // Extract metrics defensively
  const paymentsToday = dashboard?.paymentsToday
  const commissionEarned = dashboard?.commissionEarnedMonth
  const pendingRefunds = dashboard?.pendingRefunds
  const pendingPayouts = dashboard?.pendingPayouts
  const paymentsPerDay = dashboard?.paymentsPerDay
  const paymentStatus = dashboard?.paymentStatusDistribution
  const recentTransactions = dashboard?.recentTransactions

  const filteredTransactions = useMemo(() => {
    const list = recentTransactions?.value || []
    if (!searchTerm.trim()) return list
    const q = searchTerm.toLowerCase()
    return list.filter(
      (tx) =>
        tx.transactionId?.toLowerCase().includes(q) ||
        tx.bookingRef?.toLowerCase().includes(q) ||
        tx.customerDisplay?.toLowerCase().includes(q),
    )
  }, [recentTransactions, searchTerm])

  const breadcrumbs = useMemo(
    () => [{ label: 'Finance Admin' }, { label: 'Dashboard' }],
    [],
  )

  return (
    <AdminPage
      title="Financial Command Center"
      subtitle="Overview of platform financial flows, commission revenue, and transaction triage."
      breadcrumbs={breadcrumbs}
      actions={
        <Link to="/admin/finance/reports?type=payout" style={{ textDecoration: 'none' }}>
          <Button variant="primary">
            <Icon name="fileText" size={16} /> Export Report
          </Button>
        </Link>
      }
      plain
    >
      {error && <PageError error={error} onRetry={() => setReloadKey((k) => k + 1)} />}

      {loading && !error ? (
        <div aria-busy="true" aria-label="Loading financial dashboard">
          <div className={styles.dashboardGrid}>
            {Array.from({ length: 4 }, (_, i) => (
              <div key={i} className={styles.statCard} style={{ display: 'flex', flexDirection: 'column', gap: 12 }}>
                <Skeleton width="45%" height={14} />
                <Skeleton width="60%" height={28} />
                <Skeleton width="70%" height={12} />
              </div>
            ))}
          </div>
          <div className={styles.twoColumnRow} style={{ marginTop: 20 }}>
            <div className={styles.chartCard}>
              <Skeleton width="40%" height={18} />
              <div style={{ marginTop: 14 }}>
                <Skeleton variant="rect" height={190} />
              </div>
            </div>
            <div className={styles.chartCard}>
              <Skeleton width="40%" height={18} />
              <div style={{ marginTop: 14 }}>
                <Skeleton variant="rect" height={190} />
              </div>
            </div>
          </div>
          <div className={styles.tableCard} style={{ marginTop: 20 }}>
            <SkeletonTable rows={5} columns={6} />
          </div>
        </div>
      ) : (
      <>
      {/* 4 Stat Cards */}
      <div className={styles.dashboardGrid}>
        <StatCard
          title="Payments Today"
          icon="creditCard"
          available={Boolean(paymentsToday?.available)}
          displayValue={fmtCurrency(paymentsToday?.value)}
          placeholder="Connects once finance data is available"
        />

        <StatCard
          title="Commission Earned (Month)"
          icon="barChart"
          available={Boolean(commissionEarned?.available)}
          displayValue={fmtCurrency(commissionEarned?.value)}
          placeholder="Connects once finance data is available"
        />

        <StatCard
          title="Pending Refunds"
          icon="refund"
          available={Boolean(pendingRefunds?.available)}
          displayValue={fmtCount(pendingRefunds?.value)}
          placeholder="Connects once finance data is available"
        />

        <StatCard
          title="Pending Payouts"
          icon="clock"
          available={Boolean(pendingPayouts?.available)}
          displayValue={
            pendingPayouts?.value?.pendingCount !== undefined
              ? fmtCount(pendingPayouts.value.pendingCount)
              : '—'
          }
          placeholder="Connects once finance data is available"
          footer={
            pendingPayouts?.available ? (
              <span>
                {pendingPayouts.value.processingCount != null
                  ? `${pendingPayouts.value.processingCount} processing`
                  : ''}
              </span>
            ) : null
          }
        />
      </div>

      {/* Middle Row: Payments per day BAR chart & Payment Status Donut */}
      <div className={styles.twoColumnRow}>
        <div className={styles.chartCard}>
          <div className={styles.chartHeader}>
            <div>
              <h2 className={styles.chartTitle}>Payments per day</h2>
              <p className={styles.chartSubtitle}>
                Daily transaction gross volume over the past {windowDays} days
              </p>
            </div>
            <div className={styles.windowToggle}>
              {['7', '14'].map((w) => (
                <button
                  key={w}
                  type="button"
                  className={`${styles.toggleBtn} ${windowDays === w ? styles.toggleBtnActive : ''}`}
                  onClick={() => handleWindowChange(w)}
                >
                  {`${w} Days`}
                </button>
              ))}
            </div>
          </div>
          <div className={styles.chartBody}>
            {paymentsPerDay?.available ? (
              <BarChart data={paymentsPerDay.value} windowDays={windowDays} />
            ) : (
              <div className={styles.chartEmptyState}>
                <Icon name="barChart" size={32} style={{ color: '#94a3b8', marginBottom: 8 }} />
                <p>Connects once finance data is available</p>
              </div>
            )}
          </div>
        </div>

        <div className={styles.chartCard}>
          <div className={styles.chartHeader}>
            <div>
              <h2 className={styles.chartTitle}>Payment status</h2>
              <p className={styles.chartSubtitle}>Distribution of transaction states</p>
            </div>
          </div>
          <div className={styles.chartBody}>
            {paymentStatus?.available ? (
              <DonutChart distribution={paymentStatus.value} />
            ) : (
              <div className={styles.chartEmptyState}>
                <Icon name="reports" size={32} style={{ color: '#94a3b8', marginBottom: 8 }} />
                <p>Connects once finance data is available</p>
              </div>
            )}
          </div>
        </div>
      </div>

      {/* Bottom: Recent Transactions Table */}
      <div className={styles.tableCard}>
        <div className={styles.tableHeader}>
          <div>
            <h2 className={styles.chartTitle}>Recent transactions</h2>
            <p className={styles.chartSubtitle}>
              Real-time ledger entries from active customer service bookings
            </p>
          </div>
          <div className={styles.searchBox}>
            <span className={styles.searchIcon}>
              <Icon name="search" size={16} />
            </span>
            <input
              type="text"
              placeholder="Search customer, ID..."
              className={styles.searchInput}
              value={searchTerm}
              onChange={(e) => setSearchTerm(e.target.value)}
            />
          </div>
        </div>

        <div>
          {recentTransactions?.available ? (
            filteredTransactions.length > 0 ? (
              <table style={{ width: '100%', borderCollapse: 'collapse', textAlign: 'left' }}>
                <thead>
                  <tr style={{ borderBottom: '1px solid #e2e8f0', color: '#64748b', fontSize: '0.75rem', textTransform: 'uppercase' }}>
                    <th style={{ padding: '12px 16px' }}>Transaction ID</th>
                    <th style={{ padding: '12px 16px' }}>Booking</th>
                    <th style={{ padding: '12px 16px' }}>Customer</th>
                    <th style={{ padding: '12px 16px' }}>Amount</th>
                    <th style={{ padding: '12px 16px' }}>Status</th>
                    <th style={{ padding: '12px 16px' }}>Date</th>
                  </tr>
                </thead>
                <tbody>
                  {filteredTransactions.map((tx, idx) => (
                    <tr key={tx.transactionId || idx} style={{ borderBottom: '1px solid #f1f5f9', fontSize: '0.875rem' }}>
                      <td style={{ padding: '12px 16px', fontWeight: 600 }}>{tx.transactionId}</td>
                      <td style={{ padding: '12px 16px', color: '#0f766e' }}>{tx.bookingRef}</td>
                      <td style={{ padding: '12px 16px' }}>{tx.customerDisplay}</td>
                      <td style={{ padding: '12px 16px', fontWeight: 600 }}>{fmtCurrency(tx.amount)}</td>
                      <td style={{ padding: '12px 16px' }}>
                        <span className={`${styles.chip} ${styles['chip' + (tx.status || 'Pending')]}`}>
                          {tx.status}
                        </span>
                      </td>
                      <td style={{ padding: '12px 16px', color: '#64748b' }}>{tx.date}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            ) : (
              <div className={styles.chartEmptyState}>No transactions match your search.</div>
            )
          ) : (
            <div className={styles.chartEmptyState}>
              <Icon name="creditCard" size={32} style={{ color: '#94a3b8', marginBottom: 8 }} />
              <p>Connects once finance data is available</p>
            </div>
          )}
        </div>

        <div className={styles.tableFooter}>
          <Link to="/admin/finance/transactions" className={styles.viewAllLink}>
            View all transactions &rarr;
          </Link>
        </div>
      </div>
      </>
      )}
    </AdminPage>
  )
}
