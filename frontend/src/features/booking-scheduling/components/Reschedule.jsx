import { useEffect, useState } from 'react'

import { Alert } from '../../../shared/components/feedback'
import { Button, Modal, Select, Textarea } from '../../../shared/components/forms'
import { RESCHEDULE_ERRORS, RESCHEDULE_RULES } from '../config/scheduling'
import { useClosedDays } from '../hooks/useClosedDays'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import {
  approveReschedule,
  getNewTimeSlots,
  rejectReschedule,
  requestReschedule,
  withdrawReschedule,
} from '../services/schedulingApi'
import { addDays, dateKeyOf, formatClock, formatDateTime, formatDay, todayKey } from '../utils/format'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'
import { MonthCalendar } from './SlotPicker'

/** How far ahead a new date can be picked (same horizon as a new booking). */
const NEW_DATE_HORIZON_DAYS = 90

function errorText(error) {
  return RESCHEDULE_ERRORS[error.code] ?? error.message ?? 'Please check your connection and try again.'
}

const DAY_STATUS_TEXT = {
  DAY_OFF: "The provider doesn't work on this day.",
  BLOCKED: 'The provider is not available on this date.',
}

function monthOf(dateKey) {
  return { year: Number(dateKey.slice(0, 4)), month: Number(dateKey.slice(5, 7)) - 1 }
}

/** "Request new time" pop-up: a date, one of the provider's free times on it, and an optional note. */
export function RescheduleModal({ booking, isOpen, onClose, onRequested }) {
  const [date, setDate] = useState('')
  const [slots, setSlots] = useState({ key: null, list: [], dayStatus: null, error: null })
  // The calendar opens on the booking's month (or this month when the booking is in the past).
  const today = todayKey()
  const maxDate = addDays(today, NEW_DATE_HORIZON_DAYS)
  const [month, setMonth] = useState(null)
  const bookingDay = booking?.slotStart ? dateKeyOf(booking.slotStart) : today
  const shown = month ?? monthOf(date || (bookingDay > today ? bookingDay : today))
  const closedDays = useClosedDays(booking?.providerId, shown.year, shown.month, { enabled: Boolean(isOpen) })
  // Bumped to load the free times again for the same date (e.g. after the chosen time was taken).
  const [slotsAttempt, setSlotsAttempt] = useState(0)
  const [slotStart, setSlotStart] = useState('')
  const [note, setNote] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)
  const bookingId = booking?.id
  const slotsKey = isOpen && bookingId && date ? `${bookingId}#${date}#${slotsAttempt}` : null

  useEffect(() => {
    if (!slotsKey) return undefined
    const controller = new AbortController()
    getNewTimeSlots(bookingId, date, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setSlots({ key: slotsKey, list: data?.slots ?? [], dayStatus: data?.dayStatus ?? null, error: null })
        }
      })
      .catch((err) => {
        if (!controller.signal.aborted && !isRequestCancelled(err)) {
          setSlots({ key: slotsKey, list: [], dayStatus: null, error: parseBookingError(err) })
        }
      })
    return () => controller.abort()
  }, [slotsKey, bookingId, date])

  const ready = slots.key === slotsKey && Boolean(slotsKey)
  // The booking's current time is not a "new" time.
  const current = new Date(booking?.slotStart).getTime()
  const options = (ready ? slots.list : []).filter((s) => new Date(s.start).getTime() !== current)
  const chosen = options.some((s) => s.start === slotStart) ? slotStart : ''

  const reset = () => {
    setDate('')
    setSlotStart('')
    setNote('')
    setError(null)
    setMonth(null)
    setSlots({ key: null, list: [], dayStatus: null, error: null })
  }

  const changeMonth = (delta) => {
    const index = shown.year * 12 + shown.month + delta
    setMonth({ year: Math.floor(index / 12), month: index % 12 })
  }

  // Why there is no time to choose: the server's own message (e.g. a date too far ahead), or the day's status.
  const timesProblem = !ready
    ? null
    : slots.error
      ? errorText(slots.error)
      : options.length === 0
        ? (DAY_STATUS_TEXT[slots.dayStatus] ?? `No free times on ${formatDay(date, { withYear: false })}. Please choose another date.`)
        : null

  const close = () => {
    if (submitting) return
    reset()
    onClose()
  }

  const submit = async () => {
    if (!chosen) return
    setSubmitting(true)
    setError(null)
    try {
      const result = await requestReschedule(bookingId, { newSlotStart: chosen, note })
      setSubmitting(false)
      reset()
      onRequested(result)
    } catch (err) {
      setSubmitting(false)
      const parsed = parseBookingError(err)
      setError(errorText(parsed))
      if (parsed.code === 'RESCHEDULE_SLOT_UNAVAILABLE') {
        // Keep the date and the note; clear the taken time and load the free times of that date again.
        setSlotStart('')
        setSlotsAttempt((n) => n + 1)
      }
    }
  }

  return (
    <Modal
      isOpen={isOpen}
      onClose={close}
      title="Request a new time"
      description={booking ? `Now: ${formatDateTime(booking.slotStart)}` : ''}
      footer={
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={close} disabled={submitting}>
            Keep current time
          </Button>
          <Button onClick={submit} loading={submitting} disabled={!chosen}>
            Send request
          </Button>
        </div>
      }
    >
      <div className={styles.modalBody}>
        <p className={styles.muted}>
          The other party has to approve the new time. Until then the booking stays at the current time.
          {booking ? ` Moves left: ${booking.remainingReschedules}.` : ''}
        </p>
        <MonthCalendar
          bare
          label="New date"
          year={shown.year}
          month={shown.month}
          selectedDate={date || null}
          minDate={today}
          maxDate={maxDate}
          closedDays={closedDays}
          onMonthChange={changeMonth}
          onSelect={(dateKey) => {
            setDate(dateKey)
            setMonth(monthOf(dateKey))
            setSlotStart('')
          }}
        />
        <Select
          label="New time"
          placeholder={
            !date ? 'Choose a date first' : !ready ? 'Loading times…' : options.length ? 'Choose a time' : 'No free times'
          }
          value={chosen}
          disabled={!date || !ready || options.length === 0}
          onChange={(event) => setSlotStart(event.target.value)}
          options={options.map((s) => ({ value: s.start, label: formatClock(s.localStart) }))}
          error={timesProblem ?? undefined}
        />
        <Textarea
          label="Note (optional)"
          rows={3}
          maxLength={RESCHEDULE_RULES.NOTE_MAX}
          placeholder="E.g. I have to travel that day"
          value={note}
          onChange={(event) => setNote(event.target.value)}
        />
        {error && <Alert variant="error">{error}</Alert>}
      </div>
    </Modal>
  )
}

/** Errors that mean the card shows an old request: reload the booking to show the current one. */
const STALE_REQUEST = new Set(['RESCHEDULE_REQUEST_CHANGED', 'NO_PENDING_RESCHEDULE', 'RESCHEDULE_REQUEST_EXPIRED'])

/**
 * The open request for a new time. The one who asked can withdraw it; the other party approves or rejects it
 * before it expires. Every answer names this request's id, so it can never apply to a replacement request.
 * {@code onChanged(message, variant)} is called after an answer (or when the request turned out to be outdated)
 * so the page reloads the booking.
 */
export function PendingRescheduleCard({ booking, onChanged }) {
  const [busy, setBusy] = useState(null)
  const [error, setError] = useState(null)
  const request = booking?.pendingReschedule
  if (!request) {
    return null
  }
  const mine = request.requestedByRole === booking.viewerRole
  const otherParty = booking.viewerRole === 'PROVIDER' ? 'the customer' : 'the provider'
  const asker = request.requestedByRole === 'PROVIDER' ? 'The provider' : 'The customer'

  const run = async (action, call, messageOf) => {
    setBusy(action)
    setError(null)
    try {
      const result = await call(booking.id, request.id)
      setBusy(null)
      onChanged(messageOf(result), 'success')
    } catch (err) {
      setBusy(null)
      const parsed = parseBookingError(err)
      if (STALE_REQUEST.has(parsed.code)) {
        // Nothing was changed: show the current state of the booking instead of this old card.
        onChanged(errorText(parsed), 'warning')
        return
      }
      setError(errorText(parsed))
    }
  }

  return (
    <section className={styles.card} aria-labelledby="bk-resched-title">
      <h2 id="bk-resched-title" className={styles.cardTitle}>
        <BookingIcon name="calendar" size={20} /> {mine ? 'You asked for a new time' : `${asker} asked for a new time`}
      </h2>
      <dl className={styles.rows}>
        <div className={styles.row}>
          <dt>Current time</dt>
          <dd>{formatDateTime(request.previousSlotStart ?? booking.slotStart)}</dd>
        </div>
        <div className={styles.row}>
          <dt>New time</dt>
          <dd>{formatDateTime(request.proposedSlotStart)}</dd>
        </div>
        {request.note && (
          <div className={styles.row}>
            <dt>Note</dt>
            <dd style={{ fontWeight: 500 }}>{request.note}</dd>
          </div>
        )}
        {request.expiresAt && (
          <div className={styles.row}>
            <dt>Answer by</dt>
            <dd>{formatDateTime(request.expiresAt)}</dd>
          </div>
        )}
      </dl>
      <p className={styles.hint}>
        <BookingIcon name="info" size={16} />
        <span>
          {mine
            ? `Waiting for ${otherParty} to answer. If there is no answer in time, the booking keeps the current time.`
            : 'If you do not answer in time, the booking keeps the current time.'}
        </span>
      </p>
      {error && (
        <div style={{ marginTop: 12 }}>
          <Alert variant="error">{error}</Alert>
        </div>
      )}
      <div className={styles.actions} style={{ marginTop: 16 }}>
        {mine ? (
          <Button
            variant="outline"
            loading={busy === 'withdraw'}
            disabled={Boolean(busy)}
            onClick={() => run('withdraw', withdrawReschedule, () => 'Request for a new time withdrawn.')}
          >
            Withdraw request
          </Button>
        ) : (
          <>
            <Button
              variant="outline"
              loading={busy === 'reject'}
              disabled={Boolean(busy)}
              onClick={() =>
                run('reject', rejectReschedule, (result) =>
                  result?.slotStart
                    ? `New time rejected. The booking stays at ${formatDateTime(result.slotStart)}.`
                    : 'New time rejected. The booking keeps the current time.',
                )
              }
            >
              Keep current time
            </Button>
            <Button
              loading={busy === 'approve'}
              disabled={Boolean(busy)}
              onClick={() =>
                run('approve', approveReschedule, (result) =>
                  // The server's result is the truth for the new time.
                  result?.slotStart ? `Booking moved to ${formatDateTime(result.slotStart)}.` : 'New time approved.',
                )
              }
            >
              Approve new time
            </Button>
          </>
        )}
      </div>
    </section>
  )
}
