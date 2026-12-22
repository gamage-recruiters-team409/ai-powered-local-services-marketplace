
export const REVIEW_STATUSES = Object.freeze([
  'SUBMITTED',
  'UNDER_REVIEW',
  'RESUBMISSION_REQUESTED',
  'APPROVED',
  'REJECTED',
])

export const PAGE_SIZE = 8

export const STATUS_LABELS = Object.freeze({
  SUBMITTED: 'Submitted',
  UNDER_REVIEW: 'Under review',
  RESUBMISSION_REQUESTED: 'Resubmission requested',
  APPROVED: 'Approved',
  REJECTED: 'Rejected',
  EXPIRED: 'Expired',
  SUSPENDED: 'Suspended',
})

export const STATUS_VARIANTS = Object.freeze({
  SUBMITTED: 'neutral',
  UNDER_REVIEW: 'info',
  RESUBMISSION_REQUESTED: 'warning',
  APPROVED: 'success',
  REJECTED: 'error',
  EXPIRED: 'warning',
  SUSPENDED: 'error',
})

export function countReviewStatuses(records) {
  const counts = {
    SUBMITTED: 0,
    UNDER_REVIEW: 0,
    RESUBMISSION_REQUESTED: 0,
    APPROVED: 0,
    REJECTED: 0,
  }

  for (const record of Array.isArray(records) ? records : []) {
    if (Object.hasOwn(counts, record?.status)) {
      counts[record.status] += 1
    }
  }

  return counts
}

export function buildCategoryNameMap(response) {
  const possibleLists = [
    response,
    response?.content,
    response?.categories,
    response?.items,
    response?.data,
  ]

  const categories = possibleLists.find(Array.isArray) ?? []
  const names = new Map()

  function addCategory(category) {
    if (!category || typeof category !== 'object') {
      return
    }

    const id = category.id ?? category.categoryId ?? category._id
    const name = category.name
      ?? category.categoryName
      ?? category.displayName
      ?? category.label

    if (id != null && typeof name === 'string' && name.trim()) {
      names.set(String(id), name.trim())
    }

    // Include nested subcategories from the Catalog category tree.
    if (Array.isArray(category.subcategories)) {
      for (const subcategory of category.subcategories) {
        addCategory(subcategory)
      }
    }
  }

  for (const category of categories) {
    addCategory(category)
  }

  return names
}

export function formatCategoryNames(categoryIds, categoryNames) {
  if (!Array.isArray(categoryIds) || categoryIds.length === 0) {
    return '—'
  }

  const found = categoryIds
    .map((id) => categoryNames.get(String(id)))
    .filter(Boolean)

  const missing = categoryIds.length - found.length

  if (missing > 0) {
    found.push(
      `${missing} ${missing === 1 ? 'category' : 'categories'} unavailable`,
    )
  }

  return found.join(', ')
}

export function formatSubmittedDate(value) {
  if (!value) return '—'

  const parsed = new Date(value)
  if (Number.isNaN(parsed.getTime())) return '—'

  return new Intl.DateTimeFormat('en-GB', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    timeZone: 'UTC',
  }).format(parsed)
}

function compareNames(a, b) {
  return String(a?.displayName ?? '').localeCompare(
    String(b?.displayName ?? ''),
    undefined,
    { sensitivity: 'base' },
  )
}

function compareDates(a, b, newestFirst) {
  const first = Date.parse(a?.submittedAt ?? '')
  const second = Date.parse(b?.submittedAt ?? '')

  const firstValid = Number.isFinite(first)
  const secondValid = Number.isFinite(second)

  if (!firstValid && !secondValid) return compareNames(a, b)
  if (!firstValid) return 1
  if (!secondValid) return -1

  const difference = newestFirst ? second - first : first - second
  return difference || compareNames(a, b)
}

export function filterAndSortReviewQueue(
  records,
  { search = '', status = 'ALL', providerType = 'ALL', sort = 'NEWEST' } = {},
) {
  const term = String(search).trim().toLocaleLowerCase()

  return (Array.isArray(records) ? records : [])
    .filter((record) => {
      if (!record) return false

      const matchesSearch = !term
        || String(record.displayName ?? '').toLocaleLowerCase().includes(term)
        || String(record.email ?? '').toLocaleLowerCase().includes(term)

      const matchesStatus = status === 'ALL' || record.status === status
      const matchesType = providerType === 'ALL'
        || record.providerType === providerType

      return matchesSearch && matchesStatus && matchesType
    })
    .sort((a, b) => {
      if (sort === 'NAME_ASC') return compareNames(a, b)
      if (sort === 'NAME_DESC') return compareNames(b, a)
      if (sort === 'OLDEST') return compareDates(a, b, false)

      return compareDates(a, b, true)
    })
}
