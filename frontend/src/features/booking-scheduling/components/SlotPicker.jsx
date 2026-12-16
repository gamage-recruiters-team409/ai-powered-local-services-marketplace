import { Skeleton } from '../../../shared/components/feedback'
import { formatClock, formatDay, monthGrid, monthTitle, partOfDay, todayKey } from '../utils/format'
import styles from '../booking.module.css'
import { EmptyBox } from './BookingParts'
import { BookingIcon } from './BookingIcon'

const WEEKDAYS = ['Mo', 'Tu', 'We', 'Th', 'Fr', 'Sa', 'Su']

const CLOSED_TEXT = {
  off: "The provider doesn't work on this day",
  blocked: 'The provider is not available on this date',
}

/**
 * Month calendar (Monday first). Dates before {@code minDate} or after {@code maxDate} cannot be picked, nor
 * days in {@code closedDays} (Map "yyyy-MM-dd" → 'off' | 'blocked'); free times are loaded for the picked date only.
 * {@code markedDays} (Map "yyyy-MM-dd" → label) highlights days that can still be picked (e.g. the provider's own
 * blocked dates, which they can open to unblock); a marked day is never disabled by {@code closedDays}.
 * {@code markedLegend} names them in the legend.
 */
export function MonthCalendar({
  year,
  month,
  selectedDate,
  minDate,
  maxDate,
  onSelect,
  onMonthChange,
  closedDays = null,
  markedDays = null,
  markedLegend = null,
  label = 'Choose a date',
  bare = false,
}) {
  const weeks = monthGrid(year, month)
  const firstOfMonth = `${year}-${String(month + 1).padStart(2, '0')}-01`
  const canGoBack = firstOfMonth > minDate
  const lastKey = weeks.flat().filter(Boolean).at(-1)
  const canGoForward = lastKey < maxDate

  return (
    <section className={bare ? styles.calendarBare : styles.card} aria-label={label}>
      <div className={styles.calendarHeader}>
        <button
          type="button"
          className={styles.iconButton}
          onClick={() => onMonthChange(-1)}
          disabled={!canGoBack}
          aria-label="Previous month"
        >
          <BookingIcon name="chevronLeft" />
        </button>
        <h2 className={styles.calendarTitle}>{monthTitle(year, month)}</h2>
        <button
          type="button"
          className={styles.iconButton}
          onClick={() => onMonthChange(1)}
          disabled={!canGoForward}
          aria-label="Next month"
        >
          <BookingIcon name="chevronRight" />
        </button>
      </div>

      <table className={styles.calendarTable}>
        <thead>
          <tr>
            {WEEKDAYS.map((d) => (
              <th key={d} scope="col">
                {d}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {weeks.map((week, i) => (
            <tr key={i}>
              {week.map((dateKey, j) => {
                if (!dateKey) {
                  return <td key={j} />
                }
                const outOfRange = dateKey < minDate || dateKey > maxDate
                // A marked day (e.g. the provider's own blocked date) stays open even if it is also closed.
                const mark = !outOfRange ? (markedDays?.get(dateKey) ?? null) : null
                const closed = mark ? null : (closedDays?.get(dateKey) ?? null)
                const disabled = outOfRange || Boolean(closed)
                const selected = dateKey === selectedDate && !disabled
                const reason = !outOfRange && closed ? CLOSED_TEXT[closed] : mark
                return (
                  <td key={dateKey}>
                    <button
                      type="button"
                      className={`${styles.day} ${selected ? styles.daySelected : ''} ${closed && !outOfRange ? styles.dayClosed : ''} ${mark ? styles.dayMarked : ''}`}
                      disabled={disabled}
                      aria-pressed={selected}
                      aria-label={reason ? `${formatDay(dateKey)} – ${reason}` : formatDay(dateKey)}
                      title={reason ?? undefined}
                      onClick={() => onSelect(dateKey)}
                    >
                      {Number(dateKey.slice(8))}
                    </button>
                  </td>
                )
              })}
            </tr>
          ))}
        </tbody>
      </table>

      <div className={styles.legend} aria-hidden="true">
        <span>
          <i className={styles.legendDot} /> Available
        </span>
        <span>
          <i className={`${styles.legendDot} ${styles.legendSelected}`} /> Selected
        </span>
        <span>
          <i className={`${styles.legendDot} ${styles.legendUnavailable}`} /> Unavailable
        </span>
        {markedLegend && (
          <span>
            <i className={`${styles.legendDot} ${styles.legendMarked}`} /> {markedLegend}
          </span>
        )}
      </div>
    </section>
  )
}

const PARTS = [
  { id: 'morning', label: 'Morning' },
  { id: 'afternoon', label: 'Afternoon' },
  { id: 'evening', label: 'Evening' },
]

/**
 * A working day without free times (WP05-DEF-005). The API does not say why, so the text must not claim
 * "fully booked": today it is usually the 3-hour notice; on other days bookings, the buffer or gaps that are
 * too short for this service.
 */
function noFreeTimesText(dateKey) {
  return dateKey === todayKey()
    ? "No times left today. Bookings need at least 3 hours' notice."
    : 'There are no free times on this date.'
}

const DAY_STATUS_TEXT = {
  DAY_OFF: "The provider isn't working on this date.",
  BLOCKED: 'The provider is not available on this date.',
}

/**
 * Free start times of one date, grouped into morning / afternoon / evening.
 * {@code result}: { loading, data, error }; data is the available-slots response.
 */
export function TimeSlotList({ dateKey, result, selectedStart, onSelect, nextAvailable, onShowNext, searching }) {
  const slots = result.data?.slots ?? []

  return (
    <section className={styles.card} aria-label="Available times">
      <div className={styles.cardHeaderRow}>
        <h2 className={styles.cardTitle}>Available times</h2>
        {dateKey && <span className={styles.muted}>{formatDay(dateKey, { withYear: false })}</span>}
      </div>

      {(result.loading || searching) && (
        <div aria-busy="true" aria-label="Loading times">
          <Skeleton width="40%" />
          <div className={styles.slotList} style={{ marginTop: 14 }}>
            {[0, 1, 2, 3].map((i) => (
              <Skeleton key={i} variant="rect" height={44} />
            ))}
          </div>
        </div>
      )}

      {!result.loading && !searching && result.error && (
        <EmptyBox icon="warning" title="Times could not be loaded" message={result.error} />
      )}

      {!result.loading && !searching && !result.error && result.data && slots.length === 0 && (
        <EmptyBox
          icon="calendar"
          title={`No times available on ${formatDay(dateKey, { withYear: false })}`}
          message={DAY_STATUS_TEXT[result.data.dayStatus] ?? noFreeTimesText(dateKey)}
          actionLabel={nextAvailable ? `See next available: ${formatDay(nextAvailable, { withYear: false })}` : undefined}
          onAction={nextAvailable ? onShowNext : undefined}
        />
      )}

      {!result.loading && !searching && slots.length > 0 && (
        <>
          {PARTS.map((part) => {
            const items = slots.filter((s) => partOfDay(s.localStart) === part.id)
            if (items.length === 0) {
              return null
            }
            return (
              <div key={part.id} className={styles.slotGroup}>
                <h3 className={styles.slotGroupTitle}>{part.label}</h3>
                <div className={styles.slotList}>
                  {items.map((slot) => {
                    const selected = slot.start === selectedStart
                    return (
                      <button
                        key={slot.start}
                        type="button"
                        className={`${styles.slot} ${selected ? styles.slotSelected : ''}`}
                        aria-pressed={selected}
                        onClick={() => onSelect(slot)}
                      >
                        {formatClock(slot.localStart)}
                      </button>
                    )
                  })}
                </div>
              </div>
            )
          })}
        </>
      )}

      <Notice />
    </section>
  )
}

function Notice() {
  return (
    <p className={styles.hint} style={{ marginTop: 18 }}>
      <BookingIcon name="info" size={18} />
      <span>
        Times are in Sri Lanka time. Bookings need at least <strong>3 hours&apos; notice</strong>.
      </span>
    </p>
  )
}
