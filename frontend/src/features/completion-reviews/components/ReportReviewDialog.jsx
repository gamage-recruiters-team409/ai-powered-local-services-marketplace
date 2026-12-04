import { useState } from 'react'

import { Button, Modal, Select, Textarea } from '../../../shared/components/forms'
import CompletionIcon from './CompletionIcons'
import ModalTitle from './ModalTitle'
import { reviewApi, reviewErrorMessage } from '../api'
import { REPORT_DETAILS_MAX_LENGTH, REPORT_REASONS, validateReport } from '../utils/reviewUtils'

/**
 * Backend codes for "you already reported this review" – shown as done, not as a failure.
 * WP09 (POST /reports) returns MODERATION_ALREADY_REPORTED; the older WP08 code is kept as a fallback.
 */
const ALREADY_REPORTED = new Set(['MODERATION_ALREADY_REPORTED', 'REVIEW_ALREADY_REPORTED'])

/**
 * S10 – Report review dialog (customer or provider). Submits through reviewApi.reportReview, which posts to the
 * WP09 reporting endpoint (POST /reports) and opens a PENDING moderation case.
 * Reason is required; details are optional (required for "Something else", max 500).
 * After a successful report (or a 409 already-reported) it shows a short confirmation and
 * calls `onReported(reviewId)` so the page can show "Reported" instead of the button.
 *
 * Reusable: other pages that show published reviews (e.g. the WP04 public provider profile)
 * can mount it with `isOpen`, `review` ({ id, customerName? }) and `onClose`.
 */
export default function ReportReviewDialog({ isOpen, review, onClose, onReported, api = reviewApi }) {
  if (!isOpen || !review) {
    return null
  }
  // Keyed by review: every opening starts with an empty form.
  return <ReportReviewForm key={review.id} review={review} onClose={onClose} onReported={onReported} api={api} />
}

function ReportReviewForm({ review, onClose, onReported, api }) {
  const [reason, setReason] = useState('')
  const [details, setDetails] = useState('')
  const [submitted, setSubmitted] = useState(false)
  const [loading, setLoading] = useState(false)
  const [error, setError] = useState(null)
  const [done, setDone] = useState(null) // 'sent' | 'already'

  const invalid = submitted ? validateReport({ reason, details }) : null
  const reasonError = invalid?.field === 'reason' ? invalid.message : null
  const detailsError = invalid?.field === 'details' ? invalid.message : null

  const close = () => {
    if (!loading) {
      onClose()
    }
  }

  const handleSubmit = async (event) => {
    event?.preventDefault()
    setSubmitted(true)
    if (loading || validateReport({ reason, details })) {
      return
    }
    setLoading(true)
    setError(null)
    try {
      await api.reportReview(review.id, { reason, details })
      setDone('sent')
      onReported?.(review.id)
    } catch (err) {
      if (ALREADY_REPORTED.has(err?.response?.data?.error)) {
        setDone('already')
        onReported?.(review.id)
      } else {
        setError(reviewErrorMessage(err))
      }
    } finally {
      setLoading(false)
    }
  }

  if (done) {
    return (
      <Modal
        isOpen
        onClose={onClose}
        className="sc-modal sc-modal--narrow sc-modal--centered"
        showCloseButton={false}
        footer={<Button variant="primary" onClick={onClose}>Close</Button>}
      >
        <div className="sc-result">
          <span className="sc-result__icon sc-result__icon--success"><CompletionIcon name="checkCircle" size={36} /></span>
          <h2 className="sc-result__title">{done === 'sent' ? 'Report sent' : 'Already reported'}</h2>
          <p className="sc-muted">
            {done === 'sent'
              ? 'Thank you. A moderator will check this review. It stays visible until a decision is made.'
              : 'You have already reported this review. A moderator will check it.'}
          </p>
        </div>
      </Modal>
    )
  }

  const reviewer = review.customerName ? `Review by ${review.customerName}` : 'Customer review'

  return (
    <Modal
      isOpen
      onClose={close}
      closeOnBackdrop={!loading}
      className="sc-modal sc-modal--danger-icon"
      title={<ModalTitle icon="flag">Report review</ModalTitle>}
      description={reviewer}
      footer={
        <>
          <Button variant="outline" onClick={close} disabled={loading}>Cancel</Button>
          <Button variant="primary" onClick={handleSubmit} loading={loading}>Send report</Button>
        </>
      }
    >
      <form className="sc-form" onSubmit={handleSubmit} noValidate>
        <Select
          label="Reason"
          required
          placeholder="Select a reason"
          options={REPORT_REASONS}
          value={reason}
          onChange={(event) => setReason(event.target.value)}
          error={reasonError}
          disabled={loading}
        />

        <Textarea
          label={reason === 'OTHER' ? 'Details' : 'Details (optional)'}
          required={reason === 'OTHER'}
          placeholder="What is wrong with this review?"
          rows={3}
          maxLength={REPORT_DETAILS_MAX_LENGTH}
          value={details}
          onChange={(event) => setDetails(event.target.value.slice(0, REPORT_DETAILS_MAX_LENGTH))}
          helperText={detailsError ? undefined : `${details.length} / ${REPORT_DETAILS_MAX_LENGTH}`}
          error={detailsError}
          disabled={loading}
        />

        <p className="sc-callout">
          <CompletionIcon name="info" />
          <span>A moderator checks every report. You can report a review only once.</span>
        </p>

        {error && (
          <p className="sc-callout sc-callout--error" role="alert">
            <CompletionIcon name="alert" />
            <span>{error}</span>
          </p>
        )}
      </form>
    </Modal>
  )
}
