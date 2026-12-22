import { useState } from 'react'

import { Button } from '../../../shared/components/forms'
import { BOOKING_SORTS, DEFAULT_BOOKING_SORT } from '../config/bookingStatus'
import { countOf } from '../utils/listFilters'
import styles from '../booking.module.css'
import { BookingIcon } from './BookingIcon'

/** Opens the browser's date picker when the field is clicked (typing a date still works). */
function openPicker(event) {
  try {
    event.currentTarget.showPicker?.()
  } catch {
    // Some browsers allow the picker only on a direct click; the field still works by typing.
  }
}

/**
 * Filters above a booking list: status chips with counts, smaller chips for one status of the chosen group,
 * a search (reference or service), a date range and the sort. Everything is kept in the URL by the page.
 *
 * {@code value}: { sort, from, to, q }; {@code onChange(patch)} changes some of them (the page goes back to 1).
 */
export function BookingListFilters({ groups, groupId, subId, counts, onGroup, onSub, value, onChange, label }) {
  const group = groups.find((g) => g.id === groupId) ?? groups[0]
  const [text, setText] = useState(value.q ?? '')
  const [lastQ, setLastQ] = useState(value.q ?? '')
  // The URL changed the search (back button, clear): show it in the field.
  if ((value.q ?? '') !== lastQ) {
    setLastQ(value.q ?? '')
    setText(value.q ?? '')
  }
  const filtered = Boolean(value.q || value.from || value.to)

  const submitSearch = (event) => {
    event.preventDefault()
    onChange({ q: text.trim() || null })
  }

  return (
    <div className={styles.listFilters}>
      <div className={styles.toolbar} role="group" aria-label={label}>
        {groups.map((g) => {
          const n = countOf(counts, g.statuses)
          return (
            <button
              key={g.id}
              type="button"
              className={`${styles.chip} ${g.id === group.id ? styles.chipActive : ''}`}
              aria-pressed={g.id === group.id}
              onClick={() => onGroup(g.id)}
            >
              {g.label}
              {n !== null && (
                <>
                  {' '}
                  <span className={styles.chipCount}>{n}</span>
                </>
              )}
            </button>
          )
        })}
      </div>

      {group.subs && (
        <div className={styles.subToolbar} role="group" aria-label={`Show ${group.label.toLowerCase()} bookings`}>
          {[{ id: null, label: `All ${group.label.toLowerCase()}`, statuses: group.statuses }, ...group.subs].map((sub) => {
            const n = countOf(counts, sub.statuses)
            const active = (subId ?? null) === sub.id
            return (
              <button
                key={sub.id ?? 'all'}
                type="button"
                className={`${styles.subChip} ${active ? styles.subChipActive : ''}`}
                aria-pressed={active}
                onClick={() => onSub(sub.id)}
              >
                {sub.label}
                {n !== null && (
                  <>
                    {' '}
                    <span className={styles.chipCount}>{n}</span>
                  </>
                )}
              </button>
            )
          })}
        </div>
      )}

      <div className={styles.filterBar}>
        <form className={styles.searchForm} role="search" onSubmit={submitSearch}>
          <label className={styles.visuallyHidden} htmlFor="booking-search">
            Search bookings
          </label>
          <span className={styles.searchIcon} aria-hidden="true">
            <BookingIcon name="search" size={18} />
          </span>
          <input
            id="booking-search"
            className={styles.filterInput}
            type="search"
            maxLength={50}
            placeholder="Search by reference or service"
            value={text}
            onChange={(event) => setText(event.target.value)}
          />
          <Button type="submit" variant="outline" size="small">
            Search
          </Button>
        </form>

        <label className={styles.filterField}>
          <span>From</span>
          <input
            className={styles.filterInput}
            type="date"
            value={value.from ?? ''}
            max={value.to || undefined}
            onClick={openPicker}
            onChange={(event) => onChange({ from: event.target.value || null })}
          />
        </label>
        <label className={styles.filterField}>
          <span>To</span>
          <input
            className={styles.filterInput}
            type="date"
            value={value.to ?? ''}
            min={value.from || undefined}
            onClick={openPicker}
            onChange={(event) => onChange({ to: event.target.value || null })}
          />
        </label>
        <label className={styles.filterField}>
          <span>Sort</span>
          <select
            className={styles.filterInput}
            value={value.sort ?? DEFAULT_BOOKING_SORT}
            onChange={(event) => onChange({ sort: event.target.value })}
          >
            {BOOKING_SORTS.map((s) => (
              <option key={s.value} value={s.value}>
                {s.label}
              </option>
            ))}
          </select>
        </label>
        {filtered && (
          <button
            type="button"
            className={styles.linkButton}
            onClick={() => {
              setText('')
              onChange({ q: null, from: null, to: null })
            }}
          >
            Clear filters
          </button>
        )}
      </div>
    </div>
  )
}
