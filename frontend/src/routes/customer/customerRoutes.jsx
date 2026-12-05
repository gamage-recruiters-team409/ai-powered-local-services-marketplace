import { Navigate } from 'react-router-dom'

import { CUSTOMER_ACCOUNT_PATH } from '../../shared/layouts/customer'
import DeactivatePage from '../../features/customer-account/pages/DeactivatePage'
import FavoritesPage from '../../features/customer-account/pages/FavoritesPage'
import PaymentsPage from '../../features/customer-account/pages/PaymentsPage'
import CustomerCheckoutPage from '../../features/payments-earnings/pages/CustomerCheckoutPage'
import CustomerPaymentResultPage from '../../features/payments-earnings/pages/CustomerPaymentResultPage'
import CustomerPaymentReceiptPage from '../../features/payments-earnings/pages/CustomerPaymentReceiptPage'
import CustomerRefundDetailsPage from '../../features/payments-earnings/pages/CustomerRefundDetailsPage'
import ProfilePage from '../../features/customer-account/pages/ProfilePage'
import SavedAddressesPage from '../../features/customer-account/pages/SavedAddressesPage'
import SettingsPage from '../../features/customer-account/pages/SettingsPage'
import NotificationsPage from '../../features/messaging-notifications/pages/NotificationsPage'
import ConversationsPage from '../../features/messaging-notifications/pages/ConversationsPage'
import ConversationPage from '../../features/messaging-notifications/pages/ConversationPage'
import NewConversationPage from '../../features/messaging-notifications/pages/NewConversationPage'
import { BOOKING_ACCOUNT_ROUTES, BOOKING_PAGE_ROUTES } from '../../features/booking-scheduling/routes/bookingRoutes'
import { CustomerDisputePage } from '../../features/disputes/pages/CustomerDisputePage'
import { MyDisputesPage } from '../../features/disputes/pages/MyDisputesPage'
import { CustomerGuards } from './CustomerGuards'
import { CustomerLayoutRoute } from './CustomerLayoutRoute'

/*
 * Customer area routes (WP05 shared UI).
 *
 * Every route here is protected by CustomerGuards
 * (RequireAuth → RequirePasswordChanged → RequireRole(CUSTOMER))
 * and rendered inside the Customer Common Layout.
 *
 * Module owners add their customer pages as child routes:
 *   - CUSTOMER_ACCOUNT_ROUTES: pages opened from the account sidebar
 *     (layout shows the MY ACTIVITY / MY ACCOUNT sidebar on desktop),
 *     e.g. { path: '/customer/account/favorites', element: <FavoritesPage /> }
 *   - CUSTOMER_PAGE_ROUTES: other customer pages (no sidebar, content max 1200 px),
 *     e.g. booking flow screens.
 * Also add the menu item to shared/layouts/customer/customerNavConfig.js.
 */

/** Loads a page module on demand (keeps the review pages out of the main bundle). */
const reviewPage = (load) => async () => ({ Component: (await load()).default })

export const CUSTOMER_ACCOUNT_ROUTES = [
  { path: CUSTOMER_ACCOUNT_PATH, element: <Navigate to="/customer/account/profile" replace /> },
  { path: '/customer/account/profile', element: <ProfilePage /> },
  { path: '/customer/account/addresses', element: <SavedAddressesPage /> },
  { path: '/customer/account/settings', element: <SettingsPage /> },
  { path: '/customer/account/deactivate', element: <DeactivatePage /> },
  { path: '/customer/account/payments', element: <PaymentsPage /> },
  {
    path: '/customer/account/payments/:paymentId/receipt',
    element: <CustomerPaymentReceiptPage />,
  },
  {
    path: '/customer/account/payments/:paymentId/refunds',
    element: <CustomerRefundDetailsPage />,
  },
  {
    path: '/customer/account/payments/result',
    element: <CustomerPaymentResultPage />,
  },
  { path: '/customer/account/favorites', element: <FavoritesPage /> },
  { path: '/customer/notifications', element: <NotificationsPage /> },
  { path: '/customer/messages', element: <ConversationsPage /> },
  { path: '/customer/messages/new', element: <NewConversationPage /> },
  { path: '/customer/messages/conversations/:conversationId', element: <ConversationPage mode="conversation" /> },
  { path: '/customer/messages/:bookingId', element: <ConversationPage /> },
  // WP09 – My Disputes (sidebar item "My Disputes", active on the list and on each dispute)
  { path: '/customer/disputes', element: <MyDisputesPage role="CUSTOMER" /> },
  { path: '/customer/disputes/:disputeId', element: <CustomerDisputePage /> },
  // WP08 – Reviews (S07–S09); the "My Reviews" sidebar item stays active on the sub-pages
  { path: '/customer/reviews', lazy: reviewPage(() => import('../../features/completion-reviews/pages/MyReviewsPage')) },
  {
    path: '/customer/reviews/new/:bookingId',
    lazy: reviewPage(() => import('../../features/completion-reviews/pages/WriteReviewPage')),
  },
  {
    path: '/customer/reviews/:reviewId/edit',
    lazy: reviewPage(() => import('../../features/completion-reviews/pages/EditReviewPage')),
  },
  // WP05 – My Bookings and Booking Details (sidebar item "My Bookings")
  ...BOOKING_ACCOUNT_ROUTES,
]

export const CUSTOMER_PAGE_ROUTES = [
  // WP05 – booking flow: Select Slot → Booking Form → Request Sent
  ...BOOKING_PAGE_ROUTES,
  {
    path: '/customer/payments/checkout/:bookingId',
    element: <CustomerCheckoutPage />,
  },
]

const layoutGroups = [
  { element: <CustomerLayoutRoute showAccountNav />, children: CUSTOMER_ACCOUNT_ROUTES },
  { element: <CustomerLayoutRoute />, children: CUSTOMER_PAGE_ROUTES },
].filter((group) => group.children.length > 0)

export const customerRoutes = {
  element: <CustomerGuards />,
  children: layoutGroups,
}
