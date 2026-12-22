import { RequireAuth, RequirePasswordChanged, RequireRole, ROLES } from '../../auth'
import { BookingProviderLayout } from '../components/BookingProviderLayout'
import { ProviderAvailabilityPage } from '../pages/ProviderAvailabilityPage'
import { ProviderBookingDetailsPage } from '../pages/ProviderBookingDetailsPage'
import { ProviderBookingsPage } from '../pages/ProviderBookingsPage'

const PROVIDER_ONLY = [ROLES.PROVIDER]

/*
 * WP05 provider pages, under the existing sidebar items "Bookings" (/provider/bookings) and
 * "Availability" (/provider/availability). Guard order agreed with WP01:
 * RequireAuth → RequirePasswordChanged → RequireRole(PROVIDER).
 */
export const PROVIDER_BOOKING_PAGE_ROUTES = [
  { path: '/provider/bookings', element: <ProviderBookingsPage /> },
  { path: '/provider/bookings/:bookingId', element: <ProviderBookingDetailsPage /> },
  { path: '/provider/availability', element: <ProviderAvailabilityPage /> },
]

export const providerBookingRoutes = {
  element: (
    <RequireAuth>
      <RequirePasswordChanged>
        <RequireRole roles={PROVIDER_ONLY}>
          <BookingProviderLayout />
        </RequireRole>
      </RequirePasswordChanged>
    </RequireAuth>
  ),
  children: PROVIDER_BOOKING_PAGE_ROUTES,
}
