import { Pagination } from '../../../shared/components/forms'

/**
 * "‹ Previous · 1 2 3 · Next ›" under a My Reviews list (WP07 shared Pagination).
 * Hidden when everything fits on one page. `page` is 0-based.
 */
export default function ReviewListPagination({ page, totalPages, onPageChange }) {
  if (totalPages <= 1) {
    return null
  }
  return (
    <div className="rv-pagination">
      <Pagination currentPage={page + 1} totalPages={totalPages} onPageChange={(next) => onPageChange(next - 1)} />
    </div>
  )
}
