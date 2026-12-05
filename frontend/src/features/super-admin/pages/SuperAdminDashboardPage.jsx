import { useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'

import { PageError, Skeleton, SkeletonList } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { areaPath } from '../../disputes-admin/config/adminAreas'
import { getAnalyticsSummary, isRequestCancelled } from '../services/superAdminService'
import styles from '../superAdmin.module.css'

const numberFormat = new Intl.NumberFormat('en-US')
function fmt(label, v) {
  if (v === null || v === undefined || Number.isNaN(Number(v))) return '—'
  const num = Number(v)
  const l = (label || '').toLowerCase()
  if (l.includes('value') || l.includes('commission') || l.includes('refund')) {
    if (num >= 1_000_000) {
      return `LKR ${(num / 1_000_000).toFixed(1)}M`
    }
    if (num >= 1_000) {
      return `LKR ${(num / 1_000).toFixed(0)}K`
    }
    return `LKR ${numberFormat.format(num)}`
  }
  return numberFormat.format(num)
}

function timeAgo(iso) {
  if (!iso) return ''
  const diff = Date.now() - new Date(iso).getTime()
  const mins = Math.floor(diff / 60000)
  if (mins < 1) return 'Just now'
  if (mins < 60) return `${mins} mins ago`
  const hrs = Math.floor(mins / 60)
  if (hrs < 24) return `${hrs} hrs ago`
  return 'Yesterday'
}

function initials(actorId) {
  if (!actorId) return '?'
  const parts = actorId.replace(/-/g, ' ').split(' ')
  return parts.slice(0, 2).map((p) => p[0]?.toUpperCase() ?? '').join('')
}

function MetricCard({ label, value, available, reason, icon = 'dashboard', tone = 'primary', loading }) {
  const danger = tone === 'danger'
  return (
    <article className={styles.summaryCard}>
      <div className={styles.summaryTop}>
        <p className={styles.summaryLabel}>{label}</p>
        <span className={`${styles.summaryIcon} ${danger ? styles.summaryIcon_danger : ''}`}>
          <Icon name={icon} size={18} />
        </span>
      </div>
      {loading ? (
        <span className={styles.summarySkeleton} aria-hidden="true" />
      ) : available ? (
        <p className={`${styles.summaryValue} ${danger ? styles.summaryValue_danger : ''}`}>{fmt(label, value)}</p>
      ) : (
        <p className={styles.summaryFoot}>{reason || 'Not available yet.'}</p>
      )}
    </article>
  )
}

function UnavailablePlaceholder({ reason, icon = 'barChart', title }) {
  return (
    <div className={styles.placeholder}>
      <Icon name={icon} size={22} />
      {title && <strong>{title}</strong>}
      <p>{reason || 'This information will appear when the data source is connected.'}</p>
    </div>
  )
}

function BookingsOverTimeChart({ points }) {
  if (!points || points.length === 0) {
    return <p className={styles.subtle}>No booking volume in this period.</p>
  }
  const W = 460
  const H = 185
  const padL = 34
  const padR = 16
  const padT = 18
  const padB = 28
  const plotW = W - padL - padR
  const plotH = H - padT - padB
  const maxVal = Math.max(...points.map((p) => Number(p.count) || 0), 4)
  const yFor = (val) => padT + plotH - (val / maxVal) * plotH
  const xFor = (idx) => (points.length <= 1 ? padL + plotW / 2 : padL + (idx / (points.length - 1)) * plotW)

  const coords = points.map((p, i) => ({ ...p, x: xFor(i), y: yFor(Number(p.count) || 0) }))
  const linePath = coords.map((p, i) => `${i === 0 ? 'M' : 'L'} ${p.x.toFixed(1)} ${p.y.toFixed(1)}`).join(' ')
  const areaPath = coords.length >= 2
    ? `${linePath} L ${coords[coords.length - 1].x.toFixed(1)} ${(padT + plotH).toFixed(1)} L ${coords[0].x.toFixed(1)} ${(padT + plotH).toFixed(1)} Z`
    : ''
  const yTicks = [0, Math.round(maxVal / 2), maxVal]
  const labelStep = points.length > 10 ? Math.ceil(points.length / 7) : 1

  return (
    <svg viewBox={`0 0 ${W} ${H}`} style={{ width: '100%', height: 'auto', display: 'block' }} role="img" aria-label="Bookings over time chart">
      <defs>
        <linearGradient id="saBookingsArea" x1="0" y1="0" x2="0" y2="1">
          <stop offset="0%" stopColor="#15803d" stopOpacity="0.22" />
          <stop offset="100%" stopColor="#15803d" stopOpacity="0.0" />
        </linearGradient>
      </defs>
      {yTicks.map((t, i) => {
        const ty = yFor(t)
        return (
          <g key={i}>
            <line x1={padL} y1={ty} x2={W - padR} y2={ty} stroke="#f1f5f9" strokeWidth="1" />
            <text x={padL - 8} y={ty + 3} textAnchor="end" fontSize="9.5" fill="#94a3b8">{t}</text>
          </g>
        )
      })}
      {areaPath && <path d={areaPath} fill="url(#saBookingsArea)" />}
      {linePath && <path d={linePath} fill="none" stroke="#15803d" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round" />}
      {coords.map((p, idx) => (
        <g key={p.date || idx}>
          <circle cx={p.x} cy={p.y} r="3.5" fill="#ffffff" stroke="#15803d" strokeWidth="2" />
          {idx % labelStep === 0 && (
            <text x={p.x} y={H - 8} textAnchor="middle" fontSize="9.5" fill="#64748b">
              {p.date ? p.date.slice(5) : ''}
            </text>
          )}
        </g>
      ))}
    </svg>
  )
}

const STATUS_DONUT_COLORS = {
  Awaiting: '#f59e0b',
  'Awaiting pay': '#3b82f6',
  Confirmed: '#14b8a6',
  'In progress': '#6366f1',
  Completed: '#15803d',
  Cancelled: '#94a3b8',
  Disputed: '#ef4444',
}

function BookingsByStatusChart({ data }) {
  const entries = Object.entries(data || {}).map(([k, v]) => [k, Number(v) || 0])
  const total = entries.reduce((sum, [, v]) => sum + v, 0)
  if (total === 0) {
    return <p className={styles.subtle}>No bookings recorded yet.</p>
  }
  const radius = 52
  const circumference = 2 * Math.PI * radius
  let acc = 0

  return (
    <div style={{ display: 'flex', flexDirection: 'column', alignItems: 'center', gap: 16 }}>
      <div style={{ position: 'relative', width: 140, height: 140, display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
        <svg viewBox="0 0 140 140" width="140" height="140" role="img" aria-label="Bookings by status chart">
          <circle cx="70" cy="70" r={radius} fill="none" stroke="#f1f5f9" strokeWidth="18" />
          {entries.map(([key, count]) => {
            if (count === 0) return null
            const dash = `${(count / total) * circumference} ${circumference}`
            const offset = -acc
            acc += (count / total) * circumference
            return (
              <circle
                key={key}
                cx="70"
                cy="70"
                r={radius}
                fill="none"
                stroke={STATUS_DONUT_COLORS[key] || '#64748b'}
                strokeWidth="18"
                strokeDasharray={dash}
                strokeDashoffset={offset}
                style={{ transform: 'rotate(-90deg)', transformOrigin: '50% 50%' }}
              />
            )
          })}
        </svg>
        <div style={{ position: 'absolute', inset: 0, display: 'flex', flexDirection: 'column', alignItems: 'center', justifyContent: 'center', pointerEvents: 'none' }}>
          <span style={{ fontSize: '1.25rem', fontWeight: 700, color: '#0f172a', lineHeight: 1.1 }}>{numberFormat.format(total)}</span>
          <span style={{ fontSize: '0.6875rem', color: '#64748b' }}>Total</span>
        </div>
      </div>

      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(2, minmax(0, 1fr))', gap: '6px 18px', width: '100%' }}>
        {entries.map(([key, count]) => (
          <div key={key} style={{ display: 'flex', alignItems: 'center', justifyContent: 'space-between', fontSize: '0.8125rem', gap: 6 }}>
            <span style={{ display: 'inline-flex', alignItems: 'center', gap: 6, color: '#475569' }}>
              <span style={{ width: 8, height: 8, borderRadius: '50%', background: STATUS_DONUT_COLORS[key] || '#64748b', display: 'inline-block' }} />
              {key}
            </span>
            <span style={{ fontWeight: 600, color: '#0f172a' }}>{numberFormat.format(count)}</span>
          </div>
        ))}
      </div>
    </div>
  )
}

function ValueVsCommissionChart({ points }) {
  if (!points || points.length === 0) {
    return <p className={styles.subtle}>No payment volume in this period.</p>
  }
  const maxVal = Math.max(...points.map((p) => Math.max(Number(p.bookingValue) || 0, Number(p.commission) || 0)), 1)
  const step = points.length > 10 ? Math.ceil(points.length / 7) : 1

  return (
    <div>
      <div style={{ display: 'flex', justifyContent: 'flex-end', gap: 16, fontSize: '0.75rem', color: '#475569', marginBottom: 10 }}>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
          <span style={{ width: 8, height: 8, borderRadius: 2, background: '#15803d', display: 'inline-block' }} />
          Value (LKR)
        </span>
        <span style={{ display: 'inline-flex', alignItems: 'center', gap: 5 }}>
          <span style={{ width: 8, height: 8, borderRadius: 2, background: '#86efac', display: 'inline-block' }} />
          Comm (LKR)
        </span>
      </div>
      <div style={{ display: 'flex', alignItems: 'flex-end', gap: 6, height: 150, paddingTop: 10, borderBottom: '1px solid #f1f5f9' }}>
        {points.map((p, idx) => {
          const valH = Math.max(2, Math.round(((Number(p.bookingValue) || 0) / maxVal) * 100))
          const commH = Math.max(2, Math.round(((Number(p.commission) || 0) / maxVal) * 100))
          return (
            <div
              key={p.date || idx}
              style={{ flex: 1, display: 'flex', flexDirection: 'column', alignItems: 'center', height: '100%', justifyContent: 'flex-end' }}
              title={`${p.date}: Value LKR ${numberFormat.format(Number(p.bookingValue) || 0)} / Comm LKR ${numberFormat.format(Number(p.commission) || 0)}`}
            >
              <div style={{ display: 'flex', alignItems: 'flex-end', gap: 2, height: '82%', width: '100%', justifyContent: 'center' }}>
                <div style={{ width: 8, height: `${valH}%`, background: '#15803d', borderRadius: '3px 3px 0 0' }} />
                <div style={{ width: 8, height: `${commH}%`, background: '#86efac', borderRadius: '3px 3px 0 0' }} />
              </div>
              <span style={{ fontSize: '0.6875rem', color: '#64748b', marginTop: 6, height: 14 }}>
                {idx % step === 0 && p.date ? p.date.slice(5) : ''}
              </span>
            </div>
          )
        })}
      </div>
    </div>
  )
}

export default function SuperAdminDashboardPage() {
  const [reloadKey, setReloadKey] = useState(0)
  const [timeRange, setTimeRange] = useState('Week')
  const [result, setResult] = useState({ key: null, data: null, error: null })
  const currentKey = `${reloadKey}-${timeRange}`
  const loading = result.key !== currentKey

  useEffect(() => {
    const controller = new AbortController()
    getAnalyticsSummary(timeRange, controller.signal)
      .then((data) => setResult({ key: currentKey, data, error: null }))
      .catch((err) => {
        if (!isRequestCancelled(err)) {
          const msg = err?.response?.data?.message || err?.message || 'Failed to load dashboard.'
          setResult({ key: currentKey, data: null, error: { status: err?.response?.status ?? 0, message: msg } })
        }
      })
    return () => controller.abort()
  }, [reloadKey, timeRange, currentKey])

  const d = loading ? null : result.data

  const metricCards = useMemo(() => {
    if (!d) return []
    return [
      { label: 'Users', value: d.users?.value, available: d.users?.available ?? false, reason: d.users?.reason, icon: 'users' },
      { label: 'Providers', value: d.providers?.value, available: d.providers?.available ?? false, reason: d.providers?.reason, icon: 'users' },
      { label: 'Bookings', value: d.bookings?.value, available: d.bookings?.available ?? false, reason: d.bookings?.reason, icon: 'calendar' },
      { label: 'Booking value', value: d.bookingValue?.value, available: d.bookingValue?.available ?? false, reason: d.bookingValue?.reason, icon: 'creditCard' },
      { label: 'Commission', value: d.commission?.value, available: d.commission?.available ?? false, reason: d.commission?.reason, icon: 'barChart' },
      { label: 'Refunds', value: d.refunds?.value, available: d.refunds?.available ?? false, reason: d.refunds?.reason, icon: 'refund' },
      { label: 'Open disputes', value: d.openDisputes?.value, available: d.openDisputes?.available ?? false, reason: d.openDisputes?.reason, icon: 'alertCircle', tone: 'danger' },
      { label: 'Pending verifications', value: d.pendingVerifications?.value, available: d.pendingVerifications?.available ?? false, reason: d.pendingVerifications?.reason, icon: 'shield' },
      { label: 'Admin accounts', value: d.adminAccounts?.value, available: d.adminAccounts?.available ?? false, reason: d.adminAccounts?.reason, icon: 'userPlus' },
    ]
  }, [d])

  const breakdown = d?.disputeBreakdown
  const auditItems = d?.recentAuditActivity ?? []

  return (
    <AdminPage
      title="Dashboard"
      subtitle="Platform overview"
      actions={
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
          <div className={styles.timeRangeToggle} role="group" aria-label="Time period">
            {['Day', 'Week', 'Month'].map((p) => (
              <button
                key={p}
                type="button"
                className={`${styles.timeToggleBtn} ${timeRange === p ? styles.timeToggleBtn_active : ''}`}
                onClick={() => setTimeRange(p)}
              >
                {p}
              </button>
            ))}
          </div>
          <Button variant="outline" onClick={() => setReloadKey((k) => k + 1)} loading={loading} icon={<Icon name="switch" size={15} />}>
            Refresh
          </Button>
        </div>
      }
      plain
    >
      {result.error ? (
        <section className={styles.card}>
          <PageError statusCode={result.error.status} title="Dashboard could not be loaded" message={result.error.message} onRetry={() => setReloadKey((k) => k + 1)} />
        </section>
      ) : (
        <>
          {/* Metric cards */}
          <div className={styles.summaryGrid}>
            {loading
              ? Array.from({ length: 4 }, (_, i) => <MetricCard key={i} label="—" loading />)
              : metricCards.map((c) => <MetricCard key={c.label} {...c} />)}
          </div>

          {/* Dispute breakdown */}
          {loading ? (
            <section className={styles.card} aria-label="Loading dispute breakdown">
              <div className={styles.cardHead}>
                <div>
                  <Skeleton width={190} height={18} />
                  <div style={{ marginTop: 6 }}>
                    <Skeleton width={230} height={12} />
                  </div>
                </div>
              </div>
              <div className={styles.summaryGrid}>
                {Array.from({ length: 4 }, (_, i) => <MetricCard key={i} label="—" loading />)}
              </div>
            </section>
          ) : d && breakdown && (
            <section className={styles.card} aria-labelledby="dash-breakdown">
              <div className={styles.cardHead}>
                <div>
                  <h2 id="dash-breakdown" className={styles.cardTitle}>Open dispute breakdown</h2>
                  <p className={styles.cardSubtitle}>Distribution of open disputes by status</p>
                </div>
              </div>
              <div className={styles.summaryGrid}>
                <MetricCard label="Under review" value={breakdown.underReview} available icon="alertCircle" />
                <MetricCard label="Awaiting response" value={breakdown.awaitingResponse} available icon="clock" />
                <MetricCard label="Appealed" value={breakdown.appealed} available icon="fileText" />
                <MetricCard label="Manual review" value={breakdown.manualReview} available icon="shield" tone="danger" />
              </div>
            </section>
          )}

          {/* Charts */}
          <div className={styles.twoCol}>
            <section className={styles.card}>
              <div className={styles.cardHead}>
                <div>
                  <h2 className={styles.cardTitle}>Bookings over time</h2>
                  <p className={styles.cardSubtitle}>Daily booking volume</p>
                </div>
              </div>
              {loading ? (
                <Skeleton variant="rect" height={185} />
              ) : d?.bookingsOverTime?.available ? (
                <BookingsOverTimeChart points={d.bookingsOverTime.data} />
              ) : (
                <UnavailablePlaceholder reason="Not available yet — needs WP05 booking module" icon="barChart" />
              )}
            </section>

            <section className={styles.card}>
              <div className={styles.cardHead}>
                <div>
                  <h2 className={styles.cardTitle}>Bookings by status</h2>
                  <p className={styles.cardSubtitle}>Current breakdown of active bookings</p>
                </div>
              </div>
              {loading ? (
                <Skeleton variant="rect" height={185} />
              ) : d?.bookingsByStatus?.available ? (
                <BookingsByStatusChart data={d.bookingsByStatus.data} />
              ) : (
                <UnavailablePlaceholder reason="Not available yet — needs WP05 booking module" icon="reports" />
              )}
            </section>
          </div>

          <div className={styles.twoCol}>
            <section className={styles.card}>
              <div className={styles.cardHead}>
                <div>
                  <h2 className={styles.cardTitle}>Booking value vs commission</h2>
                  <p className={styles.cardSubtitle}>Monetary comparison</p>
                </div>
              </div>
              {loading ? (
                <Skeleton variant="rect" height={185} />
              ) : d?.bookingValueVsCommission?.available ? (
                <ValueVsCommissionChart points={d.bookingValueVsCommission.data} />
              ) : (
                <UnavailablePlaceholder reason="Not available yet — needs WP07 payment module" icon="barChart" />
              )}
            </section>

            <section className={styles.card} aria-labelledby="dash-audit">
              <div className={styles.cardHead}>
                <div>
                  <h2 id="dash-audit" className={styles.cardTitle}>Recent audit activity</h2>
                  <p className={styles.cardSubtitle}>Latest security and operational changes</p>
                </div>
                <Link to={areaPath('SUPER_ADMIN', 'audit-log')} className="shared-btn shared-btn--outline shared-btn--small">
                  View log →
                </Link>
              </div>
              {loading ? (
                <SkeletonList rows={4} />
              ) : auditItems.length > 0 ? (
                <ul className={styles.auditList}>
                  {auditItems.map((item, i) => (
                    <li key={item.id || i} className={styles.auditItem}>
                      <span className={styles.auditAvatar}>{initials(item.actorId)}</span>
                      <div className={styles.auditBody}>
                        <strong>{item.actorId}</strong>
                        <p>{item.action?.replace(/_/g, ' ').toLowerCase()}{item.targetRef ? ` — ${item.targetRef}` : ''}</p>
                      </div>
                      <span className={styles.auditTime}>{timeAgo(item.createdAt)}</span>
                    </li>
                  ))}
                </ul>
              ) : (
                <p className={styles.subtle}>No recent activity.</p>
              )}
            </section>
          </div>

          {/* Quick links */}
          <section className={styles.card}>
            <div className={styles.cardHead}>
              <h2 className={styles.cardTitle}>Quick links</h2>
            </div>
            <div className={styles.quickLinks}>
              <Link to={areaPath('SUPER_ADMIN', 'platform-settings')} className={styles.quickLink}>
                <span className={styles.quickLinkIcon}><Icon name="settings" size={20} /></span>
                <div className={styles.quickLinkText}>
                  <h3>Platform settings</h3>
                  <p>Global platform rules and configs</p>
                </div>
              </Link>
              <Link to={areaPath('SUPER_ADMIN', 'admin-accounts')} className={styles.quickLink}>
                <span className={styles.quickLinkIcon}><Icon name="userPlus" size={20} /></span>
                <div className={styles.quickLinkText}>
                  <h3>Admin accounts</h3>
                  <p>Manage roles, permissions & access</p>
                </div>
              </Link>
              <Link to={areaPath('SUPER_ADMIN', 'audit-log')} className={styles.quickLink}>
                <span className={styles.quickLinkIcon}><Icon name="fileText" size={20} /></span>
                <div className={styles.quickLinkText}>
                  <h3>Audit log</h3>
                  <p>Complete chronological security logs</p>
                </div>
              </Link>
            </div>
          </section>
        </>
      )}
    </AdminPage>
  )
}
