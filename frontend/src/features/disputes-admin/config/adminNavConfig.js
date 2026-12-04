import { lazy } from 'react'

import { ADMIN_ROLES } from './adminAreas'

const AdminCategoriesPage = lazy(() => import('../../listings/pages/AdminCategoriesPage'))
const AdminDashboardPage = lazy(() => import('../../admin-console/pages/AdminDashboardPage'))
const AdminAuditLogPage = lazy(() => import('../../admin-console/pages/AdminAuditLogPage'))
const AdminProviderAnalyticsPage = lazy(() => import('../../admin-console/pages/AdminProviderAnalyticsPage'))
const AdminReportsPage = lazy(() => import('../../admin-console/pages/AdminReportsPage'))

/**
 * THE single source for admin sidebar links AND admin routes.
 *
 * To add a page, add ONE entry below. The sidebar link and the route are generated from it.
 *
 *   id          unique id, e.g. 'admin.disputes'
 *   area        the admin area (role) that owns the page: ADMIN_ROLES.*
 *   section     sidebar heading ('Operations', 'Insights', ...); null = top, no heading
 *   group       optional { id, label, icon } to nest the link under an expandable item
 *   label       link text and default page title
 *   path        path inside the area ('' = the area's dashboard), e.g. 'disputes'
 *   icon        icon name from shared/layouts/admin/Icon.jsx (not needed inside a group)
 *   description subtitle on the placeholder page
 *   page        optional lazy(() => import('...')); until set, a placeholder page is shown
 *   nested      optional true when the page has its own sub-routes (e.g. 'announcements/new'); the route becomes
 *               'path/*' and the sidebar link stays active on every sub-route
 *
 * Who can open it is decided by GET /api/v1/admin/access (canEdit/canView), never here.
 */

const { SUPER_ADMIN, ADMIN, SUPPORT_ADMIN, MODERATOR, FINANCE_ADMIN } = ADMIN_ROLES

const MODERATION_GROUP = Object.freeze({ id: 'moderation', label: 'Moderation', icon: 'star' })

export const ADMIN_NAV_ENTRIES = Object.freeze([
  // ---------- Super Admin ----------
  { id: 'super-admin.dashboard', area: SUPER_ADMIN, section: null, label: 'Dashboard', path: '', icon: 'dashboard', description: 'Overview of the platform', page: lazy(() => import('../../super-admin/pages/SuperAdminDashboardPage')) },
  { id: 'super-admin.reports', area: SUPER_ADMIN, section: 'Insights', label: 'Reports', path: 'reports', icon: 'reports', description: 'Platform-wide reports', page: lazy(() => import('../../super-admin/pages/ReportsExportPage')) },
  { id: 'super-admin.platform-settings', area: SUPER_ADMIN, section: 'System', label: 'Platform settings', path: 'platform-settings', icon: 'settings', description: 'Commission, time windows and platform rules', page: lazy(() => import('../../super-admin/pages/PlatformSettingsPage')) },
  { id: 'super-admin.admin-accounts', area: SUPER_ADMIN, section: 'System', label: 'Admin accounts', path: 'admin-accounts', icon: 'userPlus', description: 'Create and manage admin accounts', page: lazy(() => import('../../super-admin/pages/AdminAccountsPage')) },
  { id: 'super-admin.audit-log', area: SUPER_ADMIN, section: 'System', label: 'Audit log', path: 'audit-log', icon: 'fileText', description: 'Record of administrative actions', page: lazy(() => import('../../super-admin/pages/AuditLogPage')) },

  // ---------- Admin ----------
  { id: 'admin.dashboard', area: ADMIN, section: null, label: 'Dashboard', path: '', icon: 'dashboard', description: 'Overview of admin operations', page: AdminDashboardPage },
  { id: 'admin.disputes', area: ADMIN, section: 'Operations', label: 'Disputes', path: 'disputes', icon: 'alertCircle', description: 'Dispute console and appeals', nested: true, page: lazy(() => import('../../admin-disputes/pages/DisputesSection')) },
  { id: 'admin.users', area: ADMIN, section: 'Operations', label: 'Users', path: 'users', icon: 'users', description: 'Customer and provider accounts', nested: true, page: lazy(() => import('../../admin-users/pages/UsersSection')) },
  { id: 'admin.provider-verification', area: ADMIN, section: 'Operations', label: 'Provider verification', path: 'provider-verification', icon: 'shield', description: 'Review provider verification requests', nested: true, page: lazy(() => import('../../provider-onboarding/admin/routes/AdminVerificationSection')) },
  { id: 'admin.overdue-bookings', area: ADMIN, section: 'Operations', label: 'Overdue bookings', path: 'overdue-bookings', icon: 'clock', description: 'Bookings past scheduled completion awaiting closure', page: lazy(() => import('../../support-operations/pages/OverdueBookingsPage')) },
  { id: 'admin.late-cases', area: ADMIN, section: 'Operations', label: 'Late cases', path: 'late-cases', icon: 'calendar', description: 'Bookings past scheduled start and no-show reports', page: lazy(() => import('../../support-operations/pages/LateCasesPage')) },
  { id: 'admin.repeat-cancellations', area: ADMIN, section: 'Operations', label: 'Repeat cancellations', path: 'repeat-cancellations', icon: 'xCircle', description: 'Warnings and suspensions for repeat cancellations', page: lazy(() => import('../../support-operations/pages/RepeatCancellationsPage')) },
  { id: 'admin.categories', area: ADMIN, section: 'Management', label: 'Categories', path: 'categories', icon: 'grid', description: 'Service categories and commission', page: AdminCategoriesPage },
  { id: 'admin.announcements', area: ADMIN, section: 'Management', label: 'Announcements', path: 'announcements', icon: 'message', description: 'Platform announcements', nested: true, page: lazy(() => import('../../admin-announcements/pages/AnnouncementsSection')) },
  { id: 'admin.audit-log', area: ADMIN, section: 'Management', label: 'Audit log', path: 'audit-log', icon: 'fileText', description: 'Record of administrative actions', page: AdminAuditLogPage },
  { id: 'admin.provider-analytics', area: ADMIN, section: 'Insights', label: 'Provider analytics', path: 'provider-analytics', icon: 'barChart', description: 'Provider performance', page: AdminProviderAnalyticsPage },
  { id: 'admin.reports', area: ADMIN, section: 'Insights', label: 'Reports', path: 'reports', icon: 'reports', description: 'Operational reports', page: AdminReportsPage },

  // ---------- Support Admin ----------
  { id: 'support.dashboard', area: SUPPORT_ADMIN, section: null, label: 'Dashboard', path: '', icon: 'dashboard', description: 'Overview of support cases', page: lazy(() => import('../../support-operations/pages/SupportDashboardPage')) },
  { id: 'support.overdue-bookings', area: SUPPORT_ADMIN, section: 'Operations', label: 'Overdue bookings', path: 'overdue-bookings', icon: 'clock', description: 'Bookings past scheduled completion awaiting closure', page: lazy(() => import('../../support-operations/pages/OverdueBookingsPage')) },
  { id: 'support.late-cases', area: SUPPORT_ADMIN, section: 'Operations', label: 'Late cases', path: 'late-cases', icon: 'calendar', description: 'Bookings past scheduled start and no-show reports', page: lazy(() => import('../../support-operations/pages/LateCasesPage')) },
  { id: 'support.repeat-cancellations', area: SUPPORT_ADMIN, section: 'Operations', label: 'Repeat cancellations', path: 'repeat-cancellations', icon: 'xCircle', description: 'Repeat cancellation cases', page: lazy(() => import('../../support-operations/pages/RepeatCancellationsPage')) },

  // ---------- Moderator ----------
  // Moderation writes (WP06 reported content, WP08 review moderation) belong to the MODERATOR area only; the ADMIN area
  // has no Moderation group. SUPER_ADMIN opens this area read-only (decided by /api/v1/admin/access).
  { id: 'moderator.dashboard', area: MODERATOR, section: null, label: 'Dashboard', path: '', icon: 'dashboard', description: 'Overview of the moderation queue', page: lazy(() => import('../../moderation/pages/ModeratorDashboardPage')) },
  { id: 'moderator.moderation.reported-content', area: MODERATOR, section: 'Operations', group: MODERATION_GROUP, label: 'Reported content', path: 'moderation/reported-content', description: 'Reported messages and content', nested: true, page: lazy(() => import('../../moderation/routes/ReportedContentSection')) },
  { id: 'moderator.moderation.reviews', area: MODERATOR, section: 'Operations', group: MODERATION_GROUP, label: 'Review moderation', path: 'moderation/reviews', description: 'Reported reviews', nested: true, page: lazy(() => import('../../completion-reviews/pages/admin/ReviewModerationSection')) },

  // ---------- Finance Admin ----------
  { id: 'finance.dashboard', area: FINANCE_ADMIN, section: null, label: 'Dashboard', path: '', icon: 'dashboard', description: 'Overview of platform finances', page: lazy(() => import('../../finance-admin/pages/FinancialDashboardPage')) },
  { id: 'finance.transactions', area: FINANCE_ADMIN, section: 'Finance', label: 'Transactions', path: 'transactions', icon: 'creditCard', description: 'Payment transactions', page: lazy(() => import('../../payments-earnings/pages/AdminTransactionsPage')) },
  { id: 'finance.payout-queue', area: FINANCE_ADMIN, section: 'Finance', label: 'Payout queue', path: 'payout-queue', icon: 'clock', description: 'Monitor and manage provider payouts', page: lazy(() => import('../../payments-earnings/pages/AdminPayoutQueuePage')) },
  { id: 'finance.refunds', area: FINANCE_ADMIN, section: 'Finance', label: 'Refunds', path: 'refunds', icon: 'refund', description: 'Refund requests and history', page: lazy(() => import('../../payments-earnings/pages/AdminRefundsPage')) },
  { id: 'finance.reports', area: FINANCE_ADMIN, section: 'Insights', label: 'Reports', path: 'reports', icon: 'reports', description: 'Finance reports and reconciliation export', page: lazy(() => import('../../finance-admin/pages/FinanceReportsPage')) },
])
