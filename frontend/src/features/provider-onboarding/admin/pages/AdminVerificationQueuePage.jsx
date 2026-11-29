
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
  { status: 'SUBMITTED', label: 'Submitted' },
  { status: 'UNDER_REVIEW', label: 'Under review' },
  { status: 'RESUBMISSION_REQUESTED', label: 'Resubmission requested' },
]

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
              <span className={styles.summaryLabel}>
                {card.label}
              </span>
              <strong className={styles.summaryValue}>
                {loading ? '—' : counts[card.status]}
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
