import { useState } from 'react'

import { Button, Modal, Textarea } from '../../../shared/components/forms'
import { NOTE_MAX, NOTE_MIN } from '../config/moderationConfig'
import { parseApiError } from '../utils/errors'
import styles from '../moderation.module.css'

/**
 * Reject report modal (_RejectReportModal). Explains that the content stays visible and the reporter is told the report
 * was not upheld, takes a required administrative note, then PATCHes action=REJECT. Server errors are shown inline;
 * double-submit is prevented.
 */
export function RejectReportModal({ isOpen, onClose, initialNote = '', onSubmit }) {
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
      await onSubmit({ action: 'REJECT', note: trimmed })
    } catch (err) {
      setError(parseApiError(err).message)
      setSubmitting(false)
    }
  }

  return (
    <Modal
      isOpen={isOpen}
      onClose={submitting ? () => {} : onClose}
      title="Reject report"
      footer={
        <>
          <Button variant="outline" onClick={onClose} disabled={submitting}>
            Cancel
          </Button>
          <Button onClick={handleSave} loading={submitting} disabled={submitting}>
            Reject report
          </Button>
        </>
      }
    >
      {error && (
        <p className={styles.modalError} role="alert">
          {error}
        </p>
      )}

      <p className={styles.modalLede}>
        The content stays visible and the case will be closed as rejected (reporter notification is pending WP06 integration).
      </p>

      <div className={styles.field}>
        <Textarea
          label="Administrative note"
          rows={4}
          value={note}
          maxLength={NOTE_MAX}
          placeholder="Enter explanation or justification for rejecting this report…"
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
