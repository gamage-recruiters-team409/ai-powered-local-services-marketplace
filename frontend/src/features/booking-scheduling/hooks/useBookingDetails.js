import { useCallback, useEffect, useState } from 'react'

import { getBooking, getProviderSummary, isRequestCancelled, parseBookingError } from '../services/bookingApi'

/**
 * Loads one booking (GET /bookings/{id}) and its provider's display name.
 * status: 'loading' | 'ready' | 'notFound' | 'error'. {@code reload()} fetches it again (after a cancel).
 */
export function useBookingDetails(bookingId) {
  const [attempt, setAttempt] = useState(0)
  const [state, setState] = useState({ key: null, status: 'loading', booking: null, provider: null, error: null })
  const key = `${bookingId}#${attempt}`

  useEffect(() => {
    const controller = new AbortController()
    getBooking(bookingId, controller.signal)
      .then(async (booking) => {
        const provider = await getProviderSummary(booking?.providerId)
        if (!controller.signal.aborted) {
          setState({ key, status: 'ready', booking, provider, error: null })
        }
      })
      .catch((error) => {
        if (controller.signal.aborted || isRequestCancelled(error)) {
          return
        }
        const parsed = parseBookingError(error)
        const notFound = parsed.status === 404 || parsed.status === 403
        setState({ key, status: notFound ? 'notFound' : 'error', booking: null, provider: null, error: parsed })
      })
    return () => controller.abort()
  }, [bookingId, key])

  const reload = useCallback(() => setAttempt((n) => n + 1), [])

  if (state.key === key) {
    return { ...state, reload }
  }
  // While reloading keep showing the previous booking (no flash of the loader).
  if (state.booking && state.booking.id === bookingId) {
    return { ...state, reloading: true, reload }
  }
  return { status: 'loading', booking: null, provider: null, error: null, reload }
}
