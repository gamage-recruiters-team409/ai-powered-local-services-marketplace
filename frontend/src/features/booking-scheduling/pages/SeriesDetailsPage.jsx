import { useEffect, useState } from 'react'
import { Link, useLocation, useParams } from 'react-router-dom'

import { Alert, PageLoader, useToast } from '../../../shared/components/feedback'
import { Button, Modal, Select, Textarea } from '../../../shared/components/forms'
import { CustomerPage } from '../../../shared/layouts/customer'
import { EmptyBox, StatusBadge } from '../components/BookingParts'
import { BookingIcon } from '../components/BookingIcon'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { CUSTOMER_CANCEL_REASONS, SERIES_STATUS_LABELS, seriesFrequency } from '../config/scheduling'
import { bookingDetailsPath, CUSTOMER_BOOKINGS_PATH } from '../routes/bookingPaths'
import { isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { cancelSeries, getSeriesDetails } from '../services/schedulingApi'
import { formatClock, formatDay } from '../utils/format'
import styles from '../booking.module.css'

const CANCEL_ERRORS = {
  PAID_CANCELLATION_UNAVAILABLE: 'Some future visits are already paid. Cancel those visits one by one from their booking page.',
  NOTHING_TO_CANCEL: 'There are no future visits left to cancel.',
  CANCEL_NOTE_REQUIRED: 'Please add a short note for "Other".',
}

function useSeries(seriesId) {
  const [attempt, setAttempt] = useState(0)
  const [state, setState] = useState({ key: null, status: 'loading', series: null })
  const key = `${seriesId}#${attempt}`

  useEffect(() => {
    const controller = new AbortController()
    getSeriesDetails(seriesId, controller.signal)
      .then((series) => {
        if (!controller.signal.aborted) setState({ key, status: 'ready', series })
      })
      .catch((error) => {
        if (controller.signal.aborted || isRequestCancelled(error)) return
        const parsed = parseBookingError(error)
        const notFound = parsed.status === 404 || parsed.status === 403
        setState({ key, status: notFound ? 'notFound' : 'error', series: null })
      })
    return () => controller.abort()
  }, [seriesId, key])

  const reload = () => setAttempt((n) => n + 1)
  if (state.key === key) return { ...state, refreshing: false, reload }
  // Same series being loaded again (e.g. after a cancellation): keep showing it, but its actions may be outdated.
  if (state.series?.seriesId === seriesId) return { ...state, refreshing: true, reload }
  return { status: 'loading', series: null, refreshing: false, reload }
}

/** Cancel every future visit with one reason (UC-13 A3). Only for unpaid visits; counts as one cancellation. */
function CancelSeriesModal({ series, isOpen, onClose, onCancelled }) {
  const [reason, setReason] = useState('')
  const [note, setNote] = useState('')
  const [touched, setTouched] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)
  const selected = CUSTOMER_CANCEL_REASONS.find((r) => r.code === reason)

  const close = () => {
    if (submitting) return
    setReason('')
    setNote('')
    setTouched(false)
    setError(null)
    onClose()
  }

  const submit = async () => {
    setTouched(true)
    if (!reason || (selected?.noteRequired && !note.trim())) return
    setSubmitting(true)
    setError(null)
    try {
      const result = await cancelSeries(series.seriesId, { reason, note: selected?.noteRequired ? note : null })
      setSubmitting(false)
      setReason('')
      setNote('')
      setTouched(false)
      onCancelled(result)
    } catch (err) {
      setSubmitting(false)
      const parsed = parseBookingError(err)
      setError(CANCEL_ERRORS[parsed.code] ?? parsed.message ?? 'The visits could not be cancelled. Please try again.')
    }
  }

  return (
    <Modal
      isOpen={isOpen}
      onClose={close}
      title="Cancel all future visits?"
      description={`${series.serviceTitle ?? 'Recurring booking'} · ${series.upcoming} upcoming visit${series.upcoming === 1 ? '' : 's'}`}
      footer={
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={close} disabled={submitting}>
            Keep visits
          </Button>
          <Button variant="destructive" onClick={submit} loading={submitting}>
            Cancel future visits
          </Button>
        </div>
      }
    >
      <div className={styles.modalBody}>
        <p className={styles.muted}>
          All future visits that are <strong>not paid yet</strong> are cancelled together, with no charge. A visit that
          is already paid has to be cancelled on its own booking page, where its refund is shown. Past and completed
          visits are not changed.
        </p>
        <Select
          label="Reason for cancelling"
          required
          placeholder="Select a reason"
          value={reason}
          onChange={(event) => setReason(event.target.value)}
          options={CUSTOMER_CANCEL_REASONS.map((r) => ({ value: r.code, label: r.label }))}
          error={touched && !reason ? 'Please choose a reason' : undefined}
        />
        {selected?.noteRequired && (
          <Textarea
            label="Tell us more"
            required
            rows={3}
            maxLength={BOOKING_LIMITS.CANCEL_NOTE_MAX}
            value={note}
            onChange={(event) => setNote(event.target.value)}
            error={touched && !note.trim() ? 'Please add a short note' : undefined}
          />
        )}
        {error && <Alert variant="error">{error}</Alert>}
      </div>
    </Modal>
  )
}

/** Recurring booking details – customer (S10): totals, every visit and "Cancel all future visits". */
export function SeriesDetailsPage() {
  const { seriesId } = useParams()
  const location = useLocation()
  const toast = useToast()
  const { status, series, refreshing, reload } = useSeries(seriesId)
  const [cancelOpen, setCancelOpen] = useState(false)
  const crumbs = [
    { label: 'Home', to: '/' },
    { label: 'My Bookings', to: CUSTOMER_BOOKINGS_PATH },
  ]

  if (status === 'loading') {
    return <PageLoader label="Loading recurring booking" />
  }

  if (status !== 'ready') {
    return (
      <CustomerPage title="Recurring booking" breadcrumbs={crumbs}>
        <div className={styles.card}>
          {status === 'notFound' ? (
            <EmptyBox
              icon="search"
              title="Recurring booking not found"
              message="It may have been removed or you don't have access."
              actionLabel="Back to My Bookings"
              actionTo={CUSTOMER_BOOKINGS_PATH}
            />
          ) : (
            <EmptyBox
              icon="warning"
              title="The recurring booking could not be loaded"
              message="Please check your connection and try again."
              actionLabel="Try again"
              onAction={reload}
            />
          )}
        </div>
      </CustomerPage>
    )
  }

  const frequency = seriesFrequency(series.frequency)
  const justCreated = Boolean(location.state?.justCreated)

  const onCancelled = (result) => {
    setCancelOpen(false)
    const count = result?.cancelledBookingIds?.length ?? 0
    toast.success(`${count} future visit${count === 1 ? ' was' : 's were'} cancelled.`)
    reload()
  }

  return (
    <CustomerPage
      title={
        <span className={styles.titleRow}>
          {series.serviceTitle ?? 'Recurring booking'}
          <span className={styles.small}>{SERIES_STATUS_LABELS[series.status] ?? series.status}</span>
        </span>
      }
      breadcrumbs={[...crumbs, { label: series.ref ?? 'Recurring booking' }]}
    >
      <div className={styles.page}>
        {justCreated && (
          <Alert variant="success" title="Recurring request sent">
            The provider has up to 12 hours to accept or decline all visits. You pay after the provider accepts.
          </Alert>
        )}

        <section className={styles.card} aria-labelledby="bk-series-title">
          <div className={styles.cardHeaderRow}>
            <h2 id="bk-series-title" className={styles.cardTitle}>
              <BookingIcon name="repeat" size={20} /> {frequency?.label ?? series.frequency} · {series.totalVisits} visits
            </h2>
            <span className={styles.small}>Ref {series.ref}</span>
          </div>
          <div className={styles.statGrid}>
            {[
              ['Total', series.totalVisits],
              ['Upcoming', series.upcoming],
              ['Completed', series.completed],
              ['Cancelled', series.cancelled],
            ].map(([label, value]) => (
              <div key={label} className={styles.statBox}>
                <p className={styles.small}>{label}</p>
                <p className={styles.statValue}>{value}</p>
              </div>
            ))}
          </div>
        </section>

        <section className={styles.card} aria-labelledby="bk-series-visits">
          <h2 id="bk-series-visits" className={styles.cardTitle}>
            Visits
          </h2>
          <ol className={styles.visitList} aria-label="Visits">
            {series.visits.map((visit) => (
              <li key={visit.bookingId} className={styles.visitItem}>
                <div className={styles.visitText}>
                  <p className={styles.visitTitle}>
                    Visit {visit.index} · {formatDay(visit.localDate, { withYear: false })} · {formatClock(visit.localStart)}
                  </p>
                  <p className={styles.small}>{visit.ref}</p>
                </div>
                <div className={styles.actions}>
                  <StatusBadge status={visit.status} />
                  <Link to={bookingDetailsPath(visit.bookingId)} className={styles.linkButton}>
                    View
                  </Link>
                </div>
              </li>
            ))}
          </ol>
        </section>

        {series.canCancelFutureVisits && (
          <section className={styles.card} aria-labelledby="bk-series-actions">
            <h2 id="bk-series-actions" className={styles.cardTitle}>
              Actions
            </h2>
            <div className={styles.syncRow}>
              <p className={styles.muted} style={{ margin: 0 }}>
                Cancel every future visit at once. This counts as one cancellation.
              </p>
              <Button
                variant="outline"
                className={styles.dangerOutline}
                onClick={() => setCancelOpen(true)}
                disabled={refreshing}
                title={refreshing ? 'Updating…' : undefined}
              >
                Cancel all future visits
              </Button>
            </div>
          </section>
        )}
      </div>

      <CancelSeriesModal series={series} isOpen={cancelOpen} onClose={() => setCancelOpen(false)} onCancelled={onCancelled} />
    </CustomerPage>
  )
}
