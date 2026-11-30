
import { Route, Routes } from 'react-router-dom'

import { AdminNotFoundPage } from '../../../disputes-admin/pages/AdminNotFoundPage'

import AdminVerificationQueuePage from '../pages/AdminVerificationQueuePage'
import AdminVerificationCasePage from '../pages/AdminVerificationCasePage'

/**
 * WP02-owned Admin Verification routes.
 *
 * The Admin module owner can integrate this section using
 * the existing Admin navigation configuration.
 *
 * Relative routes:
 *   ''            Verification queue
 *   ':providerId' Verification case details
 */
export default function AdminVerificationSection() {
  return (
    <Routes>
      <Route index element={<AdminVerificationQueuePage />} />
      <Route path=":providerId" element={<AdminVerificationCasePage />} />
      <Route path="*" element={<AdminNotFoundPage />} />
    </Routes>
  )
}
