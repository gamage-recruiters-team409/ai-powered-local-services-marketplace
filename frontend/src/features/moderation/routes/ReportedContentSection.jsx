import { Route, Routes } from 'react-router-dom'

import { ToastProvider } from '../../../shared/components/feedback'
import { AdminNotFoundPage } from '../../disputes-admin/pages/AdminNotFoundPage'
import ReportedContentPage from '../pages/ReportedContentPage'
import ReviewReportDetailPage from '../pages/ReviewReportDetailPage'

/**
 * WP09 reported-content console inside the admin layout, under the MODERATOR area's
 * "moderation/reported-content" route (Moderation › Reported content stays active on each screen):
 *   ''      the queue with Pending / Hidden / Rejected tabs
 *   ':id'   the review report detail (Hide / Reject decisions)
 * Moderators decide; Super Admin sees the same screens read-only (decided by /api/v1/admin/access).
 * The shared ToastProvider is not mounted at the app root yet, so this section provides it.
 */
export default function ReportedContentSection() {
  return (
    <ToastProvider>
      <Routes>
        <Route index element={<ReportedContentPage />} />
        <Route path=":id" element={<ReviewReportDetailPage />} />
        <Route path="*" element={<AdminNotFoundPage />} />
      </Routes>
    </ToastProvider>
  )
}
