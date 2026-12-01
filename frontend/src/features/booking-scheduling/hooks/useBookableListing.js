import { useEffect, useState } from 'react'

import { getListing, getProviderSummary, isRequestCancelled, parseBookingError } from '../services/bookingApi'

/**
 * Loads the listing being booked and its provider's display name.
 * status: 'loading' | 'ready' | 'notBookable' | 'notFound' | 'error'.
 * A listing is bookable only when ACTIVE and available for booking (WP03); the server checks again on submit.
 */
export function useBookableListing(listingId) {
  const [state, setState] = useState({ key: null, status: 'loading', listing: null, provider: null, error: null })

  useEffect(() => {
    const controller = new AbortController()
    getListing(listingId, controller.signal)
      .then(async (listing) => {
        const bookable =
          listing?.status === 'ACTIVE' && listing?.availableForBooking !== false && Number(listing?.durationMin) > 0
        const provider = await getProviderSummary(listing?.providerId)
        if (!controller.signal.aborted) {
          setState({ key: listingId, status: bookable ? 'ready' : 'notBookable', listing, provider, error: null })
        }
      })
      .catch((error) => {
        if (controller.signal.aborted || isRequestCancelled(error)) {
          return
        }
        const parsed = parseBookingError(error)
        setState({
          key: listingId,
          status: parsed.status === 404 ? 'notFound' : 'error',
          listing: null,
          provider: null,
          error: parsed,
        })
      })
    return () => controller.abort()
  }, [listingId])

  return state.key === listingId ? state : { status: 'loading', listing: null, provider: null, error: null }
}
