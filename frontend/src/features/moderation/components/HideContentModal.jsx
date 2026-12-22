import { useState } from 'react'

import { Button, Modal, Select, Textarea } from '../../../shared/components/forms'
import { HIDE_REASON_OPTIONS, NOTE_MAX, NOTE_MIN } from '../config/moderationConfig'
import { parseApiError } from '../utils/errors'
import { truncate } from '../utils/format'
import styles from '../moderation.module.css'

/**
 * Hide content modal (_HideContentModal). Shows the content excerpt, a reason dropdown and a required administrative
 * note, then PATCHes action=HIDE. On success the parent refreshes and toasts. Server errors (409/403/503 validation)
 * are shown inline. Double-submit is prevented.
 */
export function HideContentModal({ isOpen, onClose, excerpt, initialNote = '', onSubmit }) {
  const [reason, setReason] = useState(HIDE_REASON_OPTIONS[0].value)
  const [note, setNote] = useState(initialNote)
  const [submitting, setSubmitting] = useState(false)
  const [error, setError] = useState(null)

  const trimmed = note.trim()
  const noteInvalid = trimmed.length < NOTE_MIN || trimmed.length > NOTE_MAX

  const handleSave = async () => {
    if (submitting) return
    if (noteInvalid) {
      setError(`An administrative note of ${NOTE_MIN}–${NOTE_MAX} characters is required.`)
      return
    }
    setSubmitting(true)
    setError(null)
    try {
      await onSubmit({ action: 'HIDE', reason, note: trimmed })
    } catch (err) {
      setError(parseApiError(err).message)
      setSubmitting(false)
    }
  }

  return (
    <Modal
      isOpen={isOpen}
      onClose={submitting ? () => {} : onClose}
      title="Hide content"
      footer={
        <>
          <Button variant="outline" onClick={onClose} disabled={submitting}>
            Cancel
          </Button>
          <Button className={styles.dangerBtn} onClick={handleSave} loading={submitting} disabled={submitting}>
            Hide content
          </Button>
        </>
      }
    >
      {error && (
        <p className={styles.modalError} role="alert">
          {error}
        </p>
      )}

      {excerpt && (
        <div className={styles.modalExcerpt}>
          <span className={styles.modalExcerptLabel}>Reported content excerpt</span>
          <p>“{truncate(excerpt, 220)}”</p>
        </div>
      )}

      <div className={styles.field}>
        <Select
          label="Reason"
          options={HIDE_REASON_OPTIONS}
          value={reason}
          onChange={(event) => setReason(event?.target ? event.target.value : event)}
          disabled={submitting}
          required
        />
      </div>

      <div className={styles.field}>
        <Textarea
          label="Administrative note"
          rows={4}
          value={note}
          maxLength={NOTE_MAX}
          placeholder="Enter internal moderation reason or details…"
          onChange={(event) => setNote(event.target.value)}
          disabled={submitting}
          required
        />
        <p className={styles.noteCounter}>
          {trimmed.length}/{NOTE_MAX}
        </p>
      </div>
    </Modal>
  )
}
