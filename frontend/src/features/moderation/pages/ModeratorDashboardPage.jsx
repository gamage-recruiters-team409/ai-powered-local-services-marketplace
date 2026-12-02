import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link } from 'react-router-dom'

import { PageError } from '../../../shared/components/feedback'
import { Button, DataTable } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { areaPath } from '../../disputes-admin/config/adminAreas'
import { useAreaAccess } from '../../disputes-admin/access/useAdminAccess'
import { DonutChart, TrendChart } from '../components/Charts'
import { AiScoreChip, ContentTypeCell, StatusChip } from '../components/Chips'
import { ExcerptCell } from '../components/Placeholder'
import { StatCards } from '../components/StatCards'
import { getDashboard, isRequestCancelled } from '../services/moderationService'
import { parseApiError } from '../utils/errors'
import { formatDate } from '../utils/format'
import styles from '../moderation.module.css'

const REASON_LABELS = {
  ABUSIVE: 'Abusive language',
  HARASSMENT: 'Harassment',
  SPAM: 'Spam',
  FRAUD: 'Fraud / Scam',
  OFF_PLATFORM: 'Off-platform',
  CONTACT_DETAILS: 'Contact details',
  OTHER: 'Other',
  UNSPECIFIED: 'Unspecified',
}

function reasonLabel(code) {
  return REASON_LABELS[code] ?? code ?? 'Unspecified'
}

export default function ModeratorDashboardPage() {
  const { area } = useAreaAccess() ?? {}
  const basePath = areaPath(area ?? 'MODERATOR', 'moderation/reported-content')
  const [reloadKey, setReloadKey] = useState(0)
  const [result, setResult] = useState({ key: null, data: null, error: null, at: null })
  const loading = result.key !== reloadKey

  useEffect(() => {
    const controller = new AbortController()
    getDashboard(controller.signal)
      .then((data) => setResult({ key: reloadKey, data, error: null, at: new Date() }))
      .catch((error) => {
        if (!isRequestCancelled(error)) setResult({ key: reloadKey, data: null, error: parseApiError(error), at: null })
      })
    return () => controller.abort()
  }, [reloadKey])

  // Refetch when the tab regains focus so the dashboard stays current without a manual refresh.
  const refresh = useCallback(() => setReloadKey((k) => k + 1), [])
  useEffect(() => {
    window.addEventListener('focus', refresh)
    return () => window.removeEventListener('focus', refresh)
  }, [refresh])

  const d = loading ? null : result.data

  const reasonSegments = useMemo(
    () => (d?.reportsByReason ?? []).map((r) => ({ label: reasonLabel(r.reason), value: r.count })),
    [d],
  )
  const trendPoints = useMemo(
    () =>
      (d?.reportsPerDay ?? []).map((p, index, arr) => ({
        label: index === arr.length - 1 ? 'Today' : `D${index + 1}`,
        title: p.day,
        value: p.count,
      })),
    [d],
  )

  const thresholds = d?.thresholds // authoritative AI thresholds from the backend (F8)
  const columns = useMemo(
    () => [
      { key: 'contentType', header: 'Content type', render: (v) => <ContentTypeCell type={v} /> },
      {
        key: 'content',
        header: 'Snippet excerpt',
        render: (_, r) => <ExcerptCell content={r.content} max={64} />,
      },
      { key: 'reason', header: 'Reason', render: (v) => reasonLabel(v) },
      { key: 'aiScore', header: 'AI risk', render: (v) => <AiScoreChip score={v} thresholds={thresholds} /> },
      { key: 'status', header: 'Status', render: (v) => <StatusChip status={v} /> },
      { key: 'createdAt', header: 'Reported', render: (v) => formatDate(v) },
      {
        key: 'id',
        header: 'Action',
        render: (_, r) => (
          <Link to={`${basePath}/${r.id}`} className="shared-btn shared-btn--outline shared-btn--small">
            Review →
          </Link>
        ),
      },
    ],
    [basePath, thresholds],
  )

  const lastUpdated = result.at
    ? result.at.toLocaleTimeString('en-US', { hour: 'numeric', minute: '2-digit' })
    : null

  return (
    <AdminPage
      title="Dashboard"
      subtitle="Overview of the moderation queue, AI detection telemetry, and reported activity."
      actions={
        <Button variant="outline" onClick={refresh} loading={loading} icon={<Icon name="switch" size={15} />}>
          Refresh
        </Button>
      }
      plain
    >
      {lastUpdated && (
        <p className={styles.subtle} style={{ marginTop: '-6px', marginBottom: 14 }}>
          Last updated: {lastUpdated}
        </p>
      )}

      {result.error ? (
        <section className={styles.card}>
          <PageError
            statusCode={result.error.status}
            title="Dashboard could not be loaded"
            message={result.error.message}
            onRetry={refresh}
          />
        </section>
      ) : (
        <>
          <StatCards
            loading={loading}
            cards={[
              { label: 'Pending reports', value: d?.pendingCount, icon: 'flag', tone: 'danger', foot: 'Awaiting moderator triage' },
              { label: 'Flagged by AI', value: d?.flaggedByAi, icon: 'alertCircle', foot: 'Scored at or above the flag threshold' },
              { label: 'Hidden this week', value: d?.hiddenThisWeek, icon: 'eye', foot: 'Actioned and taken down' },
              { label: 'Rejected this week', value: d?.rejectedThisWeek, icon: 'check', foot: 'Reports not upheld' },
            ]}
          />

          <div className={styles.twoCol}>
            <section className={styles.card} aria-labelledby="dash-trend">
              <div className={styles.cardHead}>
                <div>
                  <h2 id="dash-trend" className={styles.cardTitle}>
                    Reports per day
                  </h2>
                  <p className={styles.cardSubtitle}>Daily report submission trend over the last 14 days</p>
                </div>
              </div>
              {loading ? (
                <div className={styles.chartSkeleton} aria-hidden="true" />
              ) : (
                <TrendChart points={trendPoints} summary="Reports submitted per day over the last 14 days" />
              )}
            </section>

            <section className={styles.card} aria-labelledby="dash-reason">
              <div className={styles.cardHead}>
                <div>
                  <h2 id="dash-reason" className={styles.cardTitle}>
                    Reports by reason
                  </h2>
                  <p className={styles.cardSubtitle}>Active categorization</p>
                </div>
              </div>
              {loading ? (
                <div className={styles.chartSkeleton} aria-hidden="true" />
              ) : (
                <DonutChart segments={reasonSegments} centreLabel="Reports" summary="Reports by reason" />
              )}
            </section>
          </div>

          <section className={styles.card} aria-labelledby="dash-latest">
            <div className={styles.cardHead}>
              <div>
                <h2 id="dash-latest" className={styles.cardTitle}>
                  Latest pending reports
                </h2>
                <p className={styles.cardSubtitle}>Unreviewed submissions requiring moderator action</p>
              </div>
              <Link to={basePath} className="shared-btn shared-btn--outline shared-btn--small">
                View all
              </Link>
            </div>
            <DataTable
              columns={columns}
              data={d?.latestPending ?? []}
              loading={loading}
              emptyMessage="No pending reports right now."
            />
          </section>

          <p className={styles.advisoryBanner}>
            <Icon name="alertCircle" size={16} />
            AI scores are advisory. A Moderator makes the final decision.
          </p>
        </>
      )}
    </AdminPage>
  )
}
