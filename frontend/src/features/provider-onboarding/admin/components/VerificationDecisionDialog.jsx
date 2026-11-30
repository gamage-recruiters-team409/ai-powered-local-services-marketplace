import { useState } from 'react'

import Badge from '../../../../shared/components/forms/Badge'
import Button from '../../../../shared/components/forms/Button'
import Modal from '../../../../shared/components/forms/Modal'
import Textarea from '../../../../shared/components/forms/Textarea'

import {
  STATUS_LABELS,
  STATUS_VARIANTS,
} from '../utils/adminVerificationQueueUtils'

import styles from '../styles/adminVerificationCase.module.css'
import actionButtonStyles from '../styles/adminVerificationActionButtons.module.css'

const DECISIONS = {
  APPROVE: {
    title: 'Approve provider verification?',
    description:
      'This will approve the provider verification and mark the provider as verified.',
    nextStatus: 'APPROVED',
    button: 'Approve',
    requiresReason: false,
  },
  REJECT: {
    title: 'Reject provider verification?',
    description:
      'Provide a reason for rejecting this verification. The provider will receive this reason.',
    nextStatus: 'REJECTED',
    button: 'Reject',
    requiresReason: true,
    reasonLabel: 'Reason for rejection',
    placeholder: 'Enter the reason for rejection',
  },
  RESUBMISSION: {
    title: 'Request verification resubmission?',
    description:
      'Specify the corrections or replacement documents required from the provider.',
    nextStatus: 'RESUBMISSION_REQUESTED',
    button: 'Send request',
    requiresReason: true,
    reasonLabel: 'Required corrections / documents',
    placeholder: 'Describe what the provider needs to correct or replace',
  },
}

export default function VerificationDecisionDialog({
  action,
  providerName,
  currentStatus,
  busy = false,
  onClose,
  onConfirm,
}) {
  const [reason, setReason] = useState('')
  const config = DECISIONS[action]

  if (!config) return null

  const validReason = reason.trim().length > 0
  const canSubmit = !config.requiresReason || validReason

  const handleSubmit = () => {
    if (!busy && canSubmit) {
      onConfirm(reason.trim())
    }
  }

  return (
    <Modal
      isOpen
      onClose={() => {
        if (!busy) onClose()
      }}
      closeOnBackdrop={!busy}
      showCloseButton={!busy}
      title={config.title}
      description={config.description}
      className={styles.decisionModal}
      footer={
        <div className={styles.dialogActions}>
          <Button
            variant="secondary"
            className={actionButtonStyles.outlineTeal}
            onClick={onClose}
            disabled={busy}
          >
            Cancel
          </Button>

          <Button
            loading={busy}
            disabled={!canSubmit}
            className={
              action === 'REJECT'
                ? [styles.rejectButton, actionButtonStyles.dangerSolid].join(' ')
                : ''
            }
            onClick={handleSubmit}
          >
            {config.button}
          </Button>
        </div>
      }
    >
      <div className={styles.decisionContent}>
        <div className={styles.decisionSummary}>
          <div>
            <span>Provider</span>
            <strong>{providerName || 'Provider'}</strong>
          </div>

          <div>
            <span>Current status</span>
            <Badge
              variant={STATUS_VARIANTS[currentStatus] || 'neutral'}
              size="small"
            >
              {STATUS_LABELS[currentStatus] || currentStatus}
            </Badge>
          </div>

          <div>
            <span>New status</span>
            <Badge
              variant={STATUS_VARIANTS[config.nextStatus] || 'neutral'}
              size="small"
            >
              {STATUS_LABELS[config.nextStatus]}
            </Badge>
          </div>
        </div>

        {config.requiresReason && (
          <div className={styles.reasonField}>
            <Textarea
              label={config.reasonLabel}
              required
              value={reason}
              onChange={(event) => setReason(event.target.value)}
              placeholder={config.placeholder}
              maxLength={500}
              rows={4}
              disabled={busy}
            />

            <div className={styles.reasonInformation}>
              <span>
                This reason will be shared with the provider.
              </span>
              <span>{reason.length} / 500</span>
            </div>
          </div>
        )}
      </div>
    </Modal>
  )
}
