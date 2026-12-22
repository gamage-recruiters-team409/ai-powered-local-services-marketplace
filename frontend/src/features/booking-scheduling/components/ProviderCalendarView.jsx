import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'

import { Alert, Skeleton } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { BOOKING_STATUS, statusMeta } from '../config/bookingStatus'
import { providerBookingPath } from '../config/providerBooking'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { getCalendar, getCustomerNames } from '../services/providerBookingApi'
import { addDays, formatClock, formatDay, minutesOf, todayKey, weekStart } from '../utils/format'
import styles from '../booking.module.css'
import { CalendarSyncCard } from './CalendarSyncCard'
import { BookingIcon } from './BookingIcon'

const S = BOOKING_STATUS
const DEFAULT_FROM = 8 * 60
const DEFAULT_TO = 18 * 60
const HOUR_HEIGHT = 64

/** Bookings that still hold the time are drawn; ended or cancelled ones are not part of the calendar feed. */
const EVENT_TONE = {
  [S.PENDING_PROVIDER]: 'pending',
  [S.AWAITING_PAYMENT]: 'payment',
  [S.CONFIRMED]: 'confirmed',
  [S.IN_PROGRESS]: 'progress',
  [S.COMPLETION_PENDING]: 'progress',
  [S.COMPLETED]: 'completed',
}

function hourLabel(minutes) {
  const h = Math.floor(minutes / 60)
  const suffix = h >= 12 ? 'PM' : 'AM'
  return `${h % 12 === 0 ? 12 : h % 12} ${suffix}`
}

/** Visible hours: the working hours of the week and every event, rounded to whole hours. */
function hourRange(days, events) {
  let from = DEFAULT_FROM
  let to = DEFAULT_TO
  days.forEach((d) => {
    if (d.working && d.startTime) from = Math.min(from, minutesOf(d.startTime))
    if (d.working && d.endTime) to = Math.max(to, minutesOf(d.endTime))
  })
  events.forEach((e) => {
    const start = minutesOf(e.localStart)
    const end = minutesOf(e.localEnd)
    if (start !== null) from = Math.min(from, start)
    if (end !== null) to = Math.max(to, end > (start ?? 0) ? end : 24 * 60)
  })
  return { from: Math.floor(from / 60) * 60, to: Math.min(24 * 60, Math.ceil(to / 60) * 60) }
}

/** Calendar (S20): the provider's week with working hours, blocked dates and bookings (Asia/Colombo). */
export function ProviderCalendarView() {
  const today = todayKey()
  const [monday, setMonday] = useState(() => weekStart(today))
  const sunday = addDays(monday, 6)
  const [attempt, setAttempt] = useState(0)
  const key = `${monday}#${attempt}`
  const [result, setResult] = useState({ key: null, data: null, names: {}, error: null })

  useEffect(() => {
    const controller = new AbortController()
    getCalendar({ from: monday, to: sunday }, controller.signal)
      .then(async (data) => {
        const names = await getCustomerNames((data?.events ?? []).map((e) => e.bookingId), controller.signal)
        if (!controller.signal.aborted) setResult({ key, data, names, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setResult({ key, data: null, names: {}, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [monday, sunday, key])

  const loading = result.key !== key
  const days = result.data?.days ?? []
  const events = result.data?.events ?? []
  const range = hourRange(days, events)
  const hours = []
  for (let m = range.from; m < range.to; m += 60) hours.push(m)
  const height = (hours.length || 1) * HOUR_HEIGHT

  return (
    <div className={styles.page}>
      <div className={styles.calendarToolbar}>
        <Button variant="outline" size="small" onClick={() => setMonday(weekStart(today))}>
          Today
        </Button>
        <button type="button" className={styles.iconButton} aria-label="Previous week" onClick={() => setMonday(addDays(monday, -7))}>
          <BookingIcon name="chevronLeft" />
        </button>
        <button type="button" className={styles.iconButton} aria-label="Next week" onClick={() => setMonday(addDays(monday, 7))}>
          <BookingIcon name="chevronRight" />
        </button>
        <h2 className={styles.calendarRange}>
          {formatDay(monday, { withYear: false })} – {formatDay(sunday)}
        </h2>
        <Link to="/provider/availability?tab=blocked" className={`shared-btn shared-btn--outline shared-btn--small ${styles.btnLink}`}>
          <span>Block a date</span>
        </Link>
      </div>

      {loading && (
        <div className={styles.card} aria-busy="true" aria-label="Loading calendar">
          <Skeleton variant="rect" height={320} />
        </div>
      )}

      {!loading && result.error && (
        <Alert
          variant="error"
          title="The calendar could not be loaded"
          action={{ label: 'Try again', onClick: () => setAttempt((n) => n + 1) }}
        >
          {result.error.message ?? 'Please check your connection and try again.'}
        </Alert>
      )}

      {!loading && !result.error && (
        <div className={`${styles.card} ${styles.weekCard}`}>
          <div className={styles.weekScroll}>
            <div className={styles.weekGrid} role="grid" aria-label="Week calendar">
              <div className={styles.weekCorner} />
              {days.map((d) => (
                <div key={d.date} className={`${styles.weekHead} ${d.date === today ? styles.weekToday : ''}`} role="columnheader">
                  <span>{formatDay(d.date, { withYear: false }).split(',')[0].toUpperCase()}</span>
                  <strong>{Number(d.date.slice(8))}</strong>
                </div>
              ))}

              <div className={styles.weekHours} style={{ height }}>
                {hours.map((m) => (
                  <span key={m} style={{ height: HOUR_HEIGHT }}>
                    {hourLabel(m)}
                  </span>
                ))}
              </div>
              {days.map((d) => {
                const dayEvents = events.filter((e) => e.localDate === d.date)
                return (
                  <div
                    key={d.date}
                    className={`${styles.weekDay} ${d.blocked ? styles.weekBlocked : ''} ${!d.working && !d.blocked ? styles.weekOff : ''}`}
                    style={{ height, backgroundSize: `100% ${HOUR_HEIGHT}px` }}
                    role="gridcell"
                    aria-label={`${formatDay(d.date)}${d.blocked ? ', blocked' : !d.working ? ', day off' : ''}`}
                  >
                    {d.blocked && (
                      <span className={styles.weekBlockedLabel}>
                        Blocked{d.blockedReason ? ` · ${d.blockedReason.charAt(0)}${d.blockedReason.slice(1).toLowerCase()}` : ''}
                      </span>
                    )}
                    {!d.working && !d.blocked && <span className={styles.weekOffLabel}>Day off</span>}
                    {dayEvents.map((e) => {
                      const start = minutesOf(e.localStart) ?? range.from
                      let end = minutesOf(e.localEnd) ?? start + 60
                      if (end <= start) end = range.to
                      const tone = EVENT_TONE[e.status] ?? 'closed'
                      const name = result.names[e.bookingId]
                      return (
                        <Link
                          key={e.bookingId}
                          to={providerBookingPath(e.bookingId)}
                          className={`${styles.weekEvent} ${styles[`event-${tone}`]}`}
                          style={{
                            top: ((start - range.from) / 60) * HOUR_HEIGHT + 2,
                            height: Math.max(28, ((end - start) / 60) * HOUR_HEIGHT - 4),
                          }}
                        >
                          <strong>{e.serviceTitle ?? 'Booking'}</strong>
                          <span>
                            {e.status === S.CONFIRMED ? '' : `${statusMeta(e.status).label} · `}
                            {name ? `${name} · ` : ''}
                            {formatClock(e.localStart)}
                          </span>
                        </Link>
                      )
                    })}
                  </div>
                )
              })}
            </div>
          </div>
          <div className={styles.legend} aria-hidden="true">
            <span><i className={`${styles.legendDot} ${styles['event-confirmed']}`} /> Confirmed</span>
            <span><i className={`${styles.legendDot} ${styles['event-progress']}`} /> In progress</span>
            <span><i className={`${styles.legendDot} ${styles['event-payment']}`} /> Awaiting payment</span>
            <span><i className={`${styles.legendDot} ${styles['event-pending']}`} /> Pending request</span>
            <span><i className={`${styles.legendDot} ${styles['event-completed']}`} /> Completed</span>
            <span><i className={`${styles.legendDot} ${styles.weekBlocked}`} /> Blocked date</span>
            <span><i className={`${styles.legendDot} ${styles.weekOff}`} /> Not working</span>
          </div>
        </div>
      )}
      <CalendarSyncCard />
    </div>
  )
}
