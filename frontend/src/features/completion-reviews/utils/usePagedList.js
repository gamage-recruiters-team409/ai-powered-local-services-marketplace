import { useState } from 'react'

/** My Reviews lists (customer S09 and provider S11) show 5 reviews per page. */
export const REVIEWS_PER_PAGE = 5

export function pageCount(total, size = REVIEWS_PER_PAGE) {
  return Math.max(1, Math.ceil(total / size))
}

/**
 * Client-side paging of a list that is already fully loaded (see utils/reviewPaging.js).
 * The page goes back to the first one when `resetKey` changes (e.g. other filters) and is kept
 * inside the range when the list gets shorter (e.g. a review leaves the "Not replied" filter).
 * Page numbers are 0-based here; the shared Pagination control is 1-based.
 */
export function usePagedList(items, resetKey = '', size = REVIEWS_PER_PAGE) {
  const [pager, setPager] = useState({ key: resetKey, page: 0 })
  if (pager.key !== resetKey) {
    // React's "adjust state when a prop changes" pattern: forget the old page for good,
    // so switching a filter off again does not jump back to the page used before.
    setPager({ key: resetKey, page: 0 })
  }
  const totalPages = pageCount(items.length, size)
  const page = Math.min(pager.key === resetKey ? pager.page : 0, totalPages - 1)
  const start = page * size
  return {
    page,
    totalPages,
    pageItems: items.slice(start, start + size),
    setPage: (next) => setPager({ key: resetKey, page: next }),
  }
}
