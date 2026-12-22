import { useCallback, useEffect, useState } from 'react'
import { useNavigate, useParams, useSearchParams } from 'react-router-dom'

import { PageLoader } from '../../../shared/components/feedback'
import { Button } from '../../../shared/components/forms'
import { CustomerPage } from '../../../shared/layouts/customer'
import { BookingSummaryCard } from '../components/BookingSummaryCard'
import { EmptyBox, ServiceLine } from '../components/BookingParts'
import { MonthCalendar, TimeSlotList } from '../components/SlotPicker'
import { RepeatPicker } from '../components/RepeatPicker'
import { repeatFromParams } from '../utils/scheduling'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { useBookableListing } from '../hooks/useBookableListing'
import { useClosedDays } from '../hooks/useClosedDays'
import { getAvailableSlots, isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { addDays, formatDuration, todayKey } from '../utils/format'
import { bookingFormPath, categorySearchPath, providerProfilePath } from '../routes/bookingPaths'
import styles from '../booking.module.css'

const DATE_KEY = /^\d{4}-\d{2}-\d{2}$/

/** First date from {@code fromDate} (inclusive) that has a free time, within {@code days}; null when none. */
async function findFirstAvailable({ providerId, durationMinutes, fromDate, days, maxDate, signal }) {
  for (let i = 0; i < days; i += 1) {
    const date = addDays(fromDate, i)
    if (date > maxDate) {
      return null
    }
    const data = await getAvailableSlots({ providerId, date, durationMinutes }, signal)
    if (data?.slots?.length > 0) {
      return date
    }
  }
  return null
}

function slotsErrorText(error) {
  const parsed = parseBookingError(error)
  if (parsed.code === 'PROVIDER_NOT_BOOKABLE' || parsed.code === 'INVALID_PROVIDER') {
    return 'This provider is not taking bookings right now.'
  }
  return parsed.message ?? 'Please check your connection and try again.'
}

/** Step 1 – Select Slot (S01): pick a date and a free start time for the listing. */
export function SelectSlotPage() {
  const { listingId } = useParams()
  const navigate = useNavigate()
  const [params, setParams] = useSearchParams()
  const { status, listing, provider } = useBookableListing(listingId)

  const minDate = todayKey()
  const maxDate = addDays(minDate, BOOKING_LIMITS.BOOKING_HORIZON_DAYS)
  const requested = params.get('date')
  const selectedDate = requested && DATE_KEY.test(requested) && requested >= minDate && requested <= maxDate ? requested : null
  // "Change" on the details page comes back with the chosen time (?slot=) so it is still selected.
  const returningSlot = params.get('slot')
  // Recurring choice (C-10) lives in the URL too, so Back from the form keeps it.
  const repeat = repeatFromParams(params)
  const setRepeat = (next) =>
    setParams((current) => {
      const url = new URLSearchParams(current)
      if (next) {
        url.set('repeat', next.frequency)
        url.set('visits', String(next.visits))
      } else {
        url.delete('repeat')
        url.delete('visits')
      }
      return url
    }, { replace: true })

  const [month, setMonth] = useState(() => {
    const base = selectedDate ?? minDate
    return { year: Number(base.slice(0, 4)), month: Number(base.slice(5, 7)) - 1 }
  })
  const [slots, setSlots] = useState({ key: null, data: null, error: null })
  // The chosen time belongs to one availability request (listing, provider, date, duration) – PR #81 F5.
  const [selection, setSelection] = useState({ key: null, slot: null })
  const [nextAvailable, setNextAvailable] = useState({ key: null, date: null })

  const providerId = listing?.providerId
  // No date in the URL yet: the first free date is being looked up.
  const searching = status === 'ready' && !selectedDate
  const durationMinutes = listing?.durationMin

  const selectDate = useCallback(
    (dateKey) => {
      setSelection({ key: null, slot: null })
      setMonth({ year: Number(dateKey.slice(0, 4)), month: Number(dateKey.slice(5, 7)) - 1 })
      setParams((current) => {
        const next = new URLSearchParams(current)
        next.set('date', dateKey)
        next.delete('slot')
        return next
      }, { replace: true })
    },
    [setParams],
  )

  // No date chosen yet: open on the first date with free times (up to 14 days ahead), else today.
  useEffect(() => {
    if (status !== 'ready' || selectedDate) {
      return undefined
    }
    const controller = new AbortController()
    findFirstAvailable({
      providerId,
      durationMinutes,
      fromDate: minDate,
      days: BOOKING_LIMITS.NEXT_AVAILABLE_SEARCH_DAYS,
      maxDate,
      signal: controller.signal,
    })
      .then((date) => {
        if (!controller.signal.aborted) {
          selectDate(date ?? minDate)
        }
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          selectDate(minDate)
        }
      })
    return () => controller.abort()
  }, [status, selectedDate, providerId, durationMinutes, minDate, maxDate, selectDate])

  const slotsKey =
    status === 'ready' && selectedDate ? `${listingId}#${providerId}#${selectedDate}#${durationMinutes}` : null

  useEffect(() => {
    if (status !== 'ready' || !selectedDate) {
      return undefined
    }
    const controller = new AbortController()
    getAvailableSlots({ providerId, date: selectedDate, durationMinutes }, controller.signal)
      .then((data) => {
        if (!controller.signal.aborted) {
          setSlots({ key: slotsKey, data, error: null })
        }
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setSlots({ key: slotsKey, data: null, error: slotsErrorText(error) })
        }
      })
    return () => controller.abort()
  }, [status, selectedDate, providerId, durationMinutes, slotsKey])

  const slotResult =
    slots.key === slotsKey && slotsKey
      ? { loading: false, data: slots.data, error: slots.error }
      : { loading: Boolean(slotsKey), data: null, error: null }

  const emptyDay = !slotResult.loading && slotResult.data && slotResult.data.slots?.length === 0

  // Valid only while it belongs to the current, successfully loaded availability and is still in it.
  const loadedSlots = !slotResult.loading && !slotResult.error ? (slotResult.data?.slots ?? []) : []
  const pickedSlot =
    selection.slot && selection.key === slotsKey && loadedSlots.some((s) => s.start === selection.slot.start)
      ? selection.slot
      : null
  // No new pick yet: the time chosen before "Change" stays selected while it is still free.
  const selectedSlot =
    pickedSlot ?? (selection.key === null && returningSlot ? loadedSlots.find((s) => s.start === returningSlot) ?? null : null)
  const chooseSlot = (slot) => setSelection({ key: slotsKey, slot })

  // The selected date has no free time: look for the next date that has.
  useEffect(() => {
    if (!emptyDay || nextAvailable.key === slotsKey) {
      return undefined
    }
    const controller = new AbortController()
    findFirstAvailable({
      providerId,
      durationMinutes,
      fromDate: addDays(selectedDate, 1),
      days: BOOKING_LIMITS.NEXT_AVAILABLE_SEARCH_DAYS,
      maxDate,
      signal: controller.signal,
    })
      .then((date) => {
        if (!controller.signal.aborted) {
          setNextAvailable({ key: slotsKey, date })
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          setNextAvailable({ key: slotsKey, date: null })
        }
      })
    return () => controller.abort()
  }, [emptyDay, nextAvailable.key, slotsKey, providerId, durationMinutes, selectedDate, maxDate])

  const closedDays = useClosedDays(providerId, month.year, month.month, { enabled: status === 'ready' })

  const changeMonth = (delta) => {
    setMonth(({ year, month: m }) => {
      const index = year * 12 + m + delta
      return { year: Math.floor(index / 12), month: index % 12 }
    })
  }

  const continueToDetails = () => {
    if (!selectedSlot) {
      return
    }
    navigate(bookingFormPath(listingId, selectedSlot.start, repeat), {
      state: { slot: selectedSlot, context: { listingId, providerId, durationMinutes } },
    })
  }

  const profileTo = providerId ? providerProfilePath(providerId) : null
  const breadcrumbs = [
    { label: 'Home', to: '/' },
    ...(listing?.categoryName
      ? [{ label: listing.categoryName, to: listing.categoryId ? categorySearchPath(listing.categoryId, listing.categoryName) : '/categories' }]
      : []),
    ...(listing?.title ? [{ label: listing.title, to: profileTo ?? undefined }] : []),
    { label: 'Book' },
  ]

  if (status === 'loading') {
    return <PageLoader label="Loading service" />
  }

  if (status !== 'ready') {
    return (
      <CustomerPage title="Book a service" breadcrumbs={[{ label: 'Home', to: '/' }, { label: 'Book' }]}>
        <div className={styles.card}>
          <EmptyBox
            icon={status === 'error' ? 'warning' : 'search'}
            title={
              status === 'notBookable'
                ? 'This service is not taking bookings right now'
                : status === 'notFound'
                  ? 'Service not found'
                  : 'The service could not be loaded'
            }
            message={
              status === 'error' ? 'Please check your connection and try again.' : 'You can find other providers in search.'
            }
            actionLabel="Find services"
            actionTo="/search"
          />
        </div>
      </CustomerPage>
    )
  }

  return (
    <CustomerPage title="Choose a date & time" breadcrumbs={breadcrumbs}>
      <div className={`${styles.page} ${styles.twoColumn}`}>
        <div className={styles.mainColumn}>
          <div className={styles.card}>
            <ServiceLine
              title={listing.title}
              imageUrl={listing.coverImageUrl}
              provider={provider}
              durationText={formatDuration(listing.durationMin)}
              profileTo={profileTo}
              reviewsTo={providerId ? providerProfilePath(providerId, 'reviews') : null}
            />
          </div>
          <div className={styles.slotGrid}>
            <MonthCalendar
              year={month.year}
              month={month.month}
              selectedDate={selectedDate}
              minDate={minDate}
              maxDate={maxDate}
              onSelect={selectDate}
              onMonthChange={changeMonth}
              closedDays={closedDays}
            />
            <TimeSlotList
              dateKey={selectedDate}
              result={slotResult}
              searching={searching}
              selectedStart={selectedSlot?.start}
              onSelect={chooseSlot}
              nextAvailable={nextAvailable.key === slotsKey ? nextAvailable.date : null}
              onShowNext={() => selectDate(nextAvailable.date)}
            />
          </div>
          <RepeatPicker value={repeat} onChange={setRepeat} />
        </div>
        <div className={styles.sideColumn}>
          <BookingSummaryCard listing={listing} provider={provider} dateKey={selectedDate} slot={selectedSlot}>
            <Button className={styles.fullWidth} size="large" disabled={!selectedSlot} onClick={continueToDetails}>
              Continue
            </Button>
            {!selectedSlot && (
              <p className={styles.small} style={{ textAlign: 'center', margin: '8px 0 0' }}>
                Select a time to continue
              </p>
            )}
          </BookingSummaryCard>
        </div>
      </div>
    </CustomerPage>
  )
}
