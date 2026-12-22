import { useEffect, useState } from 'react'

import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { previewSeries } from '../services/schedulingApi'

/**
 * S09 "Your visits": the server generates the dates of a recurring booking and checks each one.
 * {@code attempt} lets the page check again (e.g. after a visit was taken while sending).
 */
export function useSeriesPreview({ listing, firstSlotStart, repeat, attempt = 0 }) {
  const [state, setState] = useState({ key: null, data: null, error: null })
  const key =
    listing && firstSlotStart && repeat
      ? `${listing.id}#${listing.providerId}#${firstSlotStart}#${repeat.frequency}#${repeat.visits}#${attempt}`
      : null

  useEffect(() => {
    if (!key) return undefined
    const controller = new AbortController()
    previewSeries(
      {
        providerId: listing.providerId,
        listingId: listing.id,
        firstSlotStart,
        frequency: repeat.frequency,
        visits: repeat.visits,
      },
      controller.signal,
    )
      .then((data) => {
        if (!controller.signal.aborted) setState({ key, data, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setState({ key, data: null, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [key, listing, firstSlotStart, repeat])

  if (!key) return { key: null, loading: false, data: null, error: null }
  return state.key === key ? { key, loading: false, data: state.data, error: state.error } : { key, loading: true }
}
