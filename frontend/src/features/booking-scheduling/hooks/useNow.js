import { useEffect, useState } from 'react'

/** Default tick for response-deadline countdowns (minute precision is shown, so 30 s keeps it current). */
export const COUNTDOWN_TICK_MS = 30_000

/**
 * The current time in ms, refreshed every {@code intervalMs} while the component is mounted.
 * One shared clock for deadline countdowns: the interval is cleared on unmount, so no timer outlives the page.
 */
export function useNow(intervalMs = COUNTDOWN_TICK_MS) {
  const [now, setNow] = useState(() => Date.now())

  useEffect(() => {
    const id = setInterval(() => setNow(Date.now()), intervalMs)
    return () => clearInterval(id)
  }, [intervalMs])

  return now
}

/**
 * Deadline state for a pending request at {@code now}: {@code expired} once the deadline has passed
 * (decisions must be disabled), {@code soon} inside the warning window.
 */
export function deadlineState(deadline, now, soonMinutes) {
  if (!deadline) {
    return { expired: false, soon: false, minutesLeft: null }
  }
  const target = new Date(deadline).getTime()
  if (Number.isNaN(target)) {
    return { expired: false, soon: false, minutesLeft: null }
  }
  const minutesLeft = (target - now) / 60000
  return { expired: minutesLeft <= 0, soon: minutesLeft > 0 && minutesLeft <= soonMinutes, minutesLeft }
}
