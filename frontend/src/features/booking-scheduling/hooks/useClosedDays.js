import { useEffect, useState } from 'react'

import { getClosedDays, isRequestCancelled } from '../services/bookingApi'
import { monthGrid } from '../utils/format'

/**
 * Closed days of one provider for the month shown in a calendar: Map of "yyyy-MM-dd" → 'off' | 'blocked'.
 * While loading, or if the request fails, the map is empty: the calendar still works and the time list
 * explains a closed day when it is picked.
 */
export function useClosedDays(providerId, year, month, { enabled = true } = {}) {
  const days = monthGrid(year, month).flat().filter(Boolean)
  const from = days[0]
  const to = days.at(-1)
  const key = enabled && providerId ? `${providerId}#${from}#${to}` : null
  const [state, setState] = useState({ key: null, closed: new Map() })

  useEffect(() => {
    if (!key) {
      return undefined
    }
    const controller = new AbortController()
    getClosedDays({ providerId, from, to }, controller.signal)
      .then(({ daysOff, blockedDates }) => {
        if (controller.signal.aborted) return
        const closed = new Map()
        daysOff.forEach((day) => closed.set(day, 'off'))
        blockedDates.forEach((day) => closed.set(day, 'blocked'))
        setState({ key, closed })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setState({ key, closed: new Map() })
        }
      })
    return () => controller.abort()
  }, [key, providerId, from, to])

  return state.key === key ? state.closed : EMPTY
}

const EMPTY = new Map()
