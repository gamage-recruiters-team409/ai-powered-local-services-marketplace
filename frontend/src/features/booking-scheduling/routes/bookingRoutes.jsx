import { BookingDetailsPage } from '../pages/BookingDetailsPage'
import { BookingFormPage } from '../pages/BookingFormPage'
import { BookingRequestSentPage } from '../pages/BookingRequestSentPage'
import { MyBookingsPage } from '../pages/MyBookingsPage'
import { SelectSlotPage } from '../pages/SelectSlotPage'
import { SeriesDetailsPage } from '../pages/SeriesDetailsPage'

/*
 * WP05 customer booking routes. Registered in routes/customer/customerRoutes.jsx, so every page is protected by
 * CustomerGuards (RequireAuth → RequirePasswordChanged → RequireRole(CUSTOMER)); a guest is sent to the login page
 * and comes back to the same page afterwards.
 */

/** Pages inside the account area (sidebar "My Bookings" is active). */
export const BOOKING_ACCOUNT_ROUTES = [
  { path: '/customer/bookings', element: <MyBookingsPage /> },
  { path: '/customer/bookings/:bookingId', element: <BookingDetailsPage /> },
  { path: '/customer/bookings/series/:seriesId', element: <SeriesDetailsPage /> },
]

/** Booking flow pages (no sidebar, wide content). */
export const BOOKING_PAGE_ROUTES = [
  { path: '/customer/book/:listingId', element: <SelectSlotPage /> },
  { path: '/customer/book/:listingId/details', element: <BookingFormPage /> },
  { path: '/customer/bookings/:bookingId/request-sent', element: <BookingRequestSentPage /> },
]
