import { useCallback, useEffect, useMemo, useState } from 'react'
import { Link, useSearchParams } from 'react-router-dom'

import { EmptyState, PageError, SkeletonTable, useToast } from '../../../shared/components/feedback'
import { Button, DataTable, Pagination } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { useAreaAccess } from '../../disputes-admin/access/useAdminAccess'
import { areaPath } from '../../disputes-admin/config/adminAreas'
import { useDebouncedValue } from '../../admin-announcements/hooks/useDebouncedValue'
import { DonutChart, TrendChart } from '../components/Charts'
import { AiScoreChip, ContentTypeCell, StatusChip } from '../components/Chips'
import { ExcerptCell } from '../components/Placeholder'
import {
  ADVISORY_BANNER,
  PAGE_SIZE,
  reasonLabel,
  scoreFilterOptions,
  SEARCH_MAX,
  STATUS_TABS,
  TYPE_FILTER_OPTIONS,
} from '../config/moderationConfig'
import {
  exportCsv,
  getInsights,
  getQueue,
  getStatusCount,
  isRequestCancelled,
} from '../services/moderationService'
import { parseApiError } from '../utils/errors'
import { downloadBlob } from '../utils/download'
import { formatDate, formatNumber, shortId } from '../utils/format'
import styles from '../moderation.module.css'

const TAB_KEYS = new Set(STATUS_TABS.map((t) => t.key))
const TYPE_VALUES = new Set(TYPE_FILTER_OPTIONS.map((o) => o.value))

/** Per-tab chart copy. The verb follows the active status so the cards read Reports / Hidden / Rejected. */
const INSIGHT_COPY = {
  PENDING: {
    reasonTitle: 'Reports by reason',
    reasonSubtitle: 'Breakdown of flagged incident classifications',
    reasonCentre: 'Reports',
    trendTitle: 'Reports per day',
    trendSubtitle: 'Daily flagged volume trend (past 14 days)',
  },
  HIDDEN: {
    reasonTitle: 'Hidden by reason',
    reasonSubtitle: 'Breakdown of enforced content classifications',
    reasonCentre: 'Hidden',
    trendTitle: 'Hidden per day',
    trendSubtitle: 'Daily hidden volume trend (past 14 days)',
  },
  REJECTED: {
    reasonTitle: 'Rejected by reason',
    reasonSubtitle: 'Breakdown of dismissed reports',
    reasonCentre: 'Rejected',
    trendTitle: 'Rejected per day',
    trendSubtitle: 'Daily rejected volume trend (past 14 days)',
  },
}

function readParams(params) {
  const status = TAB_KEYS.has(params.get('status') ?? '') ? params.get('status') : 'PENDING'
  const type = TYPE_VALUES.has(params.get('type') ?? '') ? params.get('type') ?? '' : ''
  // The score cut-off is a minScore in (0, 1] — validate the number, not a fixed set, since the thresholds-derived
  // options depend on the configured policy (F8).
  const rawScore = params.get('score') ?? ''
  const scoreNum = Number.parseFloat(rawScore)
  const score = Number.isFinite(scoreNum) && scoreNum > 0 && scoreNum <= 1 ? rawScore : ''
  const page = Math.max(1, Number.parseInt(params.get('page') ?? '1', 10) || 1)
  return { status, type, score, page, q: (params.get('q') ?? '').slice(0, SEARCH_MAX) }
}

export default function ReportedContentPage() {
  const { isViewOnly } = useAreaAccess() ?? {}
  const { area } = useAreaAccess() ?? {}
  const basePath = areaPath(area ?? 'MODERATOR', 'moderation/reported-content')
  const toast = useToast()
  const [params, setParams] = useSearchParams()
  const { status, type, score, page, q } = readParams(params)
  const [search, setSearch] = useState(q)
  const debounced = useDebouncedValue(search.trim(), 300)
  const [reloadKey, setReloadKey] = useState(0)
  const [result, setResult] = useState({ key: null, data: null, error: null })
  const [counts, setCounts] = useState({})
  const [insights, setInsights] = useState({ key: null, data: null })
  const [exporting, setExporting] = useState(false)

  const update = (changes) => {
    const next = { status, type, score, page, q, ...changes }
    const query = {}
    if (next.status && next.status !== 'PENDING') query.status = next.status
    if (next.q) query.q = next.q
    if (next.type) query.type = next.type
    if (next.score) query.score = next.score
    if (next.page > 1) query.page = String(next.page)
    setParams(query, { replace: true })
  }

  // Keep the debounced search in the URL (and reset to page 1 when it changes).
  useEffect(() => {
    setParams(
      (current) => {
        if ((current.get('q') ?? '') === debounced) return current
        const next = new URLSearchParams(current)
        if (debounced) next.set('q', debounced)
        else next.delete('q')
        next.delete('page')
        return next
      },
      { replace: true },
    )
  }, [debounced, setParams])

  const requestKey = `${status}|${type}|${score}|${page}|${q}|${reloadKey}`
  const loading = result.key !== requestKey

  // Instant refetch on any tab / filter / search / page change.
  useEffect(() => {
    const controller = new AbortController()
    getQueue(
      { status, type: type || undefined, minScore: score || undefined, search: q || undefined, page: page - 1, size: PAGE_SIZE },
      controller.signal,
    )
      .then((data) => setResult({ key: requestKey, data, error: null }))
      .catch((error) => {
        if (!isRequestCancelled(error)) setResult({ key: requestKey, data: null, error: parseApiError(error) })
      })
    return () => controller.abort()
  }, [status, type, score, q, page, requestKey])

  // Real pill counts per status, reflecting the active type/score/search filters.
  useEffect(() => {
    const controller = new AbortController()
    const filters = { type: type || undefined, minScore: score || undefined, search: q || undefined }
    Promise.all(STATUS_TABS.map((t) => getStatusCount(t.key, filters, controller.signal).catch(() => null))).then(
      (values) => {
        const map = {}
        STATUS_TABS.forEach((t, i) => {
          if (values[i] != null) map[t.key] = values[i]
        })
        setCounts(map)
      },
    )
    return () => controller.abort()
  }, [type, score, q, reloadKey])

  // Per-status insight charts (by-reason + 14-day trend) for the active tab. Refetched on every tab / filter / search
  // change and on manual refresh, with the same filters as the queue, so the charts always mirror the table. Page is
  // intentionally excluded — the charts describe the whole tab, not the current page.
  const insightsKey = `${status}|${type}|${score}|${q}|${reloadKey}`
  const insightsLoading = insights.key !== insightsKey
  useEffect(() => {
    const controller = new AbortController()
    getInsights(
      { status, type: type || undefined, minScore: score || undefined, search: q || undefined },
      controller.signal,
    )
      .then((data) => setInsights({ key: insightsKey, data }))
      .catch((error) => {
        if (!isRequestCancelled(error)) setInsights({ key: insightsKey, data: null })
      })
    return () => controller.abort()
  }, [status, type, score, q, insightsKey])

  // Refetch when the tab regains focus.
  const refresh = useCallback(() => setReloadKey((k) => k + 1), [])
  useEffect(() => {
    window.addEventListener('focus', refresh)
    return () => window.removeEventListener('focus', refresh)
  }, [refresh])

  const data = loading ? null : result.data
  const thresholds = result.data?.thresholds // authoritative AI thresholds from the backend (F8)
  const scoreOptions = scoreFilterOptions(thresholds)
  const total = data?.totalElements ?? 0
  const from = total === 0 ? 0 : (page - 1) * PAGE_SIZE + 1
  const to = Math.min(page * PAGE_SIZE, total)
  const filtered = Boolean(q || type || score)

  const copy = INSIGHT_COPY[status] ?? INSIGHT_COPY.PENDING
  const insightData = insightsLoading ? null : insights.data
  const reasonSegments = useMemo(
    () => (insightData?.byReason ?? []).map((r) => ({ label: reasonLabel(r.reason), value: r.count })),
    [insightData],
  )
  const trendPoints = useMemo(
    () =>
      (insightData?.perDay ?? []).map((p, index, arr) => ({
        label: index === arr.length - 1 ? 'Today' : `D${index + 1}`,
        title: p.day,
        value: p.count,
      })),
    [insightData],
  )

  const exportLog = async () => {
    setExporting(true)
    try {
      const { blob, filename, truncated } = await exportCsv({
        status,
        type: type || undefined,
        minScore: score || undefined,
        search: q || undefined,
      })
      downloadBlob(blob, filename)
      toast[truncated ? 'warning' : 'success'](
        truncated ? `Exported ${filename}. Note: export capped at the maximum row limit.` : `Exported ${filename}.`,
      )
    } catch (error) {
      toast.error(parseApiError(error).message)
    } finally {
      setExporting(false)
    }
  }

  const clearFilters = () => {
    setSearch('')
    update({ q: '', type: '', score: '', page: 1 })
  }

  const columns = (() => {
    const base = [
      { key: 'contentType', header: 'Content type', render: (v) => <ContentTypeCell type={v} /> },
      { key: 'content', header: 'Excerpt', render: (_, r) => <ExcerptCell content={r.content} /> },
      { key: 'reporterId', header: 'Reported by', render: (v) => <span title={v}>{shortId(v)}</span> },
      { key: 'reason', header: 'Reason', render: (v) => v ?? '—' },
    ]
    if (status === 'PENDING') {
      return [
        ...base,
        { key: 'aiScore', header: 'AI score', render: (v) => <AiScoreChip score={v} thresholds={thresholds} /> },
        { key: 'status', header: 'Status', render: (v) => <StatusChip status={v} /> },
        {
          key: 'id',
          header: 'Action',
          render: (_, r) => (
            <Link to={`${basePath}/${r.id}`} className="shared-btn shared-btn--outline shared-btn--small">
              Review →
            </Link>
          ),
        },
      ]
    }
    const who = status === 'HIDDEN' ? 'Hidden by' : 'Rejected by'
    const when = status === 'HIDDEN' ? 'Hidden on' : 'Rejected on'
    return [
      ...base,
      { key: 'decisionBy', header: who, render: (v) => <span title={v}>{shortId(v)}</span> },
      { key: 'decisionAt', header: when, render: (v) => formatDate(v) },
      {
        key: 'id',
        header: 'Action',
        render: (_, r) => (
          <Link to={`${basePath}/${r.id}`} className="shared-btn shared-btn--outline shared-btn--small">
            View
          </Link>
        ),
      },
    ]
  })()

  const columnCount = columns.length

  return (
    <AdminPage
      title="Reported content"
      subtitle="Review flagged messages, reviews, profiles, and listings with AI moderation scoring."
      breadcrumbs={['Moderation', 'Reported content']}
      actions={
        <Button variant="outline" onClick={exportLog} loading={exporting} disabled={exporting} icon={<Icon name="fileText" size={15} />}>
          Export Log
        </Button>
      }
      plain
    >
      {/* Status tabs — identical switcher, identical position on every tab (Pending / Hidden / Rejected). */}
      <div className={styles.tabs} role="tablist" aria-label="Report status">
        {STATUS_TABS.map((t) => {
          const activeTab = t.key === status
          return (
            <button
              key={t.key}
              type="button"
              role="tab"
              aria-selected={activeTab}
              className={`${styles.tab} ${activeTab ? styles.tabActive : ''}`}
              onClick={() => update({ status: t.key, page: 1 })}
            >
              {t.label}
              {counts[t.key] != null && <span className={styles.tabCount}>{formatNumber(counts[t.key])}</span>}
            </button>
          )
        })}
      </div>

      {/* Per-tab insight cards — real MongoDB aggregates for the active tab (by reason + 14-day trend), refetched on
          every tab / filter / search change so they always mirror the table below. Empty tabs render an honest empty
          state, never fabricated figures. */}
      <div className={styles.twoCol}>
        <section className={styles.card} aria-label={copy.trendTitle}>
          <div className={styles.cardHead}>
            <div>
              <h2 className={styles.cardTitle}>{copy.trendTitle}</h2>
              <p className={styles.cardSubtitle}>{copy.trendSubtitle}</p>
            </div>
          </div>
          {insightsLoading ? (
            <div className={styles.chartSkeleton} aria-hidden="true" />
          ) : (
            <TrendChart points={trendPoints} summary={`${copy.trendTitle} over the last 14 days`} />
          )}
        </section>
        <section className={styles.card} aria-label={copy.reasonTitle}>
          <div className={styles.cardHead}>
            <div>
              <h2 className={styles.cardTitle}>{copy.reasonTitle}</h2>
              <p className={styles.cardSubtitle}>{copy.reasonSubtitle}</p>
            </div>
          </div>
          {insightsLoading ? (
            <div className={styles.chartSkeleton} aria-hidden="true" />
          ) : (
            <DonutChart segments={reasonSegments} centreLabel={copy.reasonCentre} summary={copy.reasonTitle} />
          )}
        </section>
      </div>

      <section className={styles.card} aria-label="Reported content">
        <div className={styles.filterBar}>
          <label className={styles.searchBox}>
            <Icon name="eye" size={15} />
            <span className="fb-sr-only">Search content reference, reporter ID, or reason</span>
            <input
              type="search"
              value={search}
              maxLength={SEARCH_MAX}
              placeholder="Search content ref, reporter ID, or reason…"
              onChange={(event) => setSearch(event.target.value)}
            />
          </label>
          <span className="fb-sr-only" id="mod-type-label">
            Content type
          </span>
          <select
            aria-labelledby="mod-type-label"
            className={styles.filterSelect}
            value={type}
            onChange={(event) => update({ type: event.target.value, page: 1 })}
          >
            {TYPE_FILTER_OPTIONS.map((o) => (
              <option key={o.value || 'all'} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>
          <span className="fb-sr-only" id="mod-score-label">
            AI score
          </span>
          <select
            aria-labelledby="mod-score-label"
            className={styles.filterSelect}
            value={score}
            onChange={(event) => update({ score: event.target.value, page: 1 })}
          >
            {scoreOptions.map((o) => (
              <option key={o.value || 'all'} value={o.value}>
                {o.label}
              </option>
            ))}
          </select>
          {isViewOnly && <span className={styles.viewOnlyTag}>View only</span>}
        </div>

        {result.error && !loading ? (
          <PageError
            statusCode={result.error.status}
            title="Reported content could not be loaded"
            message={result.error.message}
            onRetry={refresh}
          />
        ) : (
          <DataTable
            columns={columns}
            data={data?.content ?? []}
            loading={loading}
            loadingContent={<SkeletonTable rows={PAGE_SIZE} columns={columnCount} />}
            emptyContent={
              <EmptyState
                variant={filtered ? 'search' : 'default'}
                title={filtered ? 'No reports match' : `No ${status.toLowerCase()} reports`}
                message={
                  filtered ? 'Try another search or clear the filters.' : 'Reports in this status will appear here.'
                }
                actionLabel={filtered ? 'Clear filters' : undefined}
                onAction={filtered ? clearFilters : undefined}
                compact
              />
            }
          />
        )}

        {!result.error && total > 0 && (
          <div className={styles.paginationRow}>
            <p className={styles.subtle} aria-live="polite">
              Showing {formatNumber(from)} to {formatNumber(to)} of {formatNumber(total)} {status.toLowerCase()} reports
            </p>
            <Pagination
              currentPage={page}
              totalPages={data?.totalPages ?? 1}
              onPageChange={(next) => update({ page: next })}
              disabled={loading}
            />
          </div>
        )}
      </section>

      <p className={styles.advisoryBanner}>
        <Icon name="alertCircle" size={16} />
        {ADVISORY_BANNER}
      </p>
    </AdminPage>
  )
}
