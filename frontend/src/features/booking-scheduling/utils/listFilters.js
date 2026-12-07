import { BOOKING_SORTS, DEFAULT_BOOKING_SORT } from '../config/bookingStatus'

/** Number of bookings in a chip: the counts of its statuses added up ("All" adds up every status). */
export function countOf(counts, statuses) {
  if (!counts) return null
  const values = statuses.length > 0 ? statuses.map((s) => counts[s] ?? 0) : Object.values(counts)
  return values.reduce((sum, n) => sum + (Number(n) || 0), 0)
}

/** Reads the list filters from the URL; unknown sort values fall back to the default. */
export function filtersFromParams(params) {
  const date = (v) => (v && /^\d{4}-\d{2}-\d{2}$/.test(v) ? v : null)
  const sort = params.get('sort')
  return {
    sort: BOOKING_SORTS.some((s) => s.value === sort) ? sort : DEFAULT_BOOKING_SORT,
    from: date(params.get('from')),
    to: date(params.get('to')),
    q: params.get('q')?.trim().slice(0, 50) || null,
  }
}

/** Writes the list filters to URL params (defaults are left out to keep the URL short). */
export function filtersToParams(search, filters) {
  if (filters.sort && filters.sort !== DEFAULT_BOOKING_SORT) search.set('sort', filters.sort)
  if (filters.from) search.set('from', filters.from)
  if (filters.to) search.set('to', filters.to)
  if (filters.q) search.set('q', filters.q)
  return search
}
