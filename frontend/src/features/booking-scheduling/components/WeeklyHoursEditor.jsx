import { useEffect, useMemo, useState } from 'react'

import { Alert, Skeleton, useToast } from '../../../shared/components/feedback'
import { Button, Select } from '../../../shared/components/forms'
import { BUFFER_OPTIONS, DAYS, TIME_OPTIONS } from '../config/providerBooking'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { getAvailability, updateAvailability } from '../services/providerBookingApi'
import { formatClock, minutesOf } from '../utils/format'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'

const DEFAULT_DAY = { enabled: false, startTime: '08:00', endTime: '17:00' }

/** Seven days in Monday → Sunday order, whatever the server returned. */
function toForm(availability) {
  const byDay = new Map((availability?.weeklyHours ?? []).map((d) => [d.dayOfWeek, d]))
  return {
    days: DAYS.map(({ value }) => {
      const d = byDay.get(value)
      return {
        dayOfWeek: value,
        enabled: Boolean(d?.enabled),
        startTime: d?.startTime ?? DEFAULT_DAY.startTime,
        endTime: d?.endTime ?? DEFAULT_DAY.endTime,
      }
    }),
    bufferMinutes: String(availability?.bufferMinutes ?? 30),
  }
}

function hoursText(day) {
  const minutes = minutesOf(day.endTime) - minutesOf(day.startTime)
  if (!(minutes > 0)) return ''
  const h = Math.floor(minutes / 60)
  const m = minutes % 60
  return m ? `${h}h ${m}m` : `${h}h`
}

function timeOptions(current) {
  const list = TIME_OPTIONS.includes(current) || !current ? TIME_OPTIONS : [...TIME_OPTIONS, current].sort()
  return list.map((t) => ({ value: t, label: formatClock(t) }))
}

/** Weekly Availability (S13): working hours per day and the buffer between bookings (C-06). */
export function WeeklyHoursEditor() {
  const toast = useToast()
  const [attempt, setAttempt] = useState(0)
  const [loaded, setLoaded] = useState({ key: null, form: null, error: null })
  const [form, setForm] = useState(null)
  const [saving, setSaving] = useState(false)
  const [saveError, setSaveError] = useState(null)

  useEffect(() => {
    const controller = new AbortController()
    getAvailability(controller.signal)
      .then((data) => {
        if (controller.signal.aborted) return
        const initial = toForm(data)
        setLoaded({ key: attempt, form: initial, error: null })
        setForm(initial)
      })
      .catch((error) => {
        if (controller.signal.aborted || isRequestCancelled(error)) return
        const parsed = parseBookingError(error)
        // No availability saved yet: start from an empty week.
        if (parsed.status === 404) {
          const initial = toForm(null)
          setLoaded({ key: attempt, form: initial, error: null })
          setForm(initial)
        } else {
          setLoaded({ key: attempt, form: null, error: parsed })
        }
      })
    return () => controller.abort()
  }, [attempt])

  const errors = useMemo(() => {
    const result = {}
    form?.days.forEach((d) => {
      if (d.enabled && !(minutesOf(d.endTime) > minutesOf(d.startTime))) {
        result[d.dayOfWeek] = 'End time must be after the start time'
      }
    })
    return result
  }, [form])

  if (loaded.key !== attempt) {
    return (
      <div className={styles.card} aria-busy="true" aria-label="Loading availability">
        {[0, 1, 2, 3].map((i) => (
          <div key={i} style={{ marginBottom: 16 }}>
            <Skeleton height={40} variant="rect" />
          </div>
        ))}
      </div>
    )
  }

  if (loaded.error) {
    return (
      <Alert variant="error" title="Your availability could not be loaded" action={{ label: 'Try again', onClick: () => setAttempt((n) => n + 1) }}>
        {loaded.error.message ?? 'Please check your connection and try again.'}
      </Alert>
    )
  }

  const changed = JSON.stringify(form) !== JSON.stringify(loaded.form)
  const setDay = (dayOfWeek, patch) =>
    setForm((current) => ({ ...current, days: current.days.map((d) => (d.dayOfWeek === dayOfWeek ? { ...d, ...patch } : d)) }))

  const save = async () => {
    if (Object.keys(errors).length > 0) return
    setSaving(true)
    setSaveError(null)
    try {
      const saved = await updateAvailability({
        weeklyHours: form.days.map((d) => ({
          dayOfWeek: d.dayOfWeek,
          enabled: d.enabled,
          startTime: d.enabled ? d.startTime : null,
          endTime: d.enabled ? d.endTime : null,
        })),
        bufferMinutes: Number(form.bufferMinutes),
      })
      const next = toForm(saved)
      setLoaded((current) => ({ ...current, form: next }))
      setForm(next)
      toast.success('Availability saved. New bookings use these hours.')
    } catch (error) {
      setSaveError(parseBookingError(error).message ?? 'Your changes could not be saved. Please try again.')
    } finally {
      setSaving(false)
    }
  }

  return (
    <div className={styles.twoColumn}>
      <section className={styles.card} aria-label="Weekly hours">
        <ul className={styles.weekRows}>
          {form.days.map((d) => {
            const label = DAYS.find((x) => x.value === d.dayOfWeek).label
            return (
              <li key={d.dayOfWeek} className={styles.weekRow}>
                <label className={styles.switchLabel}>
                  <input
                    type="checkbox"
                    role="switch"
                    className={styles.switch}
                    checked={d.enabled}
                    onChange={(e) => setDay(d.dayOfWeek, { enabled: e.target.checked })}
                    aria-label={`${label} working`}
                  />
                  <span className={d.enabled ? styles.dayName : `${styles.dayName} ${styles.dayNameOff}`}>{label}</span>
                </label>
                {d.enabled ? (
                  <div className={styles.timeRange}>
                    <Select
                      aria-label={`${label} start`}
                      value={d.startTime}
                      onChange={(e) => setDay(d.dayOfWeek, { startTime: e.target.value })}
                      options={timeOptions(d.startTime)}
                    />
                    <span className={styles.small}>to</span>
                    <Select
                      aria-label={`${label} end`}
                      value={d.endTime}
                      onChange={(e) => setDay(d.dayOfWeek, { endTime: e.target.value })}
                      options={timeOptions(d.endTime)}
                      error={errors[d.dayOfWeek]}
                    />
                    <span className={styles.small}>{hoursText(d)}</span>
                  </div>
                ) : (
                  <span className={`${styles.badge} ${styles['tone-closed']}`}>Not working</span>
                )}
              </li>
            )
          })}
        </ul>
      </section>

      <div className={styles.sideColumn}>
        <section className={styles.card} aria-labelledby="bk-buffer-title">
          <h2 id="bk-buffer-title" className={styles.cardTitle}>
            Buffer between bookings
          </h2>
          <Select
            aria-labelledby="bk-buffer-title"
            value={form.bufferMinutes}
            onChange={(e) => setForm((current) => ({ ...current, bufferMinutes: e.target.value }))}
            options={BUFFER_OPTIONS}
            helperText="Gives you travel time between jobs (0 – 120 min)."
          />
        </section>
        <section className={styles.card} aria-labelledby="bk-notice-title">
          <h2 id="bk-notice-title" className={styles.cardTitle}>
            Minimum notice
          </h2>
          <div className={styles.service}>
            <span className={styles.selectedTimeIcon} style={{ width: 44, height: 44 }}>
              <BookingIcon name="clock" size={20} />
            </span>
            <div>
              <p className={styles.providerName} style={{ margin: 0 }}>3 hours</p>
              <p className={styles.small} style={{ margin: 0 }}>Set by the platform</p>
            </div>
          </div>
        </section>
        <Alert variant="info">Changes apply to new bookings only. Existing bookings are not changed.</Alert>
        {saveError && <Alert variant="error">{saveError}</Alert>}
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={() => setForm(loaded.form)} disabled={!changed || saving}>
            Discard
          </Button>
          <Button onClick={save} loading={saving} disabled={!changed || Object.keys(errors).length > 0}>
            Save changes
          </Button>
        </div>
      </div>
    </div>
  )
}
