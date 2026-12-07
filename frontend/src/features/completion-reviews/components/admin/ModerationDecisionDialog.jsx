import { useState } from 'react'

import { Button, Modal, Select, Textarea } from '../../../../shared/components/forms'
import CompletionIcon from '../CompletionIcons'
import ModalTitle from '../ModalTitle'
import { PUBLISH_REASONS, REMOVAL_REASONS } from '../../utils/moderationUtils'

const NOTE_MAX = 500

const COPY = {
  REMOVE: {
    title: 'Remove this review?',
    subtitle: 'The review will be hidden from the provider page.',
    icon: 'trash',
    tone: 'danger',
    reasons: REMOVAL_REASONS,
    info: 'The customer and the provider will be notified. Ratings will be recalculated.',
    confirm: 'Remove review',
    variant: 'destructive',
  },
  PUBLISH: {
    title: 'Publish this review?',
    subtitle: 'The review will be visible on the provider page.',
    icon: 'checkCircle',
    tone: 'success',
    reasons: PUBLISH_REASONS,
    info: "The customer will be notified, the user reports will be closed and the provider's rating will include this review.",
    confirm: 'Publish review',
    variant: 'primary',
  },
  KEEP: {
    title: 'Keep this review?',
    subtitle: 'The review stays visible on the provider page.',
    icon: 'checkCircle',
    tone: 'success',
    reasons: PUBLISH_REASONS,
    info: 'The user reports will be closed as dismissed. The rating does not change.',
    confirm: 'Keep review',
    variant: 'primary',
  },
  APPROVE_REPLY: {
    title: 'Approve this reply?',
    subtitle: "The provider's reply will be visible under the review.",
    icon: 'checkCircle',
    tone: 'success',
    reasons: null,
    info: 'The customer will be notified about the reply.',
    confirm: 'Approve reply',
    variant: 'primary',
  },
  HIDE_REPLY: {
    title: 'Hide this reply?',
    subtitle: "The provider's reply will not be shown to customers.",
    icon: 'trash',
    tone: 'danger',
    reasons: REMOVAL_REASONS,
    info: 'The review itself stays as it is. The reply is kept in the history.',
    confirm: 'Hide reply',
    variant: 'destructive',
  },
  RESTORE: {
    title: 'Restore this review?',
    subtitle: 'The review will be visible on the provider page again.',
    icon: 'restore',
    tone: 'success',
    reasons: null,
    info: "The customer and the provider will be notified and the provider's rating will include this review again.",
    confirm: 'Restore review',
    variant: 'primary',
  },
}

/**
 * S16 – confirm a moderation decision. kind: 'REMOVE' | 'PUBLISH' | 'KEEP' | 'RESTORE' | 'APPROVE_REPLY' | 'HIDE_REPLY'.
 * Remove, publish and keep need a reason (saved in the audit log; a removal reason is also shown to the customer);
 * the details note is internal and optional. The parent mounts it only while open (with key={kind}), so every
 * opening starts with an empty form.
 */
export default function ModerationDecisionDialog({ kind, isOpen, onClose, onSubmit, loading = false, error = null }) {
  const [reasonCode, setReasonCode] = useState('')
  const [note, setNote] = useState('')
  const [reasonError, setReasonError] = useState(null)

  if (!kind) {
    return null
  }
  const copy = COPY[kind]
  const needsReason = Boolean(copy.reasons)

  const submit = () => {
    if (needsReason && !reasonCode) {
      setReasonError('Please choose a reason')
      return
    }
    onSubmit({ reasonCode: needsReason ? reasonCode : undefined, note: note.trim() })
  }

  return (
    <Modal
      isOpen={isOpen}
      onClose={loading ? undefined : onClose}
      closeOnBackdrop={!loading}
      className={`sc-modal sc-modal--narrow rm-dialog rm-dialog--${copy.tone}`}
      title={<ModalTitle icon={copy.icon}>{copy.title}</ModalTitle>}
      footer={
        <>
          <Button variant="outline" onClick={onClose} disabled={loading}>Cancel</Button>
          <Button variant={copy.variant} onClick={submit} loading={loading}>{copy.confirm}</Button>
        </>
      }
    >
      <p className="rm-dialog-subtitle">{copy.subtitle}</p>
      {needsReason && (
        <Select
          label="Reason"
          required
          placeholder="Choose a reason"
          options={copy.reasons}
          value={reasonCode}
          onChange={(event) => {
            setReasonCode(event.target.value)
            setReasonError(null)
          }}
          error={reasonError}
          helperText="Saved in the audit log."
          disabled={loading}
        />
      )}
      <Textarea
        label="Details (optional)"
        rows={3}
        maxLength={NOTE_MAX}
        value={note}
        placeholder="Add a note for the audit log..."
        onChange={(event) => setNote(event.target.value)}
        disabled={loading}
      />
      <p className="sc-callout sc-callout--info">
        <CompletionIcon name="clock" />
        <span>{copy.info}</span>
      </p>
      {error && (
        <p className="sc-callout sc-callout--error" role="alert">
          <CompletionIcon name="alert" />
          <span>{error}</span>
        </p>
      )}
    </Modal>
  )
}
