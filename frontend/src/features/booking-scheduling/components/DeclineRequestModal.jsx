import { useState } from 'react'

import { Alert } from '../../../shared/components/feedback'
import { Button, Modal, Select, Textarea } from '../../../shared/components/forms'
import { BOOKING_LIMITS } from '../config/bookingStatus'
import { DECLINE_REASONS } from '../config/providerBooking'
import { declineBooking, declineSeries } from '../services/providerBookingApi'
import { parseBookingError as parseError } from '../services/bookingApi'
import { formatClock, formatDay } from '../utils/format'
import styles from '../booking.module.css'

function errorText(error) {
  if (error.code === 'RESPONSE_DEADLINE_PASSED' || error.code === 'INVALID_STATUS_TRANSITION') {
    return 'This request is no longer pending. Close this window and refresh the page.'
  }
  return error.message ?? 'The request could not be declined. Please try again.'
}

/**
 * Decline a booking request (C-09: a dropdown reason, a note only for "Other"). A recurring request
 * ({@code request.seriesId}) is declined as a whole series. Declining has no penalty.
 */
export function DeclineRequestModal({ request, isOpen, onClose, onDeclined }) {
  const [reason, setReason] = useState('')
  const [note, setNote] = useState('')
  const [touched, setTouched] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)

  const reset = () => {
    setReason('')
    setNote('')
    setTouched(false)
    setError(null)
  }

  const close = () => {
    if (!submitting) {
      reset()
      onClose()
    }
  }

  const other = reason === 'OTHER'
  const submit = async () => {
    setTouched(true)
    if (!reason || (other && !note.trim())) {
      return
    }
    setSubmitting(true)
    setError(null)
    try {
      const payload = { reason, note: other ? note : null }
      const result = request.seriesId
        ? await declineSeries(request.seriesId, payload)
        : await declineBooking(request.id, payload)
      setSubmitting(false)
      reset()
      onDeclined(result)
    } catch (e) {
      setSubmitting(false)
      setError(errorText(parseError(e)))
    }
  }

  const description = request
    ? [
        request.serviceTitle,
        request.customerName,
        formatDay(request.localDate, { withYear: false }),
        formatClock(request.localStart),
      ]
        .filter(Boolean)
        .join(' · ')
    : ''

  return (
    <Modal
      isOpen={isOpen}
      onClose={close}
      title={request?.seriesId ? 'Decline this recurring request?' : 'Decline this request?'}
      description={description}
      footer={
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={close} disabled={submitting}>
            Go back
          </Button>
          <Button variant="destructive" onClick={submit} loading={submitting}>
            Decline request
          </Button>
        </div>
      }
    >
      <div className={styles.modalBody}>
        <Select
          label="Reason"
          required
          placeholder="Select a reason"
          value={reason}
          onChange={(event) => setReason(event.target.value)}
          options={DECLINE_REASONS}
          error={touched && !reason ? 'Please choose a reason' : undefined}
        />
        {other && (
          <div>
            <Textarea
              label="Tell the customer why"
              required
              rows={3}
              maxLength={BOOKING_LIMITS.CANCEL_NOTE_MAX}
              placeholder="A short note for the customer…"
              value={note}
              onChange={(event) => setNote(event.target.value)}
              error={touched && !note.trim() ? 'Please add a short note' : undefined}
            />
            <p className={styles.charCount}>
              {note.length} / {BOOKING_LIMITS.CANCEL_NOTE_MAX}
            </p>
          </div>
        )}
        <Alert variant="info">
          {request?.seriesId ? 'All visits of this series are declined. ' : ''}
          The customer will see the reason and can book another provider. Declining has <strong>no penalty</strong>.
        </Alert>
        {error && <Alert variant="error">{error}</Alert>}
      </div>
    </Modal>
  )
}
