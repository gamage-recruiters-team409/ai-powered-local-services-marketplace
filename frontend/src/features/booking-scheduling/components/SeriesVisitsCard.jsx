import { useEffect, useState } from 'react'

import { Alert, Skeleton } from '../../../shared/components/feedback'
import { Button, Select } from '../../../shared/components/forms'
import { seriesFrequency } from '../config/scheduling'
import { getAvailableSlots, isRequestCancelled } from '../services/bookingApi'
import { chosenVisits } from '../utils/scheduling'
import { formatClock, formatDay, formatMoney } from '../utils/format'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'

/** Another free time on the same date for a visit that is taken. */
function OtherTimePicker({ listing, visit, onPick }) {
  const [slots, setSlots] = useState({ loaded: false, list: [], error: false })

  useEffect(() => {
    const controller = new AbortController()
    getAvailableSlots(
      { providerId: listing.providerId, date: visit.localDate, durationMinutes: listing.durationMin },
      controller.signal,
    )
      .then((data) => setSlots({ loaded: true, list: data?.slots ?? [], error: false }))
      .catch((error) => {
        if (!isRequestCancelled(error)) setSlots({ loaded: true, list: [], error: true })
      })
    return () => controller.abort()
  }, [listing.providerId, listing.durationMin, visit.localDate])

  return (
    <div className={styles.newTime}>
      <Select
        label={`Another time on ${formatDay(visit.localDate, { withYear: false })}`}
        placeholder={!slots.loaded ? 'Loading times…' : slots.list.length ? 'Choose a time' : 'No free times on this date'}
        value=""
        disabled={!slots.loaded || slots.list.length === 0}
        onChange={(event) => {
          const slot = slots.list.find((s) => s.start === event.target.value)
          if (slot) onPick(slot)
        }}
        options={slots.list.map((s) => ({ value: s.start, label: formatClock(s.localStart) }))}
        error={slots.error ? 'Times could not be loaded' : undefined}
      />
    </div>
  )
}

/** S09: every visit of the recurring booking, with Skip / Add back and "Pick another time" for taken dates. */
export function SeriesVisitsCard({ listing, repeat, preview, choices, onChoose, onRetry }) {
  const [picking, setPicking] = useState(null)
  const frequency = seriesFrequency(repeat.frequency)

  if (preview.loading) {
    return (
      <section className={styles.card} aria-label="Your visits" aria-busy="true">
        <Skeleton height={140} />
      </section>
    )
  }

  if (preview.error) {
    return (
      <section className={styles.card} aria-labelledby="bk-visits-title">
        <h2 id="bk-visits-title" className={styles.cardTitle}>
          Your visits
        </h2>
        <Alert variant="error" title="The visit dates could not be checked" action={{ label: 'Try again', onClick: onRetry }}>
          {preview.error.message ?? 'Please check your connection and try again.'}
        </Alert>
      </section>
    )
  }

  const data = preview.data
  const chosen = chosenVisits(data, choices)
  const total = Number(data.pricePerVisit) * chosen.length
  // The server numbers visits from 1; the first one is the time the customer picked and cannot be skipped.
  const firstIndex = data.visits[0]?.index

  return (
    <section className={styles.card} aria-labelledby="bk-visits-title">
      <h2 id="bk-visits-title" className={styles.cardTitle}>
        Your visits · {frequency?.label ?? repeat.frequency}
      </h2>
      <ol className={styles.visitList}>
        {data.visits.map((visit) => {
          const choice = choices[visit.index] ?? {}
          const first = visit.index === firstIndex
          const moved = Boolean(choice.start)
          const included = !choice.skip && (visit.available || moved)
          const start = moved ? choice.localStart : visit.localStart
          return (
            <li key={visit.index} className={`${styles.visitItem} ${included ? '' : styles.visitSkipped}`}>
              <div className={styles.visitText}>
                <p className={styles.visitTitle}>
                  Visit {visit.index} · {formatDay(visit.localDate, { withYear: false })} · {formatClock(start)}
                </p>
                <p className={styles.small}>
                  {choice.skip
                    ? 'Skipped'
                    : moved
                      ? 'Another time on this date'
                      : visit.available
                        ? 'Available'
                        : 'Not available at this time'}
                </p>
              </div>
              <div className={styles.actions}>
                {!first && included && (
                  <Button variant="outline" size="small" onClick={() => onChoose(visit.index, { skip: true })}>
                    Skip
                  </Button>
                )}
                {!first && choice.skip && (
                  <Button variant="outline" size="small" onClick={() => onChoose(visit.index, null)}>
                    Add back
                  </Button>
                )}
                {!visit.available && !choice.skip && (
                  <Button variant="outline" size="small" onClick={() => setPicking(picking === visit.index ? null : visit.index)}>
                    {moved ? 'Change time' : 'Pick another time'}
                  </Button>
                )}
              </div>
              {picking === visit.index && (
                <OtherTimePicker
                  listing={listing}
                  visit={visit}
                  onPick={(slot) => {
                    onChoose(visit.index, { start: slot.start, localStart: slot.localStart, localEnd: slot.localEnd })
                    setPicking(null)
                  }}
                />
              )}
            </li>
          )
        })}
      </ol>
      {data.availableCount < data.visits.length && (
        <p className={styles.hint}>
          <BookingIcon name="info" size={16} />
          <span>Visits that are not available are left out unless you pick another time for them.</span>
        </p>
      )}
      <dl className={styles.rows} style={{ marginTop: 12 }}>
        <div className={styles.row}>
          <dt>Price per visit</dt>
          <dd>{formatMoney(data.pricePerVisit, data.currency)}</dd>
        </div>
        <div className={styles.row}>
          <dt>Estimated total ({chosen.length} visits)</dt>
          <dd>{formatMoney(total, data.currency)}</dd>
        </div>
      </dl>
      {chosen.length < 2 && (
        <div style={{ marginTop: 12 }}>
          <Alert variant="warning">A recurring booking needs at least 2 visits. Add a visit back or book a single visit.</Alert>
        </div>
      )}
    </section>
  )
}
