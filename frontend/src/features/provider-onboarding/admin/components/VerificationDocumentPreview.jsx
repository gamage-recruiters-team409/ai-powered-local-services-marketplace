
import { useEffect, useState } from 'react'

import Badge from '../../../../shared/components/forms/Badge'
import Button from '../../../../shared/components/forms/Button'
import Modal from '../../../../shared/components/forms/Modal'
import PageLoader from '../../../../shared/components/feedback/PageLoader'

import { getAdminVerificationDocumentAccess } from '../../services/adminVerificationApi'
import {
  getDocumentTypeLabel,
  formatFileSize,
} from '../utils/adminVerificationCaseUtils'
import { formatSubmittedDate } from '../utils/adminVerificationQueueUtils'

import styles from '../styles/adminVerificationCase.module.css'

function isSafeDocumentUrl(value) {
  try {
    return new URL(value).protocol === 'https:'
  } catch {
    return false
  }
}

export default function VerificationDocumentPreview({
  providerId,
  document,
  onClose,
}) {
  const [access, setAccess] = useState(null)
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [attempt, setAttempt] = useState(0)

  useEffect(() => {
    if (!providerId || !document?.id) return undefined

    const controller = new AbortController()

    async function loadDocumentAccess() {
      setLoading(true)
      setError('')
      setAccess(null)

      try {
        const response = await getAdminVerificationDocumentAccess(
          providerId,
          document.id,
          { signal: controller.signal },
        )

        if (controller.signal.aborted) return

        if (!isSafeDocumentUrl(response?.accessUrl)) {
          throw new Error('Secure document access is unavailable.')
        }

        if (
          response.expiresAt
          && Date.parse(response.expiresAt) <= Date.now()
        ) {
          throw new Error(
            'The document access link has expired. Please retry.',
          )
        }

        setAccess(response)
      } catch (loadError) {
        if (!controller.signal.aborted) {
          setError(
            loadError?.message
            || 'Unable to open the verification document.',
          )
        }
      } finally {
        if (!controller.signal.aborted) {
          setLoading(false)
        }
      }
    }

    loadDocumentAccess()

    return () => controller.abort()
  }, [providerId, document?.id, attempt])

  if (!document) return null

  const format = String(document.format ?? '').toLowerCase()
  const imageFormat = ['jpg', 'jpeg', 'png', 'webp'].includes(format)

  return (
    <Modal
      isOpen
      onClose={onClose}
      title={getDocumentTypeLabel(document.documentType)}
      description="Secure verification document preview"
      className={styles.documentModal}
      footer={
        <div className={styles.previewFooter}>
          <Button variant="secondary" onClick={onClose}>
            Close
          </Button>
        </div>
      }
    >
      <div className={styles.documentPreviewContent}>
        <dl className={styles.documentMetadata}>
          <div>
            <dt>Document type</dt>
            <dd>{getDocumentTypeLabel(document.documentType)}</dd>
          </div>
          <div>
            <dt>File name</dt>
            <dd>{document.originalFileName || '—'}</dd>
          </div>
          <div>
            <dt>Uploaded date</dt>
            <dd>{formatSubmittedDate(document.uploadedAt)}</dd>
          </div>
          <div>
            <dt>File size</dt>
            <dd>{formatFileSize(document.bytes)}</dd>
          </div>
          <div>
            <dt>Status</dt>
            <dd>
              <Badge size="small" variant="neutral">
                {document.status || 'Unknown'}
              </Badge>
            </dd>
          </div>
        </dl>

        <div className={styles.documentViewer}>
          {loading && (
            <PageLoader label="Preparing secure document preview..." />
          )}

          {!loading && error && (
            <div className={styles.documentError} role="alert">
              <p>{error}</p>
              <Button
                variant="secondary"
                onClick={() => setAttempt((value) => value + 1)}
              >
                Retry
              </Button>
            </div>
          )}

          {!loading && access && (
            imageFormat ? (
              <img
                className={styles.previewImage}
                src={access.accessUrl}
                alt={`Verification document: ${document.originalFileName || 'image'}`}
                referrerPolicy="no-referrer"
              />
            ) : (
              <iframe
                className={styles.previewFrame}
                src={access.accessUrl}
                title={`Secure preview: ${document.originalFileName || 'document'}`}
                referrerPolicy="no-referrer"
              />
            )
          )}
        </div>

        {access && (
          <a
            className={styles.openDocumentLink}
            href={access.accessUrl}
            target="_blank"
            rel="noopener noreferrer"
          >
            Open secure document in a new tab
          </a>
        )}

        <div className={styles.documentNotice}>
          <strong>Private document</strong>
          <p>
            This verification document is restricted to its owner and
            authorized Admin reviewers. Do not share or expose its content
            publicly. Document access is temporary.
          </p>
        </div>
      </div>
    </Modal>
  )
}
