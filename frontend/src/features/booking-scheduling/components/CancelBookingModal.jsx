import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'

import { Alert } from '../../../shared/components/feedback'
import { Button, Modal, Select, Textarea } from '../../../shared/components/forms'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { cancelBooking, getCancellationPreview, isRequestCancelled, parseBookingError } from '../services/bookingApi'
import { formatClock, formatDay, formatMoney, hoursUntil } from '../utils/format'
import styles from '../booking.module.css'
import { CancellationPolicyList } from './BookingParts'

/** Which BR-006 row applies now (for the "you are here" highlight). */
function policyRowFor(slotStart) {
  const hours = hoursUntil(slotStart)
  if (hours === null) {
    return null
  }
  if (hours >= 24) {
    return 'full'
  }
  return hours >= 6 ? 'half' : 'none'
}

const UNAVAILABLE_TEXT = {
  DECLINE_INSTEAD: 'This is a pending request – decline it instead of cancelling.',
  PAID_CANCELLATION_UNAVAILABLE:
    'Cancelling a paid booking online is not available yet. Please contact Help & Support and we will cancel it for you under the refund rules below.',
  BOOKING_NOT_CANCELLABLE: 'This booking can no longer be cancelled.',
  PRICE_SNAPSHOT_MISSING: 'This booking cannot be cancelled online. Please contact Help & Support.',
}

/**
 * Money result of cancelling a paid booking now, as worked out by the server (I-01: shown before confirming).
 * The server works it out again on confirm; that saved value is the one WP07 refunds / deducts.
 */
function PaidCancellationSummary({ paid, provider }) {
  const money = (amount) => formatMoney(amount, paid.currency)
  if (provider) {
    return (
      <div className={styles.stack}>
        <dl className={styles.rows}>
          <div className={styles.row}>
            <dt>Refund to the customer</dt>
            <dd>
              {money(paid.refundAmount)} ({paid.refundPercent}%)
            </dd>
          </div>
          <div className={styles.row}>
            <dt>Penalty for you</dt>
            <dd>
              {money(paid.penaltyAmount)} ({paid.penaltyPercent}%)
            </dd>
          </div>
        </dl>
        <Alert variant="warning">
          The customer gets a full refund. The penalty is deducted from your earnings, and this cancellation counts
          towards your cancellation record.
        </Alert>
      </div>
    )
  }
  return (
    <div className={styles.stack}>
      <dl className={styles.rows}>
        <div className={styles.row}>
          <dt>Your refund</dt>
          <dd>
            {money(paid.refundAmount)} ({paid.refundPercent}%)
          </dd>
        </div>
      </dl>
      {paid.afterStart ? (
        <Alert variant="warning" title="The service time has already started">
          There is no refund now. If the provider did not come, report a no-show in the Service Completion section
          instead of cancelling.
        </Alert>
      ) : (
        paid.refundPercent < 100 && (
          <p className={styles.muted} style={{ margin: 0 }}>
            The refund depends on how long before the start you cancel.
          </p>
        )
      )}
    </div>
  )
}

function submitErrorText(error) {
  if (error.code === 'BOOKING_UPDATE_CONFLICT' || error.code === 'BOOKING_NOT_CANCELLABLE') {
    return 'This booking has just changed. Close this window and refresh the page.'
  }
  if (error.code === 'CANCEL_NOTE_REQUIRED') {
    return 'Please add a short note for "Other".'
  }
  return error.message ?? 'The request could not be sent. Please try again.'
}

/**
 * Withdraw (before payment, free – C-01) or cancel (after payment, BR-006) pop-up. The server decides which one
 * applies and which reasons the customer can choose (GET /bookings/{id}/cancellation); a reason is required and
 * "Other" needs a short note (C-09).
 */
export function CancelBookingModal({ booking, isOpen, onClose, onCancelled }) {
  const [preview, setPreview] = useState({ key: null, data: null, error: null })
  // Bumped to load the preview again when the money terms changed before confirming (PR #90 F2).
  const [previewAttempt, setPreviewAttempt] = useState(0)
  const [termsChanged, setTermsChanged] = useState(false)
  const [reason, setReason] = useState('')
  const [note, setNote] = useState('')
  const [touched, setTouched] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState(null)
  const bookingId = booking?.id
  const previewKey = bookingId ? `${bookingId}#${previewAttempt}` : null

  useEffect(() => {
    if (!isOpen || !bookingId) {
      return undefined
    }
    const controller = new AbortController()
    getCancellationPreview(bookingId, controller.signal)
      .then((data) => setPreview({ key: previewKey, data, error: null }))
      .catch((error) => {
        if (!isRequestCancelled(error)) {
          setPreview({ key: previewKey, data: null, error: parseBookingError(error) })
        }
      })
    return () => controller.abort()
  }, [isOpen, bookingId, previewKey])

  const loaded = preview.key === previewKey
  const data = loaded ? preview.data : null
  const reasons = data?.reasons ?? []
  const selected = reasons.find((r) => r.code === reason)
  const withdraw = data?.withdraw ?? false
  const provider = data?.party === 'PROVIDER'
  // A provider cancelling before payment is free (C-01): it reads as "Cancel", not "Withdraw".
  const withdrawWording = withdraw && !provider
  const reasonMissing = touched && !reason
  const noteMissing = touched && selected?.noteRequired && !note.trim()

  const close = () => {
    if (submitting) {
      return
    }
    setReason('')
    setNote('')
    setTouched(false)
    setSubmitError(null)
    setTermsChanged(false)
    setPreview({ key: null, data: null, error: null })
    onClose()
  }

  const submit = async () => {
    setTouched(true)
    if (!reason || (selected?.noteRequired && !note.trim())) {
      return
    }
    setSubmitting(true)
    setSubmitError(null)
    try {
      const result = await cancelBooking(bookingId, {
        reason,
        note: selected?.noteRequired ? note : null,
        // Paid booking: confirm exactly the refund / penalty shown above.
        paidTermsId: data?.paid?.termsId ?? null,
      })
      setSubmitting(false)
      setReason('')
      setNote('')
      setTouched(false)
      setTermsChanged(false)
      setPreview({ key: null, data: null, error: null })
      onCancelled(result, { withdraw })
    } catch (error) {
      setSubmitting(false)
      const parsed = parseBookingError(error)
      if (parsed.code === 'CANCELLATION_TERMS_CHANGED') {
        // Nothing was cancelled: show the new amounts and let the user confirm again (reason is kept).
        setSubmitError(null)
        setTermsChanged(true)
        setPreviewAttempt((n) => n + 1)
        return
      }
      setSubmitError(submitErrorText(parsed))
    }
  }

  const when = booking
    ? [booking.serviceTitle, formatDay(booking.localDate, { withYear: false }), formatClock(booking.localStart)]
        .filter(Boolean)
        .join(' · ')
    : ''

  const canSubmit = loaded && data?.canCancel
  const title = !loaded || canSubmit ? (withdrawWording ? 'Withdraw this request?' : 'Cancel this booking?') : 'Cancel booking'

  const warnCount = data && data.countsTowardsLimit ? data.cancellationsInWindow + 1 : 0
  const showLimitWarning = canSubmit && data.warningThreshold > 0 && warnCount >= data.warningThreshold

  const footer = canSubmit ? (
    <div className={styles.modalActions}>
      <Button variant="outline" onClick={close} disabled={submitting}>
        {withdrawWording ? 'Keep request' : 'Keep booking'}
      </Button>
      <Button variant="destructive" onClick={submit} loading={submitting}>
        {withdrawWording ? 'Withdraw' : 'Cancel booking'}
      </Button>
    </div>
  ) : (
    <div className={styles.modalActions}>
      <Button variant="outline" onClick={close}>
        Close
      </Button>
    </div>
  )

  return (
    <Modal isOpen={isOpen} onClose={close} title={title} description={when} footer={loaded ? footer : null}>
      <div className={styles.modalBody}>
        {!loaded && <p className={styles.muted}>Checking this booking…</p>}

        {loaded && preview.error && (
          <Alert variant="error" title="Could not load the cancellation details">
            {preview.error.message ?? 'Please try again.'}
          </Alert>
        )}

        {loaded && data && !data.canCancel && (
          <>
            <Alert variant="info">
              {UNAVAILABLE_TEXT[data.unavailableCode] ?? 'This booking cannot be cancelled here.'}
            </Alert>
            {data.unavailableCode === 'PAID_CANCELLATION_UNAVAILABLE' && (
              <>
                <CancellationPolicyList highlight={policyRowFor(booking?.slotStart)} short />
                <Link to="/help" className={styles.linkButton}>
                  Go to Help &amp; Support
                </Link>
              </>
            )}
          </>
        )}

        {canSubmit && (
          <>
            {termsChanged && (
              <Alert variant="warning" title="The amounts have changed">
                Nothing was cancelled. The refund or penalty changed while this window was open – please check the
                new amounts below and confirm again.
              </Alert>
            )}
            {withdraw && provider && (
              <p className={styles.muted}>
                The customer hasn&apos;t paid yet, so there is <strong>no penalty</strong>. The time becomes free again.
              </p>
            )}
            {withdrawWording && <p className={styles.muted}>You haven&apos;t paid yet, so there&apos;s no charge.</p>}
            {!withdraw && data.paid && <PaidCancellationSummary paid={data.paid} provider={provider} />}
            {!withdraw && !provider && (
              <CancellationPolicyList highlight={policyRowFor(booking?.slotStart)} short />
            )}

            {showLimitWarning && (
              <Alert variant="warning" title={`This will be ${warnCount} cancellations in the last ${data.windowDays} days`}>
                More cancellations may limit you to 1 pending request at a time.
              </Alert>
            )}

            <div>
              <Select
                label={withdrawWording ? 'Reason' : 'Reason for cancelling'}
                required
                placeholder="Select a reason"
                value={reason}
                onChange={(event) => setReason(event.target.value)}
                options={reasons.map((r) => ({ value: r.code, label: r.label }))}
                error={reasonMissing ? 'Please choose a reason' : undefined}
              />
            </div>

            {selected?.noteRequired && (
              <div>
                <Textarea
                  label={provider ? 'Tell the customer why' : 'Tell the provider why'}
                  required
                  rows={3}
                  maxLength={BOOKING_LIMITS.CANCEL_NOTE_MAX}
                  placeholder={provider ? 'A short note for the customer…' : 'A short note for the provider…'}
                  value={note}
                  onChange={(event) => setNote(event.target.value)}
                  error={noteMissing ? 'Please add a short note' : undefined}
                />
                <p className={styles.charCount}>
                  {note.length} / {BOOKING_LIMITS.CANCEL_NOTE_MAX}
                </p>
              </div>
            )}

            {submitError && <Alert variant="error">{submitError}</Alert>}
          </>
        )}
      </div>
    </Modal>
  )
}
