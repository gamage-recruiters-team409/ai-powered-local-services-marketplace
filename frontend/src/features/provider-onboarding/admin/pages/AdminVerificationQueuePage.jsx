import { useEffect, useMemo, useState } from 'react'
import { useNavigate } from 'react-router-dom'

import { AdminPage } from '../../../../shared/layouts/admin/AdminPage'
import Badge from '../../../../shared/components/forms/Badge'
import Button from '../../../../shared/components/forms/Button'
import DataTable from '../../../../shared/components/forms/DataTable'
import Input from '../../../../shared/components/forms/Input'
import Pagination from '../../../../shared/components/forms/Pagination'
import Select from '../../../../shared/components/forms/Select'
import PageLoader from '../../../../shared/components/feedback/PageLoader'

import {
  ADMIN_ROLES,
  areaPath,
} from '../../../disputes-admin/config/adminAreas'
import { useAreaAccess } from '../../../disputes-admin/access/useAdminAccess'

import { getAdminVerificationReviewQueue } from '../../services/adminVerificationApi'
import { getProviderCategories } from '../../services/providerProfileApi'

import {
  PAGE_SIZE,
  STATUS_LABELS,
  STATUS_VARIANTS,
  buildCategoryNameMap,
  countReviewStatuses,
  filterAndSortReviewQueue,
  formatCategoryNames,
  formatSubmittedDate,
} from '../utils/adminVerificationQueueUtils'

import styles from '../styles/adminVerificationQueue.module.css'

const QUEUE_PATH = areaPath(ADMIN_ROLES.ADMIN, 'provider-verification')

const STATUS_OPTIONS = [
  { value: 'ALL', label: 'All statuses' },
  { value: 'SUBMITTED', label: 'Submitted' },
  { value: 'UNDER_REVIEW', label: 'Under review' },
  { value: 'RESUBMISSION_REQUESTED', label: 'Resubmission requested' },
  { value: 'APPROVED', label: 'Approved' },
  { value: 'REJECTED', label: 'Rejected' },
]

const PROVIDER_TYPE_OPTIONS = [
  { value: 'ALL', label: 'All provider types' },
  { value: 'INDIVIDUAL', label: 'Individual' },
  { value: 'BUSINESS', label: 'Business' },
]

const SORT_OPTIONS = [
  { value: 'NEWEST', label: 'Newest first' },
  { value: 'OLDEST', label: 'Oldest first' },
  { value: 'NAME_ASC', label: 'Provider A–Z' },
  { value: 'NAME_DESC', label: 'Provider Z–A' },
]

const SUMMARY_CARDS = [
  { status: 'SUBMITTED', label: 'Submitted', iconClass: 'iconSubmitted' },
  { status: 'UNDER_REVIEW', label: 'Under review', iconClass: 'iconReview' },
  {
    status: 'RESUBMISSION_REQUESTED',
    label: 'Resubmission requested',
    iconClass: 'iconResubmission',
  },
  { status: 'APPROVED', label: 'Approved', iconClass: 'iconApproved' },
]

// Inline SVG avoids introducing a new dependency to the shared frontend.
function SummaryStatusIcon({ status }) {
  const paths = {
    SUBMITTED: (
      <>
        <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8Z" />
        <path d="M14 2v6h6" />
        <path d="M8 13h8M8 17h5" />
      </>
    ),
    UNDER_REVIEW: (
      <>
        <circle cx="11" cy="11" r="7" />
        <path d="m20 20-4-4M8 11l2 2 4-4" />
      </>
    ),
    RESUBMISSION_REQUESTED: (
      <>
        <path d="M20 7v5h-5M4 17v-5h5" />
        <path d="M6.3 9A7 7 0 0 1 18 7l2 5M4 12l2 5a7 7 0 0 0 11.7-2" />
      </>
    ),
    APPROVED: (
      <>
        <path d="m9 12 2 2 4-4" />
        <path d="M12 2 14.5 4.2l3.3-.2.9 3.2L22 9l-1.3 3 1.3 3-3.3 1.8-.9 3.2-3.3-.2L12 22l-2.5-2.2-3.3.2-.9-3.2L2 15l1.3-3L2 9l3.3-1.8.9-3.2 3.3.2Z" />
      </>
    ),
  }

  return (
    <svg
      aria-hidden="true"
      viewBox="0 0 24 24"
      width="22"
      height="22"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.8"
      strokeLinecap="round"
      strokeLinejoin="round"
    >
      {paths[status] || paths.SUBMITTED}
    </svg>
  )
}

export default function AdminVerificationQueuePage() {
  const navigate = useNavigate()
  const { canEdit } = useAreaAccess()

  const [records, setRecords] = useState([])
  const [categoryNames, setCategoryNames] = useState(new Map())
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [refreshKey, setRefreshKey] = useState(0)

  const [search, setSearch] = useState('')
  const [status, setStatus] = useState('ALL')
  const [providerType, setProviderType] = useState('ALL')
  const [sort, setSort] = useState('NEWEST')
  const [page, setPage] = useState(1)

  useEffect(() => {
    const controller = new AbortController()

    async function loadQueue() {
      setLoading(true)
      setError('')

      try {
        const response = await getAdminVerificationReviewQueue({
          signal: controller.signal,
        })

        if (!controller.signal.aborted) {
          if (!Array.isArray(response)) {
            throw new Error('Unexpected verification queue response')
          }

          setRecords(response)
        }
      } catch (loadError) {
        if (!controller.signal.aborted) {
          setError(
            loadError?.message || 'Unable to load provider verifications.',
          )
        }
      } finally {
        if (!controller.signal.aborted) {
          setLoading(false)
        }
      }
    }

    async function loadCategories() {
      try {
        const response = await getProviderCategories()

        if (!controller.signal.aborted) {
          setCategoryNames(buildCategoryNameMap(response))
        }
      } catch {
        // Category-name availability must not prevent reviewing cases.
        // Missing names are displayed explicitly without inventing data.
      }
    }

    loadQueue()
    loadCategories()

    return () => controller.abort()
  }, [refreshKey])

  const counts = useMemo(
    () => countReviewStatuses(records),
    [records],
  )

  const filteredRecords = useMemo(
    () => filterAndSortReviewQueue(records, {
      search,
      status,
      providerType,
      sort,
    }),
    [records, search, status, providerType, sort],
  )

  const totalPages = Math.max(
    1,
    Math.ceil(filteredRecords.length / PAGE_SIZE),
  )

  const currentPage = Math.min(page, totalPages)
  const firstIndex = (currentPage - 1) * PAGE_SIZE
  const visibleRecords = filteredRecords.slice(
    firstIndex,
    firstIndex + PAGE_SIZE,
  )

  const changeSearch = (value) => {
    setSearch(value)
    setPage(1)
  }

  const changeStatus = (value) => {
    setStatus(value)
    setPage(1)
  }

  const changeProviderType = (value) => {
    setProviderType(value)
    setPage(1)
  }

  const changeSort = (value) => {
    setSort(value)
    setPage(1)
  }

  const openCase = (providerId) => {
    if (!providerId) return
    navigate(`${QUEUE_PATH}/${encodeURIComponent(providerId)}`)
  }

  const columns = [
    {
      key: 'provider',
      header: 'Provider',
      render: (_, record) => (
        <div className={styles.providerCell}>
          <strong>{record.displayName || 'Provider unavailable'}</strong>
          <span>{record.email || 'Email unavailable'}</span>
        </div>
      ),
    },
    {
      key: 'providerType',
      header: 'Provider type',
      render: (value) => {
        if (value === 'INDIVIDUAL') return 'Individual'
        if (value === 'BUSINESS') return 'Business'
        return '—'
      },
    },
    {
      key: 'submittedAt',
      header: 'Submitted date',
      render: (value) => formatSubmittedDate(value),
    },
    {
      key: 'categoryIds',
      header: 'Service category',
      render: (value) => (
        <span className={styles.categories}>
          {formatCategoryNames(value, categoryNames)}
        </span>
      ),
    },
    {
      key: 'status',
      header: 'Verification status',
      render: (value) => (
        <Badge
          size="small"
          variant={STATUS_VARIANTS[value] || 'neutral'}
        >
          {STATUS_LABELS[value] || value || 'Unknown'}
        </Badge>
      ),
    },
    {
      key: 'action',
      header: 'Action',
      render: (_, record) => {
        const continuingReview =
          canEdit && record.status === 'UNDER_REVIEW'

        return (
          <Button
            variant="secondary"
            size="small"
            className={styles.viewButton}
            disabled={!record.providerId}
            onClick={() => openCase(record.providerId)}
          >
            {continuingReview ? 'Continue review' : 'View'}
          </Button>
        )
      },
    },
  ]

  const toolbar = (
    <div className={styles.toolbar}>
      <div className={styles.searchField}>
        <Input
          aria-label="Search provider by name or email"
          placeholder="Search provider by name or email"
          value={search}
          onChange={(event) => changeSearch(event.target.value)}
        />
      </div>

      <Select
        aria-label="Filter by status"
        options={STATUS_OPTIONS}
        value={status}
        onChange={(event) => changeStatus(event.target.value)}
      />

      <Select
        aria-label="Filter by provider type"
        options={PROVIDER_TYPE_OPTIONS}
        value={providerType}
        onChange={(event) => changeProviderType(event.target.value)}
      />

      <Select
        aria-label="Sort verification cases"
        options={SORT_OPTIONS}
        value={sort}
        onChange={(event) => changeSort(event.target.value)}
      />
    </div>
  )

  const showingStart = filteredRecords.length === 0
    ? 0
    : firstIndex + 1

  const showingEnd = Math.min(
    firstIndex + PAGE_SIZE,
    filteredRecords.length,
  )

  return (
    <AdminPage
      title="Provider verification"
      subtitle="Review and manage submitted provider verification cases."
      breadcrumbs={['Admin', 'Provider Verification']}
      plain
      actions={
        <Button
          variant="secondary"
          size="small"
          loading={loading}
          onClick={() => setRefreshKey((value) => value + 1)}
        >
          Refresh
        </Button>
      }
    >
      <div className={styles.pageContent}>
        <div className={styles.summaryGrid}>
          {SUMMARY_CARDS.map((card) => (
            <div
              key={card.status}
              className={styles.summaryCard}
              data-testid={`summary-${card.status.toLowerCase()}`}
            >
              <div className={styles.summaryHeading}>
                <span className={styles.summaryLabel}>
                  {card.label}
                </span>
                <span
                  className={`${styles.summaryIcon} ${styles[card.iconClass]}`}
                >
                  <SummaryStatusIcon status={card.status} />
                </span>
              </div>
              <strong className={styles.summaryValue}>
                {loading ? '—' : (counts[card.status] ?? 0)}
              </strong>
            </div>
          ))}
        </div>

        <DataTable
          className={styles.queueTable}
          columns={columns}
          data={visibleRecords}
          getRowId={(record) => record.providerId}
          toolbar={toolbar}
          loading={loading}
          loadingContent={
            <PageLoader label="Loading verification cases..." />
          }
          error={error}
          errorContent={
            <div className={styles.errorState} role="alert">
              <p>{error}</p>
              <Button
                variant="secondary"
                size="small"
                onClick={() => setRefreshKey((value) => value + 1)}
              >
                Try again
              </Button>
            </div>
          }
          emptyContent={
            <p className={styles.emptyState}>
              No verification cases match the selected filters.
            </p>
          }
          pagination={
            <div className={styles.paginationRow}>
              <span className={styles.resultsCount}>
                Showing {showingStart}–{showingEnd} of{' '}
                {filteredRecords.length} results
              </span>

              <Pagination
                currentPage={currentPage}
                totalPages={totalPages}
                onPageChange={setPage}
              />
            </div>
          }
        />
      </div>
    </AdminPage>
  )
}
