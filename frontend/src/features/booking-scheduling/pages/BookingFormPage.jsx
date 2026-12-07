import { useContext, useEffect, useMemo, useRef, useState } from 'react'
import { Link, useLocation, useNavigate, useParams, useSearchParams } from 'react-router-dom'

import { AuthContext } from '../../auth/context/authContextValue'
import { Alert, PageLoader } from '../../../shared/components/feedback'
import { Button, Checkbox, Input, Select, Textarea } from '../../../shared/components/forms'
import { CustomerPage } from '../../../shared/layouts/customer'
import { BookingSummaryCard } from '../components/BookingSummaryCard'
import { BookingStepper, CancellationPolicyList, EmptyBox } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { SeriesVisitsCard } from '../components/SeriesVisitsCard'
import { useSeriesPreview } from '../hooks/useSeriesPreview'
import { chosenVisits, repeatFromParams } from '../utils/scheduling'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { useBookableListing } from '../hooks/useBookableListing'
import {
  createBooking,
  getAvailableSlots,
  getDistricts,
  getSavedAddresses,
  isRequestCancelled,
  parseBookingError,
} from '../services/bookingApi'
import {
  bookingRequestSentPath,
  bookServicePath,
  categorySearchPath,
  CUSTOMER_BOOKINGS_PATH,
  providerProfilePath,
  seriesDetailsPath,
} from '../routes/bookingPaths'
import { createSeries } from '../services/schedulingApi'
import { clearDraft, clearOtherCustomersDrafts, installDraftCleanup, readDraft, writeDraft } from '../utils/bookingDraft'
import { dateKeyOf, formatDay, formatTimeRange } from '../utils/format'
import styles from '../booking.module.css'

const EMPTY_FORM = { savedAddressId: '', line1: '', line2: '', city: '', district: '', postalCode: '', notes: '' }

/** Only the known text fields of a stored draft are used. */
function draftForm(customerId, listingId) {
  const saved = readDraft(customerId, listingId)
  if (!saved) {
    return null
  }
  const form = { ...EMPTY_FORM }
  Object.keys(EMPTY_FORM).forEach((field) => {
    if (typeof saved[field] === 'string') {
      form[field] = saved[field]
    }
  })
  return form
}

function validate(form) {
  const errors = {}
  if (!form.line1.trim()) errors.line1 = 'Please enter your address'
  if (!form.city.trim()) errors.city = 'Please enter your city'
  if (!form.district) errors.district = 'Please choose your district'
  return errors
}

function fromSavedAddress(address) {
  return {
    savedAddressId: address.id,
    line1: address.addressLine1 ?? '',
    line2: address.addressLine2 ?? '',
    city: address.city ?? '',
    district: address.district ?? '',
    postalCode: address.postalCode ?? '',
  }
}

/** True when the listing names its service districts and the chosen one is not among them (warning only, C-07). */
function outsideServiceArea(listing, district) {
  if (!district || !listing) {
    return false
  }
  const areas = [listing.district, ...(listing.serviceAreas ?? [])]
    .filter(Boolean)
    .map((a) => a.trim().toLowerCase())
  return areas.length > 0 && !areas.includes(district.trim().toLowerCase())
}

/**
 * True only when the slot handed over by Select Slot was picked for this same listing, provider and duration
 * (PR #81 F5). Anything else – a stale or foreign slot, or no hand-over at all – is loaded again from the server.
 */
function trustedStateSlot(listing, slotStart, navState) {
  const slot = navState?.slot
  const context = navState?.context
  if (!listing || !slot || slot.start !== slotStart || !context) {
    return null
  }
  const sameContext =
    context.listingId === listing.id &&
    context.providerId === listing.providerId &&
    Number(context.durationMinutes) === Number(listing.durationMin)
  return sameContext ? slot : null
}

/** Loads the chosen slot again from the server so a refreshed or shared link still shows real times. */
function useChosenSlot(listing, slotStart, navState) {
  const [result, setResult] = useState({ key: null, slot: null, error: null })
  const fromState = trustedStateSlot(listing, slotStart, navState)
  const key = listing && slotStart ? `${listing.id}#${listing.providerId}#${listing.durationMin}#${slotStart}` : null

  useEffect(() => {
    if (!key || fromState) {
      return undefined
    }
    const controller = new AbortController()
    getAvailableSlots(
      { providerId: listing.providerId, date: dateKeyOf(slotStart), durationMinutes: listing.durationMin },
      controller.signal,
    )
      .then((data) => {
        if (controller.signal.aborted) return
        const slot = (data?.slots ?? []).find((s) => s.start === slotStart) ?? null
        setResult({ key, slot, error: null })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setResult({ key, slot: null, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [key, fromState, listing, slotStart])

  if (fromState) {
    return { loading: false, slot: fromState }
  }
  if (!key) {
    return { loading: false, slot: null }
  }
  return result.key === key ? { loading: false, slot: result.slot, error: result.error } : { loading: true, slot: null }
}

/** Saved addresses (optional – a failure just hides the picker) and districts (required – with a retry). */
function useAddressOptions() {
  const [savedAddresses, setSavedAddresses] = useState([])
  const [districtAttempt, setDistrictAttempt] = useState(0)
  const [districtResult, setDistrictResult] = useState({ attempt: -1, list: [], failed: false })

  useEffect(() => {
    const controller = new AbortController()
    getSavedAddresses(controller.signal)
      .then((addresses) => {
        if (!controller.signal.aborted) setSavedAddresses(addresses)
      })
      .catch(() => {
        // getSavedAddresses already returns [] on failure; only an abort reaches here
      })
    return () => controller.abort()
  }, [])

  useEffect(() => {
    const controller = new AbortController()
    getDistricts(controller.signal)
      .then((list) => {
        if (!controller.signal.aborted) setDistrictResult({ attempt: districtAttempt, list, failed: false })
      })
      .catch((error) => {
        if (!controller.signal.aborted && !isRequestCancelled(error)) {
          setDistrictResult({ attempt: districtAttempt, list: [], failed: true })
        }
      })
    return () => controller.abort()
  }, [districtAttempt])

  const loading = districtResult.attempt !== districtAttempt
  // While retrying, keep the last successful list (if any) so the field does not flicker empty.
  return {
    savedAddresses,
    districts: districtResult.list,
    districtsStatus: loading ? 'loading' : districtResult.failed ? 'error' : 'ready',
    retryDistricts: () => setDistrictAttempt((n) => n + 1),
  }
}

/**
 * Step 2 – Booking Form (S02): service address, notes, cancellation policy, then send the request.
 * The form is remounted per customer and listing ({@code key}), so a draft can never move to another customer or
 * listing (PR #81 F1).
 */
export function BookingFormPage() {
  const { listingId } = useParams()
  const auth = useContext(AuthContext)
  const customerId = auth?.user?.id ?? null

  useEffect(() => {
    installDraftCleanup()
    clearOtherCustomersDrafts(customerId)
  }, [customerId])

  return <BookingForm key={`${customerId ?? 'none'}#${listingId}`} customerId={customerId} listingId={listingId} />
}

function BookingForm({ customerId, listingId }) {
  const [params] = useSearchParams()
  const location = useLocation()
  const navigate = useNavigate()
  const slotStart = params.get('slot')
  const { status, listing, provider } = useBookableListing(listingId)
  const chosen = useChosenSlot(status === 'ready' ? listing : null, slotStart, location.state)
  const { savedAddresses, districts, districtsStatus, retryDistricts } = useAddressOptions()

  const [form, setForm] = useState(() => draftForm(customerId, listingId) ?? EMPTY_FORM)
  const [errors, setErrors] = useState({})
  const [agreed, setAgreed] = useState(false)
  const [agreeError, setAgreeError] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState(null)
  const [prefilled, setPrefilled] = useState(false)
  // Each blocked send moves the customer to the first field that needs attention (often far below the button).
  const formRef = useRef(null)
  const [showProblem, setShowProblem] = useState(0)

  useEffect(() => {
    if (showProblem === 0) return
    const field = formRef.current?.querySelector('[aria-invalid="true"]')
    if (field) {
      field.scrollIntoView?.({ block: 'center', behavior: 'smooth' })
      field.focus?.({ preventScroll: true })
    }
  }, [showProblem])
  // Recurring booking (C-10): the visits are checked by the server; the customer's changes belong to one check.
  const repeat = useMemo(() => repeatFromParams(params), [params])
  const [previewAttempt, setPreviewAttempt] = useState(0)
  const preview = useSeriesPreview({
    listing: status === 'ready' ? listing : null,
    firstSlotStart: chosen.slot?.start ?? null,
    repeat,
    attempt: previewAttempt,
  })
  const [visitChoices, setVisitChoices] = useState({ key: null, map: {} })
  const choices = visitChoices.key === preview.key ? visitChoices.map : {}
  const chooseVisit = (index, choice) =>
    setVisitChoices((current) => {
      const map = { ...(current.key === preview.key ? current.map : {}) }
      if (choice) map[index] = choice
      else delete map[index]
      return { key: preview.key, map }
    })
  const visits = repeat && preview.data ? chosenVisits(preview.data, choices) : []

  // Fill the default saved address once, only when the customer has not typed or restored an address.
  if (!prefilled && savedAddresses.length > 0) {
    setPrefilled(true)
    const preferred = savedAddresses.find((a) => a.isDefault) ?? savedAddresses[0]
    if (preferred && !form.line1 && !form.savedAddressId) {
      setForm((current) => ({ ...current, ...fromSavedAddress(preferred) }))
    }
  }

  useEffect(() => {
    writeDraft(customerId, listingId, form)
  }, [customerId, listingId, form])

  const districtOptions = useMemo(() => {
    const list = form.district && !districts.includes(form.district) ? [form.district, ...districts] : districts
    return list.map((d) => ({ value: d, label: d }))
  }, [districts, form.district])

  const update = (field) => (event) => {
    const value = event.target.value
    setForm((current) => ({ ...current, [field]: value, ...(field !== 'notes' ? { savedAddressId: '' } : {}) }))
    setErrors((current) => ({ ...current, [field]: undefined }))
  }

  const chooseSaved = (event) => {
    const address = savedAddresses.find((a) => a.id === event.target.value)
    if (address) {
      setForm((current) => ({ ...current, ...fromSavedAddress(address) }))
      setErrors({})
    }
  }

  // Back to step 1 with the same date and repeat choice; "Change" also keeps the chosen time selected.
  const pathToSlots = (keepTime) => {
    const date = slotStart ? dateKeyOf(slotStart) : null
    const back = new URLSearchParams()
    if (date) back.set('date', date)
    if (keepTime && slotStart) back.set('slot', slotStart)
    if (repeat) {
      back.set('repeat', repeat.frequency)
      back.set('visits', String(repeat.visits))
    }
    const query = back.toString()
    return `${bookServicePath(listingId)}${query ? `?${query}` : ''}`
  }
  const slotsPath = pathToSlots(true)
  const backToSlots = () => navigate(pathToSlots(false))
  const changeTime = () => navigate(slotsPath)

  const submit = async (event) => {
    event.preventDefault()
    const found = validate(form)
    setErrors(found)
    setAgreeError(!agreed)
    if (Object.keys(found).length > 0 || !agreed) {
      setShowProblem((n) => n + 1)
      return
    }
    if (!chosen.slot) {
      return
    }
    if (repeat && (!preview.data || visits.length < 2)) {
      return
    }
    setSubmitting(true)
    setSubmitError(null)
    if (repeat) {
      try {
        const series = await createSeries({
          providerId: listing.providerId,
          listingId: listing.id,
          frequency: repeat.frequency,
          visitStarts: visits.map((v) => v.slotStart).sort(),
          address: form,
          notes: form.notes,
        })
        clearDraft(customerId, listingId)
        // Same "Request sent" step as a single booking; that page shows every visit of the series.
        const firstVisitId = series?.visits?.[0]?.id
        if (firstVisitId) {
          navigate(bookingRequestSentPath(firstVisitId), { replace: true })
        } else {
          navigate(seriesDetailsPath(series.seriesId), { replace: true, state: { justCreated: true } })
        }
      } catch (error) {
        setSubmitting(false)
        const parsed = parseBookingError(error)
        setSubmitError(parsed)
        if (parsed.code === 'SERIES_SLOT_UNAVAILABLE') {
          // A visit was taken meanwhile: check the dates again (earlier changes are cleared with the old check).
          setPreviewAttempt((n) => n + 1)
        }
      }
      return
    }
    try {
      const booking = await createBooking({
        providerId: listing.providerId,
        listingId: listing.id,
        slotStart: chosen.slot.start,
        address: {
          line1: form.line1.trim(),
          line2: form.line2.trim() || null,
          city: form.city.trim(),
          district: form.district,
          postalCode: form.postalCode.trim() || null,
        },
        notes: form.notes,
      })
      clearDraft(customerId, listingId)
      navigate(bookingRequestSentPath(booking.id), { replace: true, state: { booking, provider, listing } })
    } catch (error) {
      setSubmitting(false)
      setSubmitError(parseBookingError(error))
    }
  }

  if (status === 'loading' || (status === 'ready' && chosen.loading)) {
    return <PageLoader label="Loading your booking" />
  }

  if (status !== 'ready') {
    return (
      <CustomerPage title="Booking details" breadcrumbs={[{ label: 'Home', to: '/' }, { label: 'Book' }]}>
        <div className={styles.card}>
          <EmptyBox
            icon="search"
            title="This service is not taking bookings right now"
            message="You can find other providers in search."
            actionLabel="Find services"
            actionTo="/search"
          />
        </div>
      </CustomerPage>
    )
  }

  const breadcrumbs = [
    { label: 'Home', to: '/' },
    ...(listing.categoryName
      ? [{ label: listing.categoryName, to: listing.categoryId ? categorySearchPath(listing.categoryId, listing.categoryName) : '/categories' }]
      : []),
    { label: listing.title, to: listing.providerId ? providerProfilePath(listing.providerId) : undefined },
    { label: 'Date & time', to: slotsPath },
    { label: 'Your details' },
  ]
  const addressMissing = Boolean(errors.line1 || errors.city || errors.district)
  const slot = chosen.slot
  const slotDate = slot ? dateKeyOf(slot.start) : null
  const code = submitError?.code
  const slotLoadFailed = !slot && Boolean(chosen.error)
  const slotTaken = (!slot && !chosen.error) || code === 'SLOT_UNAVAILABLE'
  const limited = code === 'BOOKING_LIMIT_REACHED'
  const seriesBlocked = Boolean(repeat) && (!preview.data || visits.length < 2)

  return (
    <CustomerPage title="Booking details" breadcrumbs={breadcrumbs} onBack={changeTime}>
      <form ref={formRef} className={styles.page} onSubmit={submit} noValidate>
        <BookingStepper current={2} />

        <div className={styles.twoColumn}>
          <div className={styles.mainColumn}>
            {slotLoadFailed ? (
              <div className={styles.card}>
                <Alert variant="error" title="Your selected time could not be loaded">
                  Please check your connection and try again, or choose the time again.
                </Alert>
                <div style={{ marginTop: 16 }}>
                  <Button onClick={backToSlots}>Choose a time</Button>
                </div>
              </div>
            ) : slotTaken ? (
              <div className={styles.card}>
                <Alert variant="error" title="This time was just booked">
                  Your details are saved – please choose another time.
                </Alert>
                <div style={{ marginTop: 16 }}>
                  <Button onClick={backToSlots}>Choose another time</Button>
                </div>
              </div>
            ) : (
              <div className={`${styles.card} ${styles.selectedTime}`}>
                <span className={styles.selectedTimeIcon}>
                  <BookingIcon name="calendar" size={22} />
                </span>
                <div className={styles.selectedTimeText}>
                  <p className={styles.small}>Selected time</p>
                  <p className={styles.selectedTimeValue}>
                    {formatDay(slotDate)} · {formatTimeRange(slot.localStart, slot.localEnd)}
                  </p>
                </div>
                <button type="button" className={styles.linkButton} onClick={changeTime}>
                  Change
                </button>
              </div>
            )}

            {repeat && slot && !slotTaken && (
              <SeriesVisitsCard
                listing={listing}
                repeat={repeat}
                preview={preview}
                choices={choices}
                onChoose={chooseVisit}
                onRetry={() => setPreviewAttempt((n) => n + 1)}
              />
            )}

            <section className={styles.card} aria-labelledby="bk-address-title">
              <h2 id="bk-address-title" className={styles.cardTitle}>
                Service address
              </h2>
              <div className={styles.formGrid}>
                {savedAddresses.length > 0 && (
                  <div className={styles.formGridFull}>
                    <Select
                      label="Use a saved address"
                      placeholder="Choose a saved address"
                      value={form.savedAddressId}
                      onChange={chooseSaved}
                      options={savedAddresses.map((a) => ({
                        value: a.id,
                        label: [a.label, [a.addressLine1, a.city].filter(Boolean).join(', ')].filter(Boolean).join(' – '),
                      }))}
                    />
                  </div>
                )}
                <Input
                  label="Address line 1"
                  required
                  maxLength={120}
                  autoComplete="address-line1"
                  value={form.line1}
                  onChange={update('line1')}
                  error={errors.line1}
                />
                <Input
                  label="Address line 2"
                  placeholder="Apartment, floor (optional)"
                  maxLength={120}
                  autoComplete="address-line2"
                  value={form.line2}
                  onChange={update('line2')}
                />
                <Input
                  label="City"
                  required
                  maxLength={60}
                  autoComplete="address-level2"
                  value={form.city}
                  onChange={update('city')}
                  error={errors.city}
                />
                <Select
                  label="District"
                  required
                  placeholder={districtsStatus === 'loading' ? 'Loading districts…' : 'Choose your district'}
                  value={form.district}
                  onChange={update('district')}
                  options={districtOptions}
                  error={errors.district}
                  disabled={districtsStatus === 'loading' && districtOptions.length === 0}
                />
                <Input
                  label="Postal code"
                  placeholder="Optional"
                  maxLength={10}
                  autoComplete="postal-code"
                  value={form.postalCode}
                  onChange={update('postalCode')}
                />
              </div>
              {districtsStatus === 'error' && (
                <div style={{ marginTop: 16 }}>
                  <Alert
                    variant="error"
                    title="The district list could not be loaded"
                    action={{ label: 'Try again', onClick: retryDistricts }}
                  >
                    Your details are kept. Please try again to choose your district.
                  </Alert>
                </div>
              )}
              <p className={styles.hint}>
                <BookingIcon name="lock" size={16} />
                <span>The provider sees only your city until the booking is confirmed.</span>
              </p>
              {outsideServiceArea(listing, form.district) && (
                <div style={{ marginTop: 16 }}>
                  <Alert variant="warning" title="Outside the provider's usual service area">
                    You can still send the request, but the provider may decline.
                  </Alert>
                </div>
              )}
            </section>

            <section className={styles.card} aria-labelledby="bk-notes-title">
              <h2 id="bk-notes-title" className={styles.cardTitle}>
                Notes for the provider
              </h2>
              <Textarea
                aria-labelledby="bk-notes-title"
                rows={4}
                maxLength={BOOKING_LIMITS.NOTES_MAX}
                placeholder="E.g. 3-bedroom house, please bring a ladder…"
                value={form.notes}
                onChange={update('notes')}
              />
              <p className={styles.charCount}>
                {form.notes.length} / {BOOKING_LIMITS.NOTES_MAX}
              </p>
            </section>

            <section className={styles.card} aria-labelledby="bk-policy-title">
              <h2 id="bk-policy-title" className={styles.cardTitle}>
                Cancellation policy
              </h2>
              <CancellationPolicyList />
              <p className={styles.hint}>
                <BookingIcon name="info" size={16} />
                <span>Before you pay you can withdraw the request for free.</span>
              </p>
            </section>

            <Checkbox
              label="I agree to the cancellation policy and Terms"
              checked={agreed}
              onChange={(event) => {
                setAgreed(event.target.checked)
                setAgreeError(false)
              }}
              error={agreeError ? 'Please agree to the cancellation policy to continue' : undefined}
            />
          </div>

          <div className={styles.sideColumn}>
            <BookingSummaryCard listing={listing} provider={provider} dateKey={slotDate} slot={slot} showTotal>
              {limited && (
                <div style={{ marginBottom: 14 }}>
                  <Alert variant="warning" title="You already have a pending request">
                    {submitError.message ??
                      'Because of recent cancellations, you can have only 1 pending request at a time.'}
                  </Alert>
                  <div style={{ marginTop: 10 }}>
                    <Link to={`${CUSTOMER_BOOKINGS_PATH}?tab=pending`} className={styles.linkButton}>
                      View pending request
                    </Link>
                  </div>
                </div>
              )}
              {code === 'SERIES_SLOT_UNAVAILABLE' && (
                <div style={{ marginBottom: 14 }}>
                  <Alert variant="warning" title="A visit was just booked by someone else">
                    We checked your visits again. Please review them and send the request again.
                  </Alert>
                </div>
              )}
              {submitError && !limited && code !== 'SLOT_UNAVAILABLE' && code !== 'SERIES_SLOT_UNAVAILABLE' && (
                <div style={{ marginBottom: 14 }}>
                  <Alert variant="error" title="The request was not sent">
                    {submitError.message ?? 'Please check your connection and try again.'}
                  </Alert>
                </div>
              )}
              <Button
                type="submit"
                className={styles.fullWidth}
                size="large"
                loading={submitting}
                disabled={!slot || slotTaken || limited || seriesBlocked}
              >
                {repeat ? `Send recurring request (${visits.length} visits)` : 'Send booking request'}
              </Button>
              {(addressMissing || agreeError) && (
                <p className={`${styles.fieldProblem}`} role="alert">
                  <BookingIcon name="warning" size={16} />
                  <span>
                    {addressMissing
                      ? 'Please fill in the highlighted address fields.'
                      : 'Please tick "I agree to the cancellation policy and Terms" (below the cancellation policy) to send your request.'}
                  </span>
                </p>
              )}
            </BookingSummaryCard>
            <p className={styles.hint} style={{ marginTop: 0 }}>
              <BookingIcon name="clock" size={16} />
              <span>The provider has up to 12 hours to respond.</span>
            </p>
          </div>
        </div>
      </form>
    </CustomerPage>
  )
}
