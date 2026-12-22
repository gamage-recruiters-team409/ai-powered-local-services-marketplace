import { useEffect, useState } from 'react'
import { Link, useLocation, useSearchParams } from 'react-router-dom'

import { Badge, DataTable, Pagination } from '../../../../shared/components/forms'
import { EmptyState } from '../../../../shared/components/feedback'
import { AdminPage } from '../../../../shared/layouts/admin'

import CompletionIcon from '../../components/CompletionIcons'
import { StarRatingDisplay } from '../../components/StarRating'
import { moderationApi } from '../../api'
import { formatShortDate } from '../../utils/completionUtils'
import {
  DATE_OPTIONS,
  MODERATION_CHANGED_EVENT,
  QUEUE_TABS,
  RATING_OPTIONS,
  SOURCE_OPTIONS,
  dateFrom,
  excerpt,
  formatScore,
  moderationErrorMessage,
  riskLevel,
  sourceLabel,
  sourceVariant,
} from '../../utils/moderationUtils'

const PAGE_SIZE = 10
const SEARCH_DELAY_MS = 400

const EMPTY = {
  PENDING: { title: 'All caught up!', message: 'There are no reviews waiting for a decision.' },
  REMOVED: { title: 'No removed reviews', message: 'Reviews removed by a moderator are listed here.' },
  RESOLVED: { title: 'No resolved reviews', message: 'Reviews published or kept after a decision are listed here.' },
}

/** Table columns; queueSearch is passed to the detail page so "Back to queue" keeps the tab and filters. */
const columns = (queueSearch) => [
  {
    key: 'comment',
    header: 'Review',
    render: (_, review) => (
      <div className="rm-review-cell">
        <span className="rm-excerpt">{review.comment ? `“${excerpt(review.comment, 60)}”` : <em>No comment</em>}</span>
        <StarRatingDisplay value={review.rating} size={14} />
      </div>
    ),
  },
  { key: 'providerName', header: 'Provider', render: (value) => value ?? '—' },
  {
    key: 'source',
    header: 'Source',
    render: (value, review) => (
      <span className="rm-badges">
        <Badge variant={sourceVariant(value)} size="small">{sourceLabel(value)}</Badge>
        {review.openReportCount > 0 && value !== 'USER_REPORT' && (
          <Badge variant="warning" size="small">{review.openReportCount} {review.openReportCount === 1 ? 'report' : 'reports'}</Badge>
        )}
      </span>
    ),
  },
  {
    key: 'aiRiskScore',
    header: 'AI score',
    render: (value) => <span className={`rm-score rm-score--${riskLevel(value)}`}>{formatScore(value)}</span>,
  },
  { key: 'createdAt', header: 'Date', render: (value) => formatShortDate(value) },
  {
    key: 'id',
    header: <span className="sr-only">Open</span>,
    render: (value, review) => (
      <Link
        className="rm-open-btn"
        to={value}
        state={{ queueSearch }}
        aria-label={`Review by ${review.customerName ?? 'customer'}`}
      >
        Review <CompletionIcon name="chevronRight" size={16} />
      </Link>
    ),
  },
]

/**
 * S14 – Reviews_Admin_ModerationQueue (/admin/moderator/moderation/reviews).
 * Tabs Pending / Removed / Resolved with counts, filters Source / Rating / Date and a search on the review text
 * or the provider / customer name. Tab, filters and page are kept in the URL, so "Back to queue" returns to them.
 */
export default function ModerationQueuePage({ api = moderationApi }) {
  const [params, setParams] = useSearchParams()
  const location = useLocation()
  // Bumped when a decision or an undo happened elsewhere (toast "Undo"), so the list and counts reload
  const [version, setVersion] = useState(0)
  const tab = QUEUE_TABS.some((t) => t.value === params.get('tab')) ? params.get('tab') : 'PENDING'
  const source = SOURCE_OPTIONS.some((o) => o.value === params.get('source')) ? params.get('source') : 'ALL'
  const rating = RATING_OPTIONS.some((o) => o.value && o.value === params.get('rating')) ? params.get('rating') : ''
  const days = DATE_OPTIONS.some((o) => o.value && o.value === params.get('days')) ? params.get('days') : ''
  const q = params.get('q') ?? ''
  const page = Math.max(0, Number.parseInt(params.get('page') ?? '0', 10) || 0)

  const [search, setSearch] = useState(q)
  const requestKey = JSON.stringify({ tab, source, rating, days, q, page, version })
  const countsKey = JSON.stringify({ source, rating, days, q, version })
  // Result of the last finished request; loading = no result yet for the current tab, filters and page
  const [result, setResult] = useState({ key: null, data: null, error: null })
  const [counts, setCounts] = useState({ key: null, data: null })

  const change = (next) => {
    const merged = { tab, source, rating, days, q, page: 0, ...next }
    const clean = Object.entries(merged).filter(([key, value]) =>
      value !== '' && value !== 0 && !(key === 'tab' && value === 'PENDING') && !(key === 'source' && value === 'ALL'))
    setParams(Object.fromEntries(clean.map(([key, value]) => [key, String(value)])))
  }

  useEffect(() => {
    const reload = () => setVersion((v) => v + 1)
    window.addEventListener(MODERATION_CHANGED_EVENT, reload)
    return () => window.removeEventListener(MODERATION_CHANGED_EVENT, reload)
  }, [])

  // Search: applied shortly after typing stops (first page; the other filters stay)
  useEffect(() => {
    const text = search.trim()
    if (text === q) return undefined
    const timer = setTimeout(() => {
      setParams((current) => {
        const next = new URLSearchParams(current)
        if (text) next.set('q', text)
        else next.delete('q')
        next.delete('page')
        return next
      })
    }, SEARCH_DELAY_MS)
    return () => clearTimeout(timer)
  }, [search, q, setParams])

  useEffect(() => {
    let active = true
    const filters = { source, rating, from: dateFrom(days), q }
    api
      .getQueue({ tab, ...filters, page, size: PAGE_SIZE })
      .then((data) => active && setResult({ key: requestKey, data, error: null }))
      .catch((error) => active && setResult({ key: requestKey, data: null, error: moderationErrorMessage(error) }))
    return () => {
      active = false
    }
  }, [api, tab, source, rating, days, q, page, requestKey])

  useEffect(() => {
    let active = true
    api
      .getQueueCounts?.({ source, rating, from: dateFrom(days), q })
      .then((data) => active && setCounts({ key: countsKey, data }))
      .catch(() => active && setCounts({ key: countsKey, data: null }))
    return () => {
      active = false
    }
  }, [api, source, rating, days, q, countsKey])

  const loading = result.key !== requestKey
  const state = { loading, error: loading ? null : result.error, data: loading ? null : result.data }

  const filterSelect = (label, value, options, key) => (
    <label className="rm-filter">
      <span className="sr-only">{label}</span>
      {key === 'source' && <CompletionIcon name="filter" size={16} />}
      <select value={value} onChange={(event) => change({ [key]: event.target.value })} aria-label={label}>
        {options.map((option) => <option key={option.value} value={option.value}>{option.label}</option>)}
      </select>
    </label>
  )

  return (
    <AdminPage
      title="Review Moderation"
      subtitle="System-flagged reviews (rule checks and AI score) and reviews reported by users, waiting for a decision."
      breadcrumbs={['Moderation', 'Review moderation']}
      plain
    >
      <p className="rm-banner">
        <CompletionIcon name="info" size={18} />
        <span>
          <strong>Pending</strong> lists reviews held by the rule checks or the AI score and published reviews reported
          by users. A moderator always makes the final decision (BR-016).
        </span>
      </p>

      <div className="rm-tabs" role="tablist" aria-label="Queue">
        {QUEUE_TABS.map((option) => (
          <button
            key={option.value}
            type="button"
            role="tab"
            aria-selected={tab === option.value}
            className={tab === option.value ? 'rm-tab rm-tab--active' : 'rm-tab'}
            onClick={() => change({ tab: option.value })}
          >
            {option.label}
            {counts.key === countsKey && counts.data && (
              <span className="rm-tab-count">{counts.data[option.count] ?? 0}</span>
            )}
          </button>
        ))}
      </div>

      <div className="rm-toolbar">
        {filterSelect('Source', source, SOURCE_OPTIONS, 'source')}
        {filterSelect('Rating', rating, RATING_OPTIONS, 'rating')}
        {filterSelect('Date', days, DATE_OPTIONS, 'days')}
        <label className="rm-search">
          <CompletionIcon name="search" size={18} />
          <span className="sr-only">Search reviews or providers</span>
          <input
            type="search"
            value={search}
            maxLength={100}
            placeholder="Search reviews or providers"
            onChange={(event) => setSearch(event.target.value)}
          />
        </label>
      </div>

      <DataTable
        columns={columns(location.search)}
        data={state.data?.content ?? []}
        getRowId={(review) => review.id}
        loading={state.loading}
        error={state.error}
        emptyContent={<EmptyState title={EMPTY[tab].title} message={EMPTY[tab].message} />}
        pagination={
          (state.data?.totalElements ?? 0) > 0 ? (
            <div className="rm-pagination">
              <span className="rm-muted">
                Showing {page * PAGE_SIZE + 1}–{Math.min((page + 1) * PAGE_SIZE, state.data.totalElements)} of {state.data.totalElements}
              </span>
              {state.data.totalPages > 1 && (
                <Pagination currentPage={page + 1} totalPages={state.data.totalPages} onPageChange={(next) => change({ page: next - 1 })} />
              )}
            </div>
          ) : null
        }
      />
    </AdminPage>
  )
}
