import { useEffect, useId, useMemo, useRef, useState } from 'react'
import { useNavigate } from 'react-router-dom'
import { ProviderPage } from '../../../shared/layouts/provider'
import { Button, Input, Modal } from '../../../shared/components/forms'
import { InlineMessage, PageError, PageLoader, useToast } from '../../../shared/components/feedback'
import {
  getMyProviderProfile,
  getMyProviderVerificationStatus,
  getMyVerificationDocuments,
  removeMyVerificationDocument,
  submitMyProviderVerification,
  uploadMyVerificationDocument,
} from '../services/providerProfileApi'
import {
  DOCUMENT_LABELS,
  documentDisplayTitle,
  validateVerificationUpload,
  EDITABLE_VERIFICATION_STATUSES,
  VERIFICATION_STATUS_LABELS,
  colomboDateString,
  displayDocuments,
  documentsUploadedAfter,
  formatDocumentDate,
  isDocumentCurrent,
  isDocumentExpired,
  newestDocumentOfType,
  requiredDocumentTypes,
  sortUploadedDocuments,
  verificationUploadCutoff,
} from '../services/providerVerificationUiUtils'
import useProviderDocumentPreview from '../hooks/useProviderDocumentPreview'
import ProviderVerificationStatusPanel from '../components/ProviderVerificationStatusPanel'
import ProviderFeatureIcon from '../components/ProviderFeatureIcon'
import styles from '../providerVerificationDocuments.module.css'

// Match the existing WP02 backend, which accepts PDF/JPG/PNG files up to 10 MB.
const MAX_BYTES = 10 * 1024 * 1024
const ALLOWED_TYPES = new Set(['application/pdf', 'image/jpeg', 'image/png'])

function DocumentCard({
  title, detail, document, number, required, expired, disabled,
  onUpload, onView, onRemove, canRemove = false,
}) {
  return (
    <article className={styles.documentCard}>
      <span className={styles.docIcon} aria-hidden="true">
        <ProviderFeatureIcon name="document" size={23} />
      </span>
      <div className={styles.documentBody}>
        <h3>{number}. {title} {required && <span className={styles.required}>*</span>}</h3>
        <p>{detail}</p>
        <small>Accepted formats: PDF, JPG, PNG | Maximum size: 10 MB</small>
        {document && (
          <p className={`${styles.uploadedDocument} ${expired ? styles.expiredDocument : ''}`}>
            {expired ? 'Expired: ' : 'Uploaded: '}{document.originalFileName || 'Document'}
          </p>
        )}
        {document && <DocumentDateLines document={document} />}
      </div>
      <div className={styles.documentActions}>
        {document && <Button variant="outline" onClick={onView}>View</Button>}
        {document && canRemove && (
          <Button variant="outline" disabled={disabled} className={styles.removeButton} onClick={onRemove}>Remove</Button>
        )}
        {!disabled && (
          <Button variant="outline" disabled={disabled} onClick={onUpload}>
            {expired ? 'Upload replacement' : document ? 'Upload new file' : 'Upload file'}
          </Button>
        )}
      </div>
    </article>
  )
}

/**
 * WP02-only native date input with a visible calendar button.
 * The browser keeps its accessible date validation and native picker;
 * showPicker() is invoked directly from the user's click when supported.
 */
function CalendarDateField({ label, value, min, max, onChange, disabled }) {
  const inputRef = useRef(null)
  const inputId = useId()

  function openCalendar() {
    const input = inputRef.current
    if (!input || disabled) return

    if (typeof input.showPicker === 'function') {
      try {
        input.showPicker()
        return
      } catch {
        // Some browsers or contexts restrict showPicker; focus remains usable.
      }
    }
    input.focus()
  }

  return (
    <div className={styles.calendarDateField}>
      <label htmlFor={inputId}>
        {label} <span className={styles.required}>*</span>
      </label>
      <div className={styles.calendarInputWrap}>
        <input
          ref={inputRef}
          id={inputId}
          className={styles.calendarDateInput}
          type="date"
          required
          min={min}
          max={max}
          value={value}
          onChange={(event) => onChange(event.target.value)}
          disabled={disabled}
        />
        <button
          type="button"
          className={styles.calendarOpenButton}
          onClick={openCalendar}
          disabled={disabled}
          aria-label={`Open ${label.toLowerCase()} calendar`}
          title={`Choose ${label.toLowerCase()}`}
        >
          <svg
            viewBox="0 0 24 24"
            width="20"
            height="20"
            fill="none"
            stroke="currentColor"
            strokeWidth="1.8"
            strokeLinecap="round"
            strokeLinejoin="round"
            aria-hidden="true"
          >
            <rect x="3" y="5" width="18" height="16" rx="2" />
            <path d="M7 3v4M17 3v4M3 10h18" />
            <path d="M8 14h.01M12 14h.01M16 14h.01M8 18h.01M12 18h.01" />
          </svg>
        </button>
      </div>
    </div>
  )
}

function DocumentDateLines({ document }) {
  if (!document) return null

  const datesNotRequired = document.documentType === 'ID'

  return (
    <>
      <small className={styles.docDateInfo}>
        Issue date: {document.issueDate
          ? formatDocumentDate(document.issueDate)
          : datesNotRequired ? 'Not required' : 'Not recorded'}
      </small>
      <small className={styles.docDateInfo}>
        Expiry date: {document.expiryDate
          ? formatDocumentDate(document.expiryDate)
          : datesNotRequired ? 'Not required' : 'Not recorded'}
      </small>
    </>
  )
}

// Display-only component.
// Existing backend permissions determine whether removal is allowed.
function EvidenceRow({
  document,
  pending = false,
  expired = false,
  canRemove = false,
  onView,
  onRemove,
  busy,
}) {
  return (
    <article className={styles.savedDocument}>
      <span aria-hidden="true">
        <ProviderFeatureIcon name="document" size={21} />
      </span>

      <div>
        <strong>{documentDisplayTitle(document)}</strong>
        <small>{document.originalFileName || 'Uploaded document'}</small>
        <small>Uploaded: {formatDocumentDate(document.uploadedAt)}</small>
        <DocumentDateLines document={document} />
      </div>

      {pending && (
        <span className={styles.pendingBadge}>NEW UPLOAD</span>
      )}

      {!pending && expired && (
        <span className={styles.oldExpiredBadge}>EXPIRED</span>
      )}

      <span className={styles.evidenceActions}>
        <Button
          variant="outline"
          onClick={() => onView(document)}
        >
          View
        </Button>

        {pending && canRemove && (
          <Button
            variant="outline"
            className={styles.removeButton}
            disabled={busy}
            onClick={() => onRemove(document)}
          >
            Remove
          </Button>
        )}
      </span>
    </article>
  )
}

function UploadModal({
  uploadType,
  uploadFile,
  issueDate,
  expiryDate,
  documentName,
  additionalCertificate,
  today,
  uploading,
  uploadError,
  inputRef,
  onClose,
  onUpload,
  onFileChange,
  onIssueDateChange,
  onExpiryDateChange,
  onDocumentNameChange,
}) {
  const isIdentity = uploadType === 'ID'
  const isCertificate = uploadType === 'CERTIFICATE'
  const nextDay = today
    ? new Date(Date.parse(`${today}T00:00:00Z`) + 86400000).toISOString().slice(0, 10)
    : undefined
  const earliestExpiry = issueDate && issueDate > (nextDay || '') ? issueDate : nextDay

  return (
    <Modal
      isOpen={Boolean(uploadType)}
      onClose={onClose}
      closeOnBackdrop={!uploading}
      title={`Upload ${DOCUMENT_LABELS[uploadType]?.toLowerCase() || 'document'}`}
      className={styles.uploadModal}
    >
      <form className={styles.uploadForm} onSubmit={onUpload}>
        <p>Choose a valid document for your provider verification. Files are stored privately.</p>
        {additionalCertificate && isCertificate && (
          <Input
            label="Certificate / qualification name"
            required
            maxLength={100}
            placeholder="For example, Electrical Safety Certificate"
            value={documentName}
            onChange={(event) => onDocumentNameChange(event.target.value)}
            disabled={uploading}
            helperText="This name will appear on your uploaded certificate card."
          />
        )}
        <div
          className={styles.dropzone}
          onDragOver={(event) => event.preventDefault()}
          onDrop={(event) => {
            event.preventDefault()
            if (!uploading) onFileChange(event.dataTransfer.files?.[0] || null)
          }}
        >
          <span className={styles.dropIcon} aria-hidden="true"><ProviderFeatureIcon name="upload" size={27} /></span>
          <strong>Drag and drop your file here</strong>
          <span>or</span>
          <Button variant="outline" disabled={uploading} onClick={() => inputRef.current?.click()}>Browse files</Button>
          <small>PDF, JPG or PNG · Maximum 10 MB</small>
          <input
            ref={inputRef}
            type="file"
            accept=".pdf,.jpg,.jpeg,.png,application/pdf,image/jpeg,image/png"
            className={styles.hiddenFile}
            aria-label="Choose verification document"
            disabled={uploading}
            onChange={(event) => onFileChange(event.target.files?.[0] || null)}
          />
        </div>
        {uploadFile && (
          <div className={styles.filePreview}>
            <ProviderFeatureIcon name="document" size={22} />
            <div><strong>{uploadFile.name}</strong><small>{(uploadFile.size / 1024 / 1024).toFixed(2)} MB</small></div>
            <Button variant="outline" disabled={uploading} onClick={() => onFileChange(null)}>Remove file</Button>
          </div>
        )}
        {!isIdentity && (
          <div className={styles.dateGrid}>
            <CalendarDateField
              label="Issue date"
              max={today || undefined}
              value={issueDate}
              onChange={onIssueDateChange}
              disabled={uploading}
            />
            <CalendarDateField
              label="Expiry date"
              min={earliestExpiry}
              value={expiryDate}
              onChange={onExpiryDateChange}
              disabled={uploading}
            />
          </div>
        )}
        {uploadError && <InlineMessage variant="error">{uploadError}</InlineMessage>}
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={onClose} disabled={uploading}>Cancel</Button>
          <Button type="submit" loading={uploading} disabled={!uploadFile || uploading}>Upload</Button>
        </div>
      </form>
    </Modal>
  )
}

function ProviderDocumentPreview({ document, previewAccess, loading, error, onClose }) {
  const url = previewAccess?.accessUrl
  let safeUrl = ''
  try {
    if (url && new URL(url).protocol === 'https:') safeUrl = url
  } catch { /* Refuse malformed or unsafe URLs. */ }
  const isPdf = document?.format?.toLowerCase() === 'pdf'
  return (
    <Modal
      isOpen={Boolean(document)}
      onClose={onClose}
      title={document ? documentDisplayTitle(document) : 'Verification document'}
      className={styles.previewModal}
    >
      <div className={styles.previewContent}>
        <p>{document?.originalFileName || 'Your uploaded document'}</p>
        {loading && <p>Loading secure document preview…</p>}
        {error && <InlineMessage variant="error">{error}</InlineMessage>}
        {safeUrl && (isPdf ? (
          <iframe src={safeUrl} title={`Secure preview: ${document?.originalFileName}`} referrerPolicy="no-referrer" />
        ) : (
          <img src={safeUrl} alt={`Secure preview of ${document?.originalFileName}`} referrerPolicy="no-referrer" />
        ))}
        <div className={styles.modalActions}>
          <Button variant="outline" onClick={onClose}>Close</Button>
        </div>
      </div>
    </Modal>
  )
}

export default function ProviderVerificationDocumentsPage() {
  const navigate = useNavigate()
  const toast = useToast()
  const fileInputRef = useRef(null)

  const [loading, setLoading] = useState(true)
  const [reloadKey, setReloadKey] = useState(0)
  const [error, setError] = useState('')
  const [profile, setProfile] = useState(null)
  const [verification, setVerification] = useState(null)
  const [documents, setDocuments] = useState([])
  const [today, setToday] = useState('')
  const [editingDocuments, setEditingDocuments] = useState(false)
  const [uploadType, setUploadType] = useState(null)
  const [uploadFile, setUploadFile] = useState(null)
  const [documentName, setDocumentName] = useState('')
  const [additionalCertificate, setAdditionalCertificate] = useState(false)
  const [removeCandidate, setRemoveCandidate] = useState(null)
  const [removing, setRemoving] = useState(false)
  const {
    previewDocument,
    previewAccess,
    previewError,
    previewLoading,
    viewDocument,
    closePreview,
  } = useProviderDocumentPreview()
  const [issueDate, setIssueDate] = useState('')
  const [expiryDate, setExpiryDate] = useState('')
  const [uploadError, setUploadError] = useState('')
  const [uploading, setUploading] = useState(false)
  const [submitting, setSubmitting] = useState(false)
  const [submitError, setSubmitError] = useState('')

  useEffect(() => {
    let active = true
    async function load() {
      try {
        const profileResult = await getMyProviderProfile().catch((failure) => {
          if (failure?.status === 404 || failure?.response?.status === 404) return null
          throw failure
        })
        if (!active) return
        if (!profileResult) {
          setProfile(null)
          setVerification(null)
          setDocuments([])
          setError('')
          return
        }
        const [status, documentList] = await Promise.all([
          getMyProviderVerificationStatus(),
          getMyVerificationDocuments(),
        ])
        if (!active) return
        setProfile(profileResult)
        setVerification(status)
        setDocuments(sortUploadedDocuments(documentList))
        setToday(colomboDateString(new Date()))
        setError('')
      } catch (failure) {
        if (active) setError(failure.message || 'Unable to load verification details.')
      } finally {
        if (active) setLoading(false)
      }
    }
    load()
    return () => { active = false }
  }, [reloadKey])

  const shownDocuments = useMemo(() => displayDocuments(documents), [documents])
  const status = verification?.status || 'NOT_SUBMITTED'
  const canEdit = EDITABLE_VERIFICATION_STATUSES.includes(status)
  const requiresUpdates = ['REJECTED', 'RESUBMISSION_REQUESTED', 'EXPIRED'].includes(status)
  const categoryReverification = status === 'RESUBMISSION_REQUESTED' && /categor(y|ies)/i.test(verification?.decisionReason || '')
  const showReverification = editingDocuments && (status === 'EXPIRED' || categoryReverification)
  const neededTypes = requiredDocumentTypes(profile?.providerType)

  // F1: Restore mandatory-document upload controls only when the
  // latest required identity or business document is missing/invalid.
  // Valid previously submitted documents remain protected.
  const missingMandatoryTypes = neededTypes.filter(
    (type) => !isDocumentCurrent(newestDocumentOfType(documents, type), today),
  )

  const requiredReady = missingMandatoryTypes.length === 0
  // Old upload records may remain on the server; assess the newest upload per type.
  const typesPresent = [...new Set(documents.map((document) => document.documentType))]
  const newestByTypeValid = typesPresent.every((type) => isDocumentCurrent(newestDocumentOfType(documents, type), today))
  const previousCutoff = verificationUploadCutoff(verification)
  const hasUpdatedUpload = documentsUploadedAfter(documents, previousCutoff)
  const canSubmit = canEdit && requiredReady && newestByTypeValid
    && (!requiresUpdates || hasUpdatedUpload) && !uploading && !submitting && !removing
  const certificates = shownDocuments.filter(
    (document) => document.documentType === 'CERTIFICATE'
  )

  const previousDocumentsCutoff = verificationUploadCutoff(verification)

  // Reuse existing removal eligibility to distinguish new drafts
  // from previously submitted protected evidence.
  const newEvidence = shownDocuments.filter(
    (document) => canRemoveDocument(document)
  )

  const previousEvidence = shownDocuments.filter(
    (document) => !canRemoveDocument(document)
  )

  const expiredDocuments = previousEvidence.filter(
    (document) => isDocumentExpired(document, today)
  )

  const nonExpiredDocuments = previousEvidence.filter(
    (document) => !isDocumentExpired(document, today)
  )

  function canRemoveDocument(document) {
    if (!canEdit || !document?.id) return false
    if (status === 'NOT_SUBMITTED') return true
    if (!previousDocumentsCutoff) return false
    const uploaded = Date.parse(document.uploadedAt || '')
    const cutoff = Date.parse(previousDocumentsCutoff)
    return Number.isFinite(uploaded) && Number.isFinite(cutoff) && uploaded > cutoff
  }

  async function removeDocument() {
    if (!removeCandidate || !canRemoveDocument(removeCandidate) || removing) return
    setRemoving(true)
    try {
      await removeMyVerificationDocument(removeCandidate.id)
      setDocuments((current) => current.filter((document) => document.id !== removeCandidate.id))
      setRemoveCandidate(null)
      setSubmitError('')
      toast.success('Document removed.')
      try {
        const refreshed = await getMyVerificationDocuments()
        setDocuments(sortUploadedDocuments(refreshed))
      } catch { /* The DELETE succeeded; stale GET results are not restored. */ }
    } catch (failure) {
      toast.error(failure.message || 'Unable to remove this document.')
    } finally {
      setRemoving(false)
    }
  }

  function openUploader(type, isAdditionalCertificate = false) {
    if (!canEdit || uploading || submitting || removing) return
    setUploadType(type)
    setAdditionalCertificate(isAdditionalCertificate)
    setDocumentName('')
    setUploadFile(null)
    setIssueDate('')
    setExpiryDate('')
    setUploadError('')
    if (fileInputRef.current) fileInputRef.current.value = ''
  }

  function closeUploader() {
    if (uploading) return
    setUploadType(null)
    setAdditionalCertificate(false)
    setDocumentName('')
    setUploadFile(null)
    setUploadError('')
    if (fileInputRef.current) fileInputRef.current.value = ''
  }

  function chooseFile(file) {
    setUploadFile(file)
    setUploadError('')
    if (!file && fileInputRef.current) fileInputRef.current.value = ''
  }

  async function handleUpload(event) {
    event.preventDefault()
    if (!uploadType || !uploadFile) {
      setUploadError('Choose a document to upload.')
      return
    }
    if (!ALLOWED_TYPES.has(uploadFile.type)) {
      setUploadError('Only PDF, JPG and PNG files are supported.')
      return
    }
    if (uploadFile.size > MAX_BYTES || uploadFile.size === 0) {
      setUploadError('The document must be nonempty and no larger than 10 MB.')
      return
    }
    const dateError = validateVerificationUpload({
      documentType: uploadType,
      issueDate,
      expiryDate,
      documentName,
      additionalCertificate,
    }, colomboDateString(new Date()))
    if (dateError) {
      setUploadError(dateError)
      return
    }
    setUploading(true)
    setUploadError('')
    try {
      const savedDocument = await uploadMyVerificationDocument({
        documentType: uploadType, file: uploadFile,
        issueDate: uploadType === 'ID' ? '' : issueDate,
        expiryDate: uploadType === 'ID' ? '' : expiryDate,
        documentName: additionalCertificate ? documentName.trim() : '',
      })
      // The POST has succeeded. Reflect it even if a subsequent GET fails.
      if (savedDocument) {
        setDocuments((current) => sortUploadedDocuments([savedDocument, ...current]))
      }
      try {
        const latest = await getMyVerificationDocuments()
        setDocuments(sortUploadedDocuments(latest))
      } catch {
        // The upload itself succeeded; the next load can refresh metadata.
      }
      setToday(colomboDateString(new Date()))
      setUploadType(null)
      setAdditionalCertificate(false)
      setDocumentName('')
      setUploadFile(null)
      setIssueDate('')
      setExpiryDate('')
      setSubmitError('')
      toast.success('Verification document uploaded successfully.')
    } catch (failure) {
      setUploadError(failure.message || 'Unable to upload your document.')
    } finally {
      setUploading(false)
    }
  }

  async function submitVerification() {
    if (!canSubmit) return
    setSubmitting(true)
    setSubmitError('')
    try {
      const updated = await submitMyProviderVerification()
      setVerification(updated)
      setEditingDocuments(false)
      toast.success('Verification submitted for review.')
      // A refresh failure must never turn a successful submission into an error.
      try {
        const latest = await getMyVerificationDocuments()
        setDocuments(sortUploadedDocuments(latest))
      } catch {
        // Previously loaded documents remain visible; the next page load retries.
      }
    } catch (failure) {
      setSubmitError(failure.message || 'Unable to submit. Review your documents and try again.')
    } finally {
      setSubmitting(false)
    }
  }

  if (loading) return (
    <ProviderPage title="Verification documents" showBack={false} plain>
      <PageLoader label="Loading verification details..." />
    </ProviderPage>
  )
  if (error) return (
    <ProviderPage title="Verification documents" showBack={false} plain>
      <PageError title="Verification unavailable" message={error} onRetry={() => { setLoading(true); setReloadKey((value) => value + 1) }} />
    </ProviderPage>
  )
  if (!profile) return (
    <ProviderPage title="Submit verification documents" subtitle="Complete your provider profile before submitting documents." showBack={false} plain>
      <div className={styles.emptyProfile}>
        <p>Your provider profile has not been created yet.</p>
        <Button onClick={() => navigate('/provider/profile')}>Complete provider profile</Button>
      </div>
    </ProviderPage>
  )

  if (status !== 'NOT_SUBMITTED' && !editingDocuments) return (
    <div className={styles.pageShell}>
      <div className={styles.breadcrumb}>Provider <span>/</span> Verification <span>/</span> Status</div>
      <ProviderPage title="Verification Status" subtitle="Track the progress of your provider verification." showBack={false} plain>
        <ProviderVerificationStatusPanel
          verification={verification}
          documents={documents}
          asOfDate={today}
          onViewProfile={() => navigate('/provider/profile')}
          onEditDocuments={() => { if (canEdit) { setSubmitError(''); setEditingDocuments(true) } }}
        />
      </ProviderPage>
    </div>
  )

  return (
    <div className={styles.pageShell}>
      <div className={styles.breadcrumb}>
        Provider <span>/</span> {showReverification ? 'Verification / Re-verification' : 'My Profile / Documents'}
      </div>
      <ProviderPage
        title={showReverification ? 'Re-verification required' : 'Submit verification documents'}
        subtitle={showReverification ? 'Upload updated documents to request another verification review.' : 'Upload the required documents so your provider profile can be reviewed.'}
        showBack={false}
        plain
      >
        <div className={styles.content}>
          {!showReverification && (
            <div className={styles.progress} aria-label="Provider setup progress">
              <div className={styles.stepDone}><span>✓</span><strong>Provider profile</strong></div>
              <div className={styles.progressLine} aria-hidden="true" />
              <div className={styles.stepCurrent}><span>2</span><strong>Verification documents</strong></div>
            </div>
          )}

          {showReverification ? (
            <>
              <div className={styles.warningBanner}>
                <ProviderFeatureIcon name="alert" size={23} />
                <div>
                  <strong>Why is re-verification required?</strong>
                  <p>{status === 'EXPIRED'
                    ? 'Your previous verification is marked expired. Check the document dates below and upload valid supporting evidence.'
                    : verification?.decisionReason || 'Your selected service categories require updated verification evidence.'}</p>
                </div>
              </div>
              <section className={`${styles.section} ${styles.boxedSection} ${styles.newEvidenceSection}`}>
                <h2>New uploads — pending submission ({newEvidence.length})</h2>

                <p>
                  These documents were added for your current re-verification.
                  You can view or remove them before submitting.
                  Previously submitted files remain protected.
                </p>

                {newEvidence.length ? (
                  <div className={styles.docList}>
                    {newEvidence.map((document) => (
                      <EvidenceRow
                        key={document.id}
                        document={document}
                        pending
                        canRemove={canRemoveDocument(document)}
                        busy={uploading || submitting || removing}
                        onView={viewDocument}
                        onRemove={setRemoveCandidate}
                      />
                    ))}
                  </div>
                ) : (
                  <p className={styles.hint}>
                    No new documents uploaded yet.
                    Use the upload options below.
                  </p>
                )}
              </section>

              {status === 'EXPIRED' && <section className={`${styles.section} ${styles.boxedSection}`}>
                <h2>Previously submitted expired documents</h2>
                <p>
                  These older documents have expired dates and cannot be
                  removed. Upload valid replacement evidence below.
                </p>
                <div className={styles.docList}>
                  {expiredDocuments.length ? expiredDocuments.map((document, index) => (
                    <DocumentCard
                      key={document.id || `expired-${index}`}
                      title={documentDisplayTitle(document)}
                      detail={`Recorded expiry: ${formatDocumentDate(document.expiryDate)}`}
                      document={document}
                      number={index + 1}
                      expired
                      disabled={!canEdit || uploading || submitting || removing}
                      onUpload={() => openUploader(document.documentType, document.documentType === 'CERTIFICATE')}
                      onView={() => viewDocument(document)}
                      canRemove={canRemoveDocument(document)}
                      onRemove={() => setRemoveCandidate(document)}
                    />
                  )) : <p className={styles.hint}>No expired document can be identified from the available metadata. You can upload updated evidence using the controls below.</p>}
                </div>
              </section>}
              {status === 'EXPIRED' && nonExpiredDocuments.length > 0 && (
                <section className={`${styles.section} ${styles.boxedSection}`}>
                  <h2>Previously submitted documents</h2>
                  <p>
                    These older documents are read-only.
                    Their recorded dates appear below.
                  </p>
                  <div className={styles.docList}>
                    {nonExpiredDocuments.map((document, index) => (
                      <EvidenceRow
                        key={document.id || `saved-${index}`}
                        document={document}
                        onView={viewDocument}
                      />
                    ))}
                  </div>
                </section>
              )}
              <section className={`${styles.section} ${styles.boxedSection}`}>
                <h2>{categoryReverification ? 'Documents for your updated services' : 'Upload updated documents'}</h2>
                <p>{categoryReverification
                  ? missingMandatoryTypes.length
                    ? 'Add certificates for your updated services and replace any missing or expired required documents shown below.'
                    : 'Add supporting certificates for your updated service categories. Your previously submitted identity and business documents remain on record.'
                  : 'Upload a replacement or additional evidence before submitting re-verification.'}</p>
                <div className={styles.quickUploads}>
                  {(!categoryReverification || missingMandatoryTypes.includes('ID')) && (
                    <Button
                      variant="outline"
                      disabled={uploading || submitting || removing}
                      onClick={() => openUploader('ID')}
                    >
                      {categoryReverification
                        ? 'Replace identity document'
                        : 'Upload identity document'}
                    </Button>
                  )}

                  {profile.providerType === 'BUSINESS' &&
                    (!categoryReverification || missingMandatoryTypes.includes('BUSINESS')) && (
                      <Button
                        variant="outline"
                        disabled={uploading || submitting || removing}
                        onClick={() => openUploader('BUSINESS')}
                      >
                        {categoryReverification
                          ? 'Replace business registration'
                          : 'Upload business registration'}
                      </Button>
                    )}

                  {!categoryReverification && (
                    <Button
                      variant="outline"
                      disabled={uploading || submitting || removing}
                      onClick={() => openUploader('CERTIFICATE')}
                    >
                      Upload certificate
                    </Button>
                  )}

                  <Button
                    variant="outline"
                    disabled={uploading || submitting || removing}
                    onClick={() => openUploader('CERTIFICATE', true)}
                  >
                    + Add another certificate
                  </Button>
                </div>
                {categoryReverification && previousEvidence.length > 0 && (
                  <p className={styles.hint}>
                    Earlier submitted documents remain available
                    on your verification status page.
                  </p>
                )}
              </section>
            </>
          ) : (
            <section className={styles.section} aria-labelledby="verification-documents-title">
              <h2 id="verification-documents-title">Verification documents</h2>
              <p>Required documents depend on whether you have an individual or business provider profile.</p>
              <div className={styles.notice}>ⓘ Verification documents are private and accessible only through authorised services.</div>
              {requiresUpdates && (
                <div className={styles.statusLine}>
                  <strong>Current status: {VERIFICATION_STATUS_LABELS[status] || status}</strong>
                  {verification?.decisionReason && <p>Reason: {verification.decisionReason}</p>}
                  {!verification?.decisionReason && <p>Review the requested changes and upload updated evidence.</p>}
                </div>
              )}
              <div className={styles.docList}>
                <DocumentCard
                  number={1}
                  title="Identity document"
                  detail="Upload a valid government-issued identity document."
                  document={newestDocumentOfType(documents, 'ID')}
                  required
                  expired={isDocumentExpired(newestDocumentOfType(documents, 'ID'), today)}
                  disabled={!canEdit || uploading || submitting || removing}
                  onUpload={() => openUploader('ID')}
                  onView={() => viewDocument(newestDocumentOfType(documents, 'ID'))}
                  canRemove={canRemoveDocument(newestDocumentOfType(documents, 'ID'))}
                  onRemove={() => setRemoveCandidate(newestDocumentOfType(documents, 'ID'))}
                />
                {profile.providerType === 'BUSINESS' && (
                  <DocumentCard
                    number={2}
                    title="Business registration"
                    detail="Required for business provider profiles."
                    document={newestDocumentOfType(documents, 'BUSINESS')}
                    required
                    expired={isDocumentExpired(newestDocumentOfType(documents, 'BUSINESS'), today)}
                    disabled={!canEdit || uploading || submitting || removing}
                    onUpload={() => openUploader('BUSINESS')}
                    onView={() => viewDocument(newestDocumentOfType(documents, 'BUSINESS'))}
                    canRemove={canRemoveDocument(newestDocumentOfType(documents, 'BUSINESS'))}
                    onRemove={() => setRemoveCandidate(newestDocumentOfType(documents, 'BUSINESS'))}
                  />
                )}
                {certificates.length ? certificates.map((document, index) => (
                  <DocumentCard
                    key={document.id || `certificate-${index}`}
                    number={(profile.providerType === 'BUSINESS' ? 3 : 2) + index}
                    title={documentDisplayTitle(document)}
                    detail="Supporting certificate or qualification."
                    document={document}
                    expired={isDocumentExpired(document, today)}
                    disabled={!canEdit || uploading || submitting || removing}
                    onUpload={() => openUploader('CERTIFICATE')}
                    onView={() => viewDocument(document)}
                    canRemove={canRemoveDocument(document)}
                    onRemove={() => setRemoveCandidate(document)}
                  />
                )) : (
                  <DocumentCard
                    number={profile.providerType === 'BUSINESS' ? 3 : 2}
                    title="Certificate / qualification"
                    detail="Provide supporting certificates if your service categories require them."
                    disabled={!canEdit || uploading || submitting || removing}
                    onUpload={() => openUploader('CERTIFICATE')}
                  />
                )}
              </div>
              {canEdit && <div className={styles.addCertificate}><Button variant="outline" disabled={uploading || submitting || removing} onClick={() => openUploader('CERTIFICATE', true)}>+ Add another certificate</Button></div>}
            </section>
          )}

          {submitError && <InlineMessage variant="error">{submitError}</InlineMessage>}
          <div className={styles.actions}>
            <Button variant="outline" onClick={() => editingDocuments ? setEditingDocuments(false) : navigate('/provider/profile')}>← Back</Button>
            <div className={styles.rightActions}>
              <Button variant="outline" onClick={() => toast.success(documents.length ? 'Your uploaded documents are saved. Submit when you are ready.' : 'You can upload your documents when ready.')}>Save draft</Button>
              <Button loading={submitting} disabled={!canSubmit} onClick={submitVerification}>
                {showReverification ? 'Submit re-verification' : requiresUpdates ? 'Resubmit verification' : 'Submit for review'}
              </Button>
            </div>
          </div>
          {!requiredReady && <p className={styles.hint}>Upload the required identity and, where applicable, business registration documents before submitting.</p>}
          {requiredReady && !newestByTypeValid && <p className={styles.hint}>Replace your most recently uploaded expired documents before submitting.</p>}
          {requiresUpdates && !hasUpdatedUpload && <p className={styles.hint}>At least one document must be uploaded after the previous verification decision before resubmitting.</p>}
        </div>
      </ProviderPage>

      <UploadModal
        uploadType={uploadType}
        uploadFile={uploadFile}
        issueDate={issueDate}
        expiryDate={expiryDate}
        documentName={documentName}
        additionalCertificate={additionalCertificate}
        today={today}
        uploadError={uploadError}
        uploading={uploading}
        inputRef={fileInputRef}
        onClose={closeUploader}
        onUpload={handleUpload}
        onFileChange={chooseFile}
        onIssueDateChange={setIssueDate}
        onExpiryDateChange={setExpiryDate}
        onDocumentNameChange={setDocumentName}
      />
      <ProviderDocumentPreview
        document={previewDocument}
        previewAccess={previewAccess}
        loading={previewLoading}
        error={previewError}
        onClose={closePreview}
      />
      <Modal
        isOpen={Boolean(removeCandidate)}
        title="Remove verification document?"
        onClose={() => { if (!removing) setRemoveCandidate(null) }}
        closeOnBackdrop={!removing}
        showCloseButton={!removing}
        className={styles.removeConfirmModal}
      >
        <div className={styles.removeConfirmContent}>
          <p>
            This removes the unsubmitted document from your verification uploads.
            You can upload it again before submitting.
          </p>
          <div className={styles.removeConfirmActions}>
            <Button
              variant="outline"
              disabled={removing}
              onClick={() => setRemoveCandidate(null)}
            >
              Cancel
            </Button>
            <Button
              className={styles.removeConfirmDestructive}
              disabled={removing}
              loading={removing}
              onClick={removeDocument}
            >
              Remove document
            </Button>
          </div>
        </div>
      </Modal>
    </div>
  )
}
