import { useCallback, useEffect, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'
import { PageError, Skeleton, SkeletonTable } from '../../../shared/components/feedback'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { ADMIN_ROLES, areaPath } from '../../disputes-admin/config/adminAreas'
import { getAdminDashboard, isRequestCancelled } from '../services/adminConsoleApi'
import { StatCard } from '../components/StatCard'
import { LineChart } from '../components/LineChart'
import { DonutChart } from '../components/DonutChart'
import { UnavailablePlaceholder } from '../components/UnavailablePlaceholder'
import styles from '../adminConsole.module.css'

function timeAgo(iso) {
  if (!iso) return ''
  const diff = Date.now() - new Date(iso).getTime()
  const secs = Math.floor(diff / 1000)
  if (secs < 60) return `${Math.max(1, secs)}s ago`
  const mins = Math.floor(secs / 60)
  if (mins < 60) return `${mins}m ago`
  const hrs = Math.floor(mins / 60)
  if (hrs < 24) return `${hrs}h ago`
  const days = Math.floor(hrs / 24)
  if (days === 1) return 'Yesterday'
  if (days < 30) return `${days}d ago`
  return ''
}

function getStatusChipClass(status) {
  switch (status) {
    case 'UNDER_REVIEW':
    case 'Under review':
      return styles.chipUnderReview
    case 'APPEALED':
    case 'Appealed':
      return styles.chipAppealed
    case 'AWAITING_RESPONSE':
    case 'Awaiting response':
      return styles.chipAwaitingResponse
    case 'RESOLVED':
    case 'Resolved':
      return styles.chipResolved
    default:
      return styles.chipResolved
  }
}

export default function AdminDashboardPage() {
  const [params, setParams] = useSearchParams()
  const range = params.get('range') || '30d'

  const [result, setResult] = useState({ loading: true, data: null, error: null })
  const [reloadKey, setReloadKey] = useState(0)

  const handleRangeChange = (newRange) => {
    setParams((prev) => {
      const next = new URLSearchParams(prev)
      next.set('range', newRange)
      return next
    })
  }

  const loadData = useCallback(
    (signal) => {
      getAdminDashboard(range, signal)
        .then((data) => setResult({ loading: false, data, error: null }))
        .catch((err) => {
          if (!isRequestCancelled(err)) {
            const msg = err?.response?.data?.message || err?.message || 'Failed to load dashboard'
            setResult({ loading: false, data: null, error: msg })
          }
        })
    },
    [range],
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

  const d = result.data

  return (
    <AdminPage
      title={
        <div style={{ display: 'flex', alignItems: 'center', gap: 12 }}>
          <span>Dashboard</span>
          <span className={styles.liveBadge}>
            <span className={styles.liveDot} />
            Live Queue
          </span>
        </div>
      }
      subtitle="Operational overview of active disputes, queues, and platform health across city dispatch sectors."
      breadcrumbs={[{ label: 'Operations' }, { label: 'Dashboard' }]}
      actions={
        <div style={{ display: 'flex', alignItems: 'center', gap: 10 }}>
          <select
            className={styles.filterInput}
            value={range}
            onChange={(e) => handleRangeChange(e.target.value)}
            aria-label="Filter range"
          >
            <option value="7d">Last 7 Days</option>
            <option value="30d">Last 30 Days</option>
            <option value="90d">Last 90 Days</option>
          </select>
        </div>
      }
      plain
    >
      <div className={styles.container}>
        {result.error && (
          <PageError error={result.error} onRetry={() => setReloadKey((k) => k + 1)} />
        )}

        {result.loading && !d && !result.error && (
          <div aria-busy="true" aria-label="Loading dashboard">
            <div className={styles.statCardsGrid}>
              {Array.from({ length: 4 }, (_, i) => (
                <div key={i} className={styles.statCard} style={{ gap: 12 }}>
                  <Skeleton width="42%" height={14} />
                  <Skeleton width="55%" height={28} />
                  <Skeleton width="78%" height={12} />
                </div>
              ))}
            </div>
            <div className={styles.chartsGrid} style={{ marginTop: 20 }}>
              <div className={styles.panelCard}>
                <Skeleton width="45%" height={18} />
                <div style={{ marginTop: 14 }}>
                  <Skeleton variant="rect" height={170} />
                </div>
              </div>
              <div className={styles.panelCard}>
                <Skeleton width="45%" height={18} />
                <div style={{ marginTop: 14 }}>
                  <Skeleton variant="rect" height={170} />
                </div>
              </div>
            </div>
            <div className={styles.bottomGrid} style={{ marginTop: 20 }}>
              <div className={styles.panelCard}>
                <SkeletonTable rows={4} columns={4} />
              </div>
              <div className={styles.panelCard}>
                <SkeletonTable rows={4} columns={2} />
              </div>
            </div>
          </div>
        )}

        {d && (
        <>
        {/* 4 Stat Cards */}
        <div className={styles.statCardsGrid}>
          <StatCard
            title="Open disputes"
            icon="alertCircle"
            badgeText={
              d?.openDisputes?.metadata?.deltaToday !== undefined
                ? `+${d.openDisputes.metadata.deltaToday} today`
                : null
            }
            metric={d?.openDisputes}
            subtext={
              d?.openDisputes?.metadata?.highPriorityCount !== undefined
                ? `• ${d.openDisputes.metadata.highPriorityCount} flagged high priority`
                : null
            }
            subtextAlert={Boolean(d?.openDisputes?.metadata?.highPriorityCount > 0)}
          />

          <StatCard
            title="Appeals waiting"
            icon="clock"
            iconAlert
            badgeText={d?.appealsWaiting?.metadata?.urgent ? 'Urgent' : null}
            badgeType="danger"
            metric={d?.appealsWaiting}
            subtext="Awaiting secondary admin review"
          />

          <StatCard
            title="Reported content"
            icon="flag"
            metric={d?.reportedContent}
            subtext="Flagged by users or filters"
          />

          <StatCard
            title="Overdue bookings"
            icon="xCircle"
            iconAlert
            badgeText={
              (d?.overdueBookings?.value > 0 || d?.needsAttention?.overdueBookings?.count > 0)
                ? 'Requires action'
                : null
            }
            badgeType="danger"
            metric={d?.overdueBookings}
            subtext="Exceeded scheduled completion SLA"
          />
        </div>

        {/* Velocity Line Chart & Disputes by Reason Donut */}
        <div className={styles.twoColGrid}>
          {/* Velocity Line Chart */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div>
                <h2 className={styles.panelTitle}>Disputes raised vs resolved</h2>
                <p className={styles.panelSubtitle}>Trailing 30-day velocity metric</p>
              </div>
              {d?.disputesRaisedVsResolved?.available && (
                <div style={{ display: 'flex', alignItems: 'center', gap: 16 }}>
                  {d.disputesRaisedVsResolved.resolutionVelocityPct !== null && (
                    <span style={{ fontSize: '0.875rem', fontWeight: 700, color: '#16a34a' }}>
                      {d.disputesRaisedVsResolved.resolutionVelocityPct >= 0 ? '+' : ''}
                      {d.disputesRaisedVsResolved.resolutionVelocityPct}% resolution velocity
                    </span>
                  )}
                  {d.disputesRaisedVsResolved.avgResolutionHours !== null && (
                    <span style={{ fontSize: '0.75rem', color: '#64748b' }}>
                      Avg. time to resolution: <strong>{d.disputesRaisedVsResolved.avgResolutionHours} hrs</strong>
                    </span>
                  )}
                </div>
              )}
            </div>

            {d?.disputesRaisedVsResolved?.available ? (
              <LineChart series={d.disputesRaisedVsResolved.series} />
            ) : (
              <UnavailablePlaceholder
                source={d?.disputesRaisedVsResolved?.source}
                reason="Velocity data unavailable"
              />
            )}
          </div>

          {/* Disputes by Reason Donut */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div>
                <h2 className={styles.panelTitle}>Disputes by reason</h2>
                <p className={styles.panelSubtitle}>Root cause distribution over the current billing cycle</p>
              </div>
              <span style={{ fontSize: '0.6875rem', fontWeight: 600, color: '#64748b', textTransform: 'uppercase' }}>
                Categorized
              </span>
            </div>

            {d?.disputesByReason?.available ? (
              <>
                <DonutChart
                  distribution={d.disputesByReason.distribution}
                  totalCases={d.disputesByReason.totalCases}
                  centerLabel="TOTAL CASES"
                />
                {d.disputesByReason.highestFrictionCategory && (
                  <div
                    style={{
                      marginTop: 16,
                      paddingTop: 12,
                      borderTop: '1px solid #f1f5f9',
                      display: 'flex',
                      justifyContent: 'space-between',
                      fontSize: '0.75rem',
                    }}
                  >
                    <span style={{ color: '#64748b' }}>
                      Highest friction: <strong>{d.disputesByReason.highestFrictionCategory}</strong>
                    </span>
                    <Link to={areaPath(ADMIN_ROLES.ADMIN, 'disputes')} style={{ color: '#0f766e', textDecoration: 'none', fontWeight: 600 }}>
                      Categorization rules &rarr;
                    </Link>
                  </div>
                )}
              </>
            ) : (
              <UnavailablePlaceholder
                source={d?.disputesByReason?.source}
                reason="Dispute reasons unavailable"
              />
            )}
          </div>
        </div>

        {/* Recent Disputes & Needs Attention */}
        <div className={styles.twoColGrid}>
          {/* Recent Disputes Table */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div>
                <h2 className={styles.panelTitle}>Recent disputes</h2>
                <p className={styles.panelSubtitle}>Latest active dispute tickets submitted across regions</p>
              </div>
              <Link to={areaPath(ADMIN_ROLES.ADMIN, 'disputes')} style={{ color: '#0f766e', textDecoration: 'none', fontWeight: 600, fontSize: '0.8125rem' }}>
                View all disputes &rarr;
              </Link>
            </div>

            <div className={styles.tableContainer}>
              {d?.recentDisputes && d.recentDisputes.length > 0 ? (
                <table className={styles.table}>
                  <thead>
                    <tr>
                      <th>CASE ID</th>
                      <th>CUSTOMER</th>
                      <th>PROVIDER</th>
                      <th>REASON</th>
                      <th>STATUS</th>
                      <th>RAISED</th>
                    </tr>
                  </thead>
                  <tbody>
                    {d.recentDisputes.map((item) => (
                      <tr key={item.disputeId || item.caseId}>
                        <td style={{ fontWeight: 600, color: '#0f766e', whiteSpace: 'nowrap' }}>
                          <Link
                            to={
                              item.disputeId
                                ? areaPath(ADMIN_ROLES.ADMIN, `disputes/${encodeURIComponent(item.disputeId)}`)
                                : areaPath(ADMIN_ROLES.ADMIN, `disputes?q=${encodeURIComponent(item.caseId || '')}`)
                            }
                            style={{ color: '#0f766e', textDecoration: 'none' }}
                          >
                            #{item.caseId ? item.caseId.replace(/^#+/, '') : '0000'}
                          </Link>
                        </td>
                        <td>
                          <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                            <span className={`${styles.avatar} ${styles.avatarGreen}`}>
                              {item.customerName ? item.customerName.slice(0, 2).toUpperCase() : 'CU'}
                            </span>
                            <span>{item.customerName || 'Customer'}</span>
                          </div>
                        </td>
                        <td>{item.providerName || 'Provider'}</td>
                        <td style={{ color: '#475569' }}>{item.reason}</td>
                        <td>
                          <span
                            className={`${styles.chip} ${getStatusChipClass(item.status)}`}
                            style={{ whiteSpace: 'nowrap', display: 'inline-flex', alignItems: 'center' }}
                          >
                            {item.status ? item.status.replace(/_/g, ' ') : 'Open'}
                          </span>
                        </td>
                        <td style={{ color: '#64748b', fontSize: '0.75rem', whiteSpace: 'nowrap' }}>
                          {timeAgo(item.raisedAt)}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              ) : (
                <div style={{ padding: '24px 0', textAlign: 'center', color: '#94a3b8', fontSize: '0.875rem' }}>
                  No recent disputes recorded
                </div>
              )}
            </div>
          </div>

          {/* Needs Attention Queue */}
          <div className={styles.panelCard}>
            <div className={styles.panelHeader}>
              <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                <h2 className={styles.panelTitle}>Needs attention</h2>
                <span style={{ width: 8, height: 8, borderRadius: '50%', background: '#ef4444' }} />
              </div>
              <p className={styles.panelSubtitle}>High friction queue triggers awaiting resolution</p>
            </div>

            <div className={styles.queueList}>
              {/* Appeals waiting */}
              <Link
                to={areaPath(ADMIN_ROLES.ADMIN, 'disputes?status=APPEALED')}
                className={styles.queueItem}
              >
                <div className={styles.queueItemLeft}>
                  <div className={`${styles.queueIcon} ${styles.queueIconWarning}`}>
                    <Icon name="clock" size={16} />
                  </div>
                  <div>
                    <div className={styles.queueItemTitle}>Appeals waiting</div>
                    <div className={styles.queueItemSub}>
                      {d?.needsAttention?.appealsWaiting?.note || 'Awaiting secondary review'}
                    </div>
                  </div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <span className={styles.queueBadge}>
                    {d?.needsAttention?.appealsWaiting?.count ?? 0}
                  </span>
                  <span style={{ color: '#94a3b8' }}>&rarr;</span>
                </div>
              </Link>

              {/* Overdue bookings */}
              <Link
                to={areaPath(ADMIN_ROLES.ADMIN, 'overdue-bookings')}
                className={styles.queueItem}
              >
                <div className={styles.queueItemLeft}>
                  <div className={`${styles.queueIcon} ${styles.queueIconDanger}`}>
                    <Icon name="xCircle" size={16} />
                  </div>
                  <div>
                    <div className={styles.queueItemTitle}>Overdue bookings</div>
                    <div className={styles.queueItemSub} style={{ color: '#dc2626' }}>
                      {d?.needsAttention?.overdueBookings?.note || 'Action required'}
                    </div>
                  </div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <span className={styles.queueBadge} style={{ background: '#fee2e2', color: '#b91c1c' }}>
                    {d?.needsAttention?.overdueBookings?.count ?? 0}
                  </span>
                  <span style={{ color: '#94a3b8' }}>&rarr;</span>
                </div>
              </Link>

              {/* Late cases */}
              <Link
                to={areaPath(ADMIN_ROLES.ADMIN, 'late-cases')}
                className={styles.queueItem}
              >
                <div className={styles.queueItemLeft}>
                  <div className={`${styles.queueIcon} ${styles.queueIconWarning}`}>
                    <Icon name="calendar" size={16} />
                  </div>
                  <div>
                    <div className={styles.queueItemTitle}>Late cases</div>
                    <div className={styles.queueItemSub}>
                      {d?.needsAttention?.lateCases?.note || 'Breaching response SLA'}
                    </div>
                  </div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <span className={styles.queueBadge}>
                    {d?.needsAttention?.lateCases?.count ?? 0}
                  </span>
                  <span style={{ color: '#94a3b8' }}>&rarr;</span>
                </div>
              </Link>

              {/* Repeat cancellations */}
              <Link
                to={areaPath(ADMIN_ROLES.ADMIN, 'repeat-cancellations')}
                className={styles.queueItem}
              >
                <div className={styles.queueItemLeft}>
                  <div className={styles.queueIcon}>
                    <Icon name="xCircle" size={16} />
                  </div>
                  <div>
                    <div className={styles.queueItemTitle}>Repeat cancellations</div>
                    <div className={styles.queueItemSub}>
                      {d?.needsAttention?.repeatCancellations?.note || 'Provider review triggered'}
                    </div>
                  </div>
                </div>
                <div style={{ display: 'flex', alignItems: 'center', gap: 8 }}>
                  <span className={styles.queueBadge}>
                    {d?.needsAttention?.repeatCancellations?.count ?? 0}
                  </span>
                  <span style={{ color: '#94a3b8' }}>&rarr;</span>
                </div>
              </Link>

              {/* Automated Dispatch Health */}
              <div
                className={styles.queueItem}
                style={{ background: '#f0fdfa', borderColor: '#ccfbf1', cursor: 'default' }}
              >
                <div className={styles.queueItemLeft}>
                  <div className={`${styles.queueIcon} ${styles.queueIconSuccess}`}>
                    <Icon name="shield" size={16} />
                  </div>
                  <div>
                    <div className={styles.queueItemTitle} style={{ color: '#0f766e' }}>
                      Automated Dispatch
                    </div>
                    <div className={styles.queueItemSub} style={{ color: '#115e59' }}>
                      {d?.needsAttention?.automatedDispatch?.note || 'Active'}
                    </div>
                  </div>
                </div>
                <span style={{ width: 8, height: 8, borderRadius: '50%', background: '#10b981' }} />
              </div>
            </div>
          </div>
        </div>
        </>
        )}
      </div>
    </AdminPage>
  )
}
