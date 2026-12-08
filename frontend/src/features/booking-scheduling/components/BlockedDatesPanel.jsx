import { useContext, useEffect, useMemo, useState } from 'react'

import { Alert, Skeleton, useToast } from '../../../shared/components/feedback'
import { Button, Input, Modal, Select } from '../../../shared/components/forms'
import { AuthContext } from '../../auth/context/authContextValue'
import { BLOCK_REASONS } from '../config/providerBooking'
import { useClosedDays } from '../hooks/useClosedDays'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import {
  blockDate,
  deleteBlockedDate,
  getBlockDateImpact,
  getBlockedDates,
  getCustomerNames,
  getRescheduleSlots,
} from '../services/providerBookingApi'
import { addDays, formatClock, formatDay, formatMoney, formatTimeRange, todayKey } from '../utils/format'
import styles from '../booking.module.css'
import { StatusBadge } from './BookingParts'
import { CancelBookingModal } from './CancelBookingModal'
import { MonthCalendar } from './SlotPicker'

const BLOCK_ERRORS = {
  BLOCKED_DATE_EXISTS: 'This date is already blocked.',
  BLOCK_DATE_PAYMENT_IN_PROGRESS: 'A customer is paying for a booking on this date. Try again after the payment.',
  DECISION_REQUIRED: 'Something changed on this date. Choose again for each booking.',
  NEW_TIME_REQUIRED: 'Choose the new time for each booking you want to move.',
  NEW_TIME_ON_BLOCKED_DATE: 'The new time must be on another date.',
  BOOKING_BUSY: 'Bookings on this date are changing right now. Please try again.',
}

function reasonLabel(reason) {
  return BLOCK_REASONS.find((r) => r.value === reason)?.label ?? reason
}

const DAY_STATUS_TEXT = {
  DAY_OFF: "You don't work on this day.",
  BLOCKED: 'This date is blocked.',
}

function monthOf(dateKey) {
  return { year: Number(dateKey.slice(0, 4)), month: Number(dateKey.slice(5, 7)) - 1 }
}

/**
 * Choose a new time for one booking: a day in the calendar (days off and blocked days greyed out), then one of
 * the free times on it. A problem with the chosen day is explained with the server's own message.
 */
function NewTimePicker({ bookingId, providerId, minDate, maxDate, blockingDate, value, onChange }) {
  const [date, setDate] = useState('')
  const [month, setMonth] = useState(() => monthOf(blockingDate ?? minDate))
  const [slots, setSlots] = useState({ key: null, list: [], dayStatus: null, error: null })
  const closed = useClosedDays(providerId, month.year, month.month)
  // The date being blocked cannot take the new time either.
  const closedDays = useMemo(() => {
    if (!blockingDate) return closed
    const next = new Map(closed)
    next.set(blockingDate, 'blocked')
    return next
  }, [closed, blockingDate])

  useEffect(() => {
    if (!date) return undefined
    const controller = new AbortController()
    getRescheduleSlots(bookingId, date, controller.signal)
      .then((data) => setSlots({ key: date, list: data?.slots ?? [], dayStatus: data?.dayStatus ?? null, error: null }))
      .catch((error) => {
        if (!isRequestCancelled(error)) setSlots({ key: date, list: [], dayStatus: null, error: parseBookingError(error) })
      })
    return () => controller.abort()
  }, [bookingId, date])

  const ready = slots.key === date
  const problem = !ready
    ? null
    : slots.error
      ? (slots.error.message ?? 'Please check your connection and try again.')
      : slots.list.length === 0
        ? (DAY_STATUS_TEXT[slots.dayStatus] ?? 'No free times on this date. Please choose another date.')
        : null
  return (
    <div className={styles.stack}>
      <MonthCalendar
        bare
        label="New date"
        year={month.year}
        month={month.month}
        selectedDate={date || null}
        minDate={minDate}
        maxDate={maxDate}
        closedDays={closedDays}
        onMonthChange={(delta) =>
          setMonth(({ year, month: m }) => {
            const index = year * 12 + m + delta
            return { year: Math.floor(index / 12), month: index % 12 }
          })
        }
        onSelect={(dateKey) => {
          setDate(dateKey)
          onChange(null)
        }}
      />
      <Select
        label="New time"
        placeholder={!date ? 'Choose a date first' : !ready ? 'Loading times…' : slots.list.length ? 'Choose a time' : 'No free times'}
        value={value ?? ''}
        disabled={!date || !ready || slots.list.length === 0}
        onChange={(e) => onChange(e.target.value || null)}
        options={(ready ? slots.list : []).map((s) => ({ value: s.start, label: formatClock(s.localStart) }))}
        error={problem ?? undefined}
      />
    </div>
  )
}

/** Block Date (S14, C-05): pick a day, decide for each confirmed booking, then block it. Also lists blocked dates. */
export function BlockedDatesPanel() {
  const toast = useToast()
  const auth = useContext(AuthContext)
  const providerId = auth?.user?.id ?? null
  const today = todayKey()
  const maxDate = addDays(today, 365)
  const [month, setMonth] = useState({ year: Number(today.slice(0, 4)), month: Number(today.slice(5, 7)) - 1 })
  const [selected, setSelected] = useState(null)
  const [impact, setImpact] = useState({ key: null, data: null, names: {}, error: null })
  // Decisions belong to one impact check (date + attempt). A new check (e.g. after a failed submit) starts empty,
  // so a choice made against old data (a reschedule that is no longer allowed, a time now taken) is never resent.
  const [decisionState, setDecisionState] = useState({ key: null, map: {} })
  const [recheckedKey, setRecheckedKey] = useState(null)
  const [reason, setReason] = useState('PERSONAL')
  const [note, setNote] = useState('')
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState(null)
  const [listAttempt, setListAttempt] = useState(0)
  const [blocked, setBlocked] = useState({ key: null, list: [], error: false })
  const [removing, setRemoving] = useState(null)
  const [removeBusy, setRemoveBusy] = useState(false)
  const [impactAttempt, setImpactAttempt] = useState(0)
  // A confirmed booking the provider chose to cancel from here (third choice next to Keep / Request new time).
  const [cancelling, setCancelling] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    getBlockedDates({ from: today, to: maxDate }, controller.signal)
      .then((list) => setBlocked({ key: listAttempt, list, error: false }))
      .catch((error) => {
        if (!isRequestCancelled(error)) setBlocked({ key: listAttempt, list: [], error: true })
      })
    return () => controller.abort()
  }, [listAttempt, today, maxDate])

  const impactKey = selected ? `${selected}#${impactAttempt}` : null
  useEffect(() => {
    if (!selected) return undefined
    const controller = new AbortController()
    getBlockDateImpact(selected, controller.signal)
      .then(async (data) => {
        const ids = [...(data?.confirmedBookings ?? []), ...(data?.awaitingPayment ?? [])].map((i) => i.bookingId)
        const names = await getCustomerNames(ids, controller.signal)
        if (!controller.signal.aborted) setImpact({ key: impactKey, data, names, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setImpact({ key: impactKey, data: null, names: {}, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [selected, impactKey])

  const choose = (dateKey) => {
    setSelected(dateKey)
    setDecisionState({ key: null, map: {} })
    setRecheckedKey(null)
    setSubmitError(null)
  }

  const alreadyBlocked = blocked.list.find((b) => b.date === selected)
  const ready = impact.key === impactKey && impactKey
  const data = ready ? impact.data : null
  const confirmed = data?.confirmedBookings ?? []
  const pending = data?.pendingRequests ?? []
  const paying = data?.awaitingPayment ?? []
  const decisions = decisionState.key === impactKey ? decisionState.map : {}
  const missing = confirmed.filter((b) => {
    const d = decisions[b.bookingId]
    return !d || (d.action === 'REQUEST_NEW_TIME' && (!b.canRequestNewTime || !d.newSlotStart))
  })
  const canSubmit = ready && data && !impact.error && paying.length === 0 && missing.length === 0 && !alreadyBlocked

  const setDecision = (bookingId, patch) =>
    setDecisionState((current) => {
      const map = current.key === impactKey ? current.map : {}
      return { key: impactKey, map: { ...map, [bookingId]: { ...map[bookingId], ...patch } } }
    })

  const submit = async () => {
    setSubmitting(true)
    setSubmitError(null)
    try {
      const result = await blockDate({
        date: selected,
        reason,
        note,
        decisions: confirmed.map((b) => ({
          bookingId: b.bookingId,
          action: decisions[b.bookingId].action,
          newSlotStart: decisions[b.bookingId].action === 'REQUEST_NEW_TIME' ? decisions[b.bookingId].newSlotStart : null,
        })),
      })
      const declined = result?.declinedBookingIds?.length ?? 0
      toast.success(
        `${formatDay(selected, { withYear: false })} is blocked.${declined ? ` ${declined} pending request${declined > 1 ? 's were' : ' was'} declined.` : ''}`,
      )
      setSelected(null)
      setNote('')
      setDecisionState({ key: null, map: {} })
      setRecheckedKey(null)
      setListAttempt((n) => n + 1)
    } catch (error) {
      const parsed = parseBookingError(error)
      setSubmitError(BLOCK_ERRORS[parsed.code] ?? parsed.message ?? 'The date could not be blocked. Please try again.')
      // Check the date again; the earlier choices are cleared with it (they were made for the old check).
      const next = impactAttempt + 1
      setImpactAttempt(next)
      setRecheckedKey(`${selected}#${next}`)
    } finally {
      setSubmitting(false)
    }
  }

  const remove = async () => {
    setRemoveBusy(true)
    try {
      await deleteBlockedDate(removing.id)
      toast.success(`${formatDay(removing.date, { withYear: false })} is open for bookings again.`)
      setRemoving(null)
      setListAttempt((n) => n + 1)
    } catch (error) {
      toast.error(parseBookingError(error).message ?? 'The date could not be unblocked. Please try again.')
    } finally {
      setRemoveBusy(false)
    }
  }

  // The calendar greys out the provider's days off and marks dates already blocked (they open to unblock).
  // An existing block always stays open (to see or remove it), also on a day that is now a weekly day off or
  // when one of the two lists is out of date: blocks from either source are marked, and never greyed out.
  const closed = useClosedDays(providerId, month.year, month.month)
  const blockedMarks = useMemo(() => {
    const marks = new Map()
    closed.forEach((kind, date) => {
      if (kind === 'blocked') marks.set(date, 'Blocked')
    })
    blocked.list.forEach((b) => marks.set(b.date, `Blocked – ${reasonLabel(b.reason)}`))
    return marks
  }, [closed, blocked.list])
  const daysOff = useMemo(
    () => new Map([...closed].filter(([date, kind]) => kind === 'off' && !blockedMarks.has(date))),
    [closed, blockedMarks],
  )

  const onBookingCancelled = (result) => {
    const id = cancelling?.id
    setCancelling(null)
    const penalty = Number(result?.paid?.penaltyAmount)
    toast.success(
      penalty > 0
        ? `Booking cancelled. The customer gets a full refund; ${formatMoney(penalty, result.paid.currency)} will be deducted from your earnings.`
        : 'Booking cancelled. The customer has been told.',
    )
    // Check the date again; the choices for the other bookings are kept.
    const next = impactAttempt + 1
    setDecisionState((current) => {
      const map = { ...(current.key === impactKey ? current.map : {}) }
      delete map[id]
      return { key: `${selected}#${next}`, map }
    })
    setImpactAttempt(next)
  }

  const changeMonth = (delta) =>
    setMonth(({ year, month: m }) => {
      const index = year * 12 + m + delta
      return { year: Math.floor(index / 12), month: index % 12 }
    })

  return (
    <div className={styles.page}>
      <div className={styles.blockGrid}>
        <div className={styles.mainColumn}>
          <MonthCalendar
            year={month.year}
            month={month.month}
            selectedDate={selected}
            minDate={today}
            maxDate={maxDate}
            onSelect={choose}
            onMonthChange={changeMonth}
            closedDays={daysOff}
            markedDays={blockedMarks}
            markedLegend="Blocked"
          />
          {selected && !alreadyBlocked && (
            <section className={styles.card} aria-label="Reason">
              <div className={styles.stack}>
                <Select
                  label="Reason (only you see this)"
                  value={reason}
                  onChange={(e) => setReason(e.target.value)}
                  options={BLOCK_REASONS}
                />
                <Input label="Note" placeholder="Optional" maxLength={200} value={note} onChange={(e) => setNote(e.target.value)} />
              </div>
            </section>
          )}
        </div>

        <div className={styles.mainColumn}>
          <section className={styles.card} aria-live="polite">
            {!selected && (
              <p className={styles.muted} style={{ margin: 0 }}>
                Choose a date in the calendar to block it. Customers can&apos;t book a blocked date.
              </p>
            )}
            {selected && alreadyBlocked && (
              <>
                <h2 className={styles.cardTitle}>{formatDay(selected)}</h2>
                <p className={styles.muted}>This date is already blocked ({reasonLabel(alreadyBlocked.reason)}).</p>
              </>
            )}
            {selected && !alreadyBlocked && !ready && <Skeleton variant="rect" height={120} />}
            {selected && !alreadyBlocked && ready && impact.error && (
              <Alert variant="error" title="Bookings on this date could not be checked">
                {impact.error.message ?? 'Please try again.'}
              </Alert>
            )}
            {selected && !alreadyBlocked && ready && data && (
              <>
                <h2 className={styles.cardTitle} style={{ marginBottom: 6 }}>
                  {formatDay(selected)}
                  {confirmed.length > 0 ? ` · ${confirmed.length} booking${confirmed.length > 1 ? 's' : ''} on this day` : ''}
                </h2>
                {confirmed.length === 0 && pending.length === 0 && paying.length === 0 && (
                  <p className={styles.muted}>No bookings on this day. You can block it straight away.</p>
                )}
                {confirmed.length > 0 && recheckedKey === impactKey && (
                  <Alert variant="warning" title="Choose again">
                    We checked this date again. Your earlier choices were cleared because the bookings may have changed.
                  </Alert>
                )}
                {confirmed.length > 0 && (
                  <p className={styles.muted}>Choose what to do with each confirmed booking before blocking.</p>
                )}
                <ul className={styles.impactList}>
                  {confirmed.map((b) => {
                    const decision = decisions[b.bookingId]
                    return (
                      <li key={b.bookingId} className={styles.impactItem}>
                        <div className={styles.bookingTitleRow} style={{ justifyContent: 'space-between' }}>
                          <div>
                            <p className={styles.providerName} style={{ margin: 0 }}>
                              {formatClock(b.localStart)} · {b.serviceTitle}
                            </p>
                            <p className={styles.small} style={{ margin: 0 }}>{impact.names[b.bookingId] ?? b.ref}</p>
                          </div>
                          <StatusBadge status={b.status} />
                        </div>
                        <div className={styles.actions} style={{ justifyContent: 'flex-start' }} role="group" aria-label="Decision">
                          <button
                            type="button"
                            className={`${styles.chip} ${decision?.action === 'KEEP' ? styles.chipActive : ''}`}
                            aria-pressed={decision?.action === 'KEEP'}
                            onClick={() => setDecision(b.bookingId, { action: 'KEEP', newSlotStart: null })}
                          >
                            Keep
                          </button>
                          <button
                            type="button"
                            className={`${styles.chip} ${decision?.action === 'REQUEST_NEW_TIME' ? styles.chipActive : ''}`}
                            aria-pressed={decision?.action === 'REQUEST_NEW_TIME'}
                            disabled={!b.canRequestNewTime}
                            title={b.canRequestNewTime ? undefined : 'No reschedules left or too close to the start'}
                            onClick={() => setDecision(b.bookingId, { action: 'REQUEST_NEW_TIME', newSlotStart: null })}
                          >
                            Request new time
                          </button>
                          <button
                            type="button"
                            className={`${styles.chip} ${styles.chipDanger}`}
                            onClick={() =>
                              setCancelling({
                                id: b.bookingId,
                                status: b.status,
                                serviceTitle: b.serviceTitle,
                                slotStart: b.slotStart,
                                localDate: selected,
                                localStart: b.localStart,
                                localEnd: b.localEnd,
                              })
                            }
                          >
                            Cancel booking
                          </button>
                        </div>
                        {decision?.action === 'KEEP' && (
                          <p className={styles.small} style={{ margin: 0 }}>
                            You will still do this job. Only new bookings are stopped on this date.
                          </p>
                        )}
                        {decision?.action === 'REQUEST_NEW_TIME' && (
                          <NewTimePicker
                            bookingId={b.bookingId}
                            providerId={providerId}
                            blockingDate={selected}
                            minDate={today}
                            maxDate={maxDate}
                            value={decision.newSlotStart}
                            onChange={(start) => setDecision(b.bookingId, { newSlotStart: start })}
                          />
                        )}
                      </li>
                    )
                  })}
                </ul>
                {pending.length > 0 && (
                  <Alert variant="info">
                    {pending.length} pending request{pending.length > 1 ? 's' : ''} on this date will be{' '}
                    <strong>declined automatically</strong> (no penalty).
                  </Alert>
                )}
                {paying.length > 0 && (
                  <Alert variant="warning" title="A payment is in progress on this date">
                    {paying.map((b) => `${formatTimeRange(b.localStart, b.localEnd)} · ${b.serviceTitle}`).join(', ')}. You
                    can block this date after the payment is finished or the request expires.
                  </Alert>
                )}
              </>
            )}
          </section>

          <section className={styles.card} aria-labelledby="bk-blocked-title">
            <h2 id="bk-blocked-title" className={styles.cardTitle}>
              Upcoming blocked dates
            </h2>
            {blocked.key !== listAttempt && <Skeleton width="60%" />}
            {blocked.key === listAttempt && blocked.error && (
              <p className={styles.muted}>Blocked dates could not be loaded.</p>
            )}
            {blocked.key === listAttempt && !blocked.error && blocked.list.length === 0 && (
              <p className={styles.muted} style={{ margin: 0 }}>No blocked dates.</p>
            )}
            {blocked.list.length > 0 && (
              <ul className={styles.blockedList}>
                {blocked.list.map((b) => (
                  <li key={b.id}>
                    <span>
                      <strong>{formatDay(b.date)}</strong>
                      <span className={styles.small}> · {reasonLabel(b.reason)}{b.note ? ` – ${b.note}` : ''}</span>
                    </span>
                    <button type="button" className={`${styles.linkButton} ${styles.dangerLink}`} onClick={() => setRemoving(b)}>
                      Remove
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </section>
        </div>
      </div>

      {submitError && <Alert variant="error">{submitError}</Alert>}
      {selected && !alreadyBlocked && (
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={() => choose(null)} disabled={submitting}>
            Cancel
          </Button>
          <Button onClick={submit} loading={submitting} disabled={!canSubmit}>
            Block {formatDay(selected, { withYear: false })}
          </Button>
        </div>
      )}

      <CancelBookingModal
        booking={cancelling}
        isOpen={Boolean(cancelling)}
        onClose={() => setCancelling(null)}
        onCancelled={onBookingCancelled}
      />

      <Modal
        isOpen={Boolean(removing)}
        onClose={() => !removeBusy && setRemoving(null)}
        title="Unblock this date?"
        description={removing ? formatDay(removing.date) : ''}
        footer={
          <div className={styles.modalActions}>
            <Button variant="outline" onClick={() => setRemoving(null)} disabled={removeBusy}>
              Keep blocked
            </Button>
            <Button onClick={remove} loading={removeBusy}>
              Unblock
            </Button>
          </div>
        }
      >
        <p className={styles.muted} style={{ margin: 0 }}>
          Customers can book this date again within your working hours.
        </p>
      </Modal>
    </div>
  )
}
