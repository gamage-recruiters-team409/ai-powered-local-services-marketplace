import { Select } from '../../../shared/components/forms'
import { SERIES_DEFAULT_VISITS, SERIES_FREQUENCIES, SERIES_MIN_VISITS, seriesFrequency } from '../config/scheduling'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'

const ONE_TIME = ''

/** "Repeat this booking" (C-10): one-time, or weekly / every 2 weeks / monthly with a number of visits. */
export function RepeatPicker({ value, onChange }) {
  const frequency = seriesFrequency(value?.frequency)
  const visitOptions = frequency
    ? Array.from({ length: frequency.maxVisits - SERIES_MIN_VISITS + 1 }, (_, i) => {
        const n = SERIES_MIN_VISITS + i
        return { value: String(n), label: `${n} visits` }
      })
    : []

  const changeFrequency = (event) => {
    const next = seriesFrequency(event.target.value)
    if (!next) {
      onChange(null)
      return
    }
    const visits = Math.min(value?.visits ?? SERIES_DEFAULT_VISITS, next.maxVisits)
    onChange({ frequency: next.value, visits })
  }

  return (
    <section className={styles.card} aria-labelledby="bk-repeat-title">
      <h2 id="bk-repeat-title" className={styles.cardTitle}>
        <BookingIcon name="repeat" size={20} /> Repeat this booking
      </h2>
      <div className={styles.formGrid}>
        <Select
          label="How often"
          value={frequency?.value ?? ONE_TIME}
          onChange={changeFrequency}
          options={[
            { value: ONE_TIME, label: 'Does not repeat' },
            ...SERIES_FREQUENCIES.map((f) => ({ value: f.value, label: f.label })),
          ]}
        />
        {frequency && (
          <Select
            label="Number of visits"
            value={String(value.visits)}
            onChange={(event) => onChange({ frequency: frequency.value, visits: Number(event.target.value) })}
            options={visitOptions}
          />
        )}
      </div>
      <p className={styles.hint}>
        <BookingIcon name="info" size={16} />
        <span>
          {frequency
            ? 'Same time on every visit. You will check each date before sending, and the provider accepts or declines the whole series.'
            : 'Need this service regularly? Choose how often to book every visit in one request.'}
        </span>
      </p>
    </section>
  )
}
