/**
 * Review lists come from paged backend endpoints (ReviewPageResponse:
 * { content, page, size, totalElements, totalPages }), newest first, at most 50 per page.
 *
 * The customer and provider review pages need the whole list so that filters and counts
 * (e.g. "Not replied") are correct and an older review can still be opened. So the pages are
 * read one after another with the backend's page size (no oversized request), up to a safety limit.
 * If the limit is reached, `complete` is false and the page says the list shows the latest reviews only.
 */

/** Backend maximum page size (ReviewServiceImpl.MAX_PAGE_SIZE). */
export const REVIEW_PAGE_SIZE = 50

/** Safety limit: at most 20 requests (the latest 1,000 reviews) for one list. */
export const MAX_REVIEW_PAGES = 20

/**
 * Reads every page with `fetchPage(page, size)` and returns { reviews, total, complete }.
 * A review that moves to the next page while reading (a new review was added) is kept only once.
 */
export async function collectReviewPages(fetchPage, { pageSize = REVIEW_PAGE_SIZE, maxPages = MAX_REVIEW_PAGES } = {}) {
  const reviews = []
  const seen = new Set()
  let page = 0
  let totalPages = 1
  let total = 0
  let ended = false

  while (page < totalPages && page < maxPages) {
    const data = await fetchPage(page, pageSize)
    const content = Array.isArray(data?.content) ? data.content : []
    total = Number.isFinite(data?.totalElements) ? data.totalElements : total
    totalPages = Number.isFinite(data?.totalPages) ? data.totalPages : 0
    for (const review of content) {
      const id = review?.id
      if (!seen.has(id)) {
        seen.add(id)
        reviews.push(review)
      }
    }
    page += 1
    if (content.length === 0) {
      ended = true
      break
    }
  }

  return { reviews, total: Math.max(total, reviews.length), complete: ended || page >= totalPages }
}

/** One page of an in-memory list, in the backend's ReviewPageResponse shape (used by the mock API). */
export function pageOf(list, page, size) {
  const start = page * size
  return {
    content: list.slice(start, start + size),
    page,
    size,
    totalElements: list.length,
    totalPages: Math.ceil(list.length / size),
  }
}
