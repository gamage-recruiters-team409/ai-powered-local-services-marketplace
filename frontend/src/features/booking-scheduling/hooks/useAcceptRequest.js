import { useState } from 'react'

import { useToast } from '../../../shared/components/feedback'
import { parseBookingError } from '../services/bookingApi'
import { acceptBooking, acceptSeries } from '../services/providerBookingApi'
import { formatDateTime } from '../utils/format'

const ACCEPT_ERRORS = {
  TOO_LATE_TO_ACCEPT: 'Too late to accept: the customer would not have time to pay before the start.',
  RESPONSE_DEADLINE_PASSED: 'The time to respond to this request has passed.',
  USE_SERIES_DECISION: 'This visit is part of a recurring request – open it to accept the whole series.',
  PROVIDER_NOT_BOOKABLE: "Your profile can't take new bookings right now (paused or verification expired).",
  BOOKING_UPDATE_CONFLICT: 'This request has just changed. The page has been refreshed.',
  INVALID_STATUS_TRANSITION: 'This request is no longer pending. The page has been refreshed.',
}

/**
 * Accept a request (one booking, or a whole recurring series when {@code request.seriesId} is set).
 * Shows a toast and calls {@code onDone(result | null)} so the page can reload.
 */
export function useAcceptRequest(onDone) {
  const toast = useToast()
  const [busyId, setBusyId] = useState(null)

  const accept = async (request) => {
    setBusyId(request.id)
    try {
      const result = request.seriesId ? await acceptSeries(request.seriesId) : await acceptBooking(request.id)
      const due = result?.paymentDueAt ? ` The customer has until ${formatDateTime(result.paymentDueAt)} to pay.` : ''
      toast.success(`Request accepted.${due}`)
      setBusyId(null)
      onDone?.(result)
    } catch (error) {
      const parsed = parseBookingError(error)
      toast.error(ACCEPT_ERRORS[parsed.code] ?? parsed.message ?? 'The request could not be accepted. Please try again.')
      setBusyId(null)
      onDone?.(null)
    }
  }

  return { accept, busyId }
}
