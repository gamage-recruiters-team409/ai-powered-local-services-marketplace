import { useEffect, useMemo, useState } from 'react'
import { Link, useParams } from 'react-router-dom'

import { AdminPage } from '../../../../shared/layouts/admin/AdminPage'
import Badge from '../../../../shared/components/forms/Badge'
import Button from '../../../../shared/components/forms/Button'
import PageLoader from '../../../../shared/components/feedback/PageLoader'
import { useToast } from '../../../../shared/components/feedback/useToast'

import {
  ADMIN_ROLES,
  areaPath,
} from '../../../disputes-admin/config/adminAreas'
import { useAreaAccess } from '../../../disputes-admin/access/useAdminAccess'

import {
  approveAdminVerification,
  getAdminVerificationDetails,
  rejectAdminVerification,
  requestAdminVerificationResubmission,
  startAdminVerificationReview,
} from '../../services/adminVerificationApi'
import { getProviderCategories } from '../../services/providerProfileApi'

import {
  STATUS_LABELS,
  STATUS_VARIANTS,
  buildCategoryNameMap,
  formatCategoryNames,
  formatSubmittedDate,
} from '../utils/adminVerificationQueueUtils'

import {
  canDecideVerification,
  canStartVerificationReview,
  formatFileSize,
  getDocumentTypeLabel,
  getProviderTypeLabel,
  getVerificationLocation,
  sortVerificationDocuments,
} from '../utils/adminVerificationCaseUtils'

import VerificationDecisionDialog from '../components/VerificationDecisionDialog'
import VerificationDocumentPreview from '../components/VerificationDocumentPreview'

import styles from '../styles/adminVerificationCase.module.css'
import actionButtonStyles from '../styles/adminVerificationActionButtons.module.css'

const QUEUE_PATH = areaPath(
  ADMIN_ROLES.ADMIN,
  'provider-verification',
)

// Backend document dates are LocalDate strings (YYYY-MM-DD).
// Interpret them in UTC so the displayed calendar day does not shift.
function formatDocumentDate(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return '—'
  }

  const parsed = new Date(`${value}T00:00:00Z`)
  if (Number.isNaN(parsed.getTime())
    || parsed.toISOString().slice(0, 10) !== value) {
    return '—'
  }

  return new Intl.DateTimeFormat('en-GB', {
    day: 'numeric',
    month: 'short',
    year: 'numeric',
    timeZone: 'UTC',
  }).format(parsed)
}

export default function AdminVerificationCasePage() {
  const { providerId } = useParams()
  const toast = useToast()
  const { canEdit } = useAreaAccess()

  const [details, setDetails] = useState(null)
  const [categoryNames, setCategoryNames] = useState(new Map())
  const [loading, setLoading] = useState(true)
  const [error, setError] = useState('')
  const [refreshKey, setRefreshKey] = useState(0)

  const [previewDocument, setPreviewDocument] = useState(null)
  const [decision, setDecision] = useState(null)
  const [submitting, setSubmitting] = useState(false)

  useEffect(() => {
    if (!providerId) return undefined

    const controller = new AbortController()

    async function loadCase() {
      setLoading(true)
      setError('')
      setDetails(null)

      // Case details now contain the provider's email, categories and photo.
      // Do not query the entire review queue again for a single provider.
      const [detailsResult, categoriesResult] = await Promise.allSettled([
        getAdminVerificationDetails(providerId, {
          signal: controller.signal,
        }),
        getProviderCategories(),
      ])

      if (controller.signal.aborted) return

      if (detailsResult.status === 'rejected') {
        setError(
          detailsResult.reason?.message
          || 'Unable to load this verification case.',
        )
      } else if (!detailsResult.value?.providerId) {
        setError('The requested verification case is unavailable.')
      } else {
        setDetails(detailsResult.value)
      }

      if (categoriesResult.status === 'fulfilled') {
        setCategoryNames(
          buildCategoryNameMap(categoriesResult.value),
        )
      }

      setLoading(false)
    }

    loadCase()

    return () => controller.abort()
  }, [providerId, refreshKey])

  const documents = useMemo(
    () => sortVerificationDocuments(details?.documents),
    [details?.documents],
  )

  const startAllowed = canStartVerificationReview(
    details?.status,
    canEdit,
  )

  const decisionsAllowed = canDecideVerification(
    details?.status,
    canEdit,
  )

  const reload = () => {
    setRefreshKey((value) => value + 1)
  }

  const handleStartReview = async () => {
    if (!startAllowed || submitting) return

    setSubmitting(true)

    try {
      await startAdminVerificationReview(providerId)
      toast.success('Verification review started.')
      reload()
    } catch (requestError) {
      toast.error(
        requestError?.message || 'Unable to start the review.',
      )

      if (requestError?.status === 409) {
        reload()
      }
    } finally {
      setSubmitting(false)
    }
  }

  const handleDecision = async (reason) => {
    if (!decisionsAllowed || submitting || !decision) return

    setSubmitting(true)

    try {
      if (decision === 'APPROVE') {
        await approveAdminVerification(providerId)
      } else if (decision === 'REJECT') {
        await rejectAdminVerification(providerId, reason)
      } else if (decision === 'RESUBMISSION') {
        await requestAdminVerificationResubmission(
          providerId,
          reason,
        )
      }

      toast.success('Verification decision saved successfully.')
      setDecision(null)
      reload()
    } catch (requestError) {
      toast.error(
        requestError?.message || 'Unable to save the verification decision.',
      )

      if (requestError?.status === 409) {
        setDecision(null)
        reload()
      }
    } finally {
      setSubmitting(false)
    }
  }

  const providerName = details?.displayName || 'Provider'
  const currentStatus = details?.status

  const categories = formatCategoryNames(
    details?.categoryIds,
    categoryNames,
  )

  return (
    <>
      <AdminPage
        title="Verification case"
        subtitle="Review the provider profile and submitted verification documents."
        breadcrumbs={[
          'Admin',
          {
            label: 'Provider Verification',
            to: QUEUE_PATH,
          },
          providerName,
        ]}
        actions={
          details && (
            <Badge
              variant={STATUS_VARIANTS[currentStatus] || 'neutral'}
            >
              {STATUS_LABELS[currentStatus] || currentStatus}
            </Badge>
          )
        }
        plain
      >
        <div className={styles.pageContent}>
          <Link to={QUEUE_PATH} className={styles.backLink}>
            ← Back to verification queue
          </Link>

          {loading && (
            <PageLoader label="Loading verification case..." />
          )}

          {!loading && error && (
            <div className={styles.errorCard} role="alert">
              <p>{error}</p>
              <Button variant="secondary" onClick={reload}>
                Try again
              </Button>
            </div>
          )}

          {!loading && details && (
            <>
              <section className={styles.card}>
                <h2>Provider summary</h2>

                <div className={styles.summaryGrid}>
                  <div className={styles.providerIdentity}>
                    <div className={styles.avatar} aria-hidden="true">
                      {providerName
                        .split(/\s+/)
                        .slice(0, 2)
                        .map((part) => part[0] || '')
                        .join('')
                        .toUpperCase()}
                      {typeof details.profileImageUrl === 'string'
                        && details.profileImageUrl.startsWith('https://') && (
                          <img
                            className={styles.avatarImage}
                            src={details.profileImageUrl}
                            alt=""
                            referrerPolicy="no-referrer"
                            onError={(event) => {
                              // Keep the existing initials as an image fallback.
                              event.currentTarget.hidden = true
                            }}
                          />
                      )}
                    </div>

                    <div>
                      <strong>{providerName}</strong>
                      <span>
                        {details.email || 'Email unavailable'}
                      </span>
                    </div>
                  </div>

                  <div>
                    <span>Provider type</span>
                    <strong>
                      {getProviderTypeLabel(details.providerType)}
                    </strong>
                  </div>

                  <div>
                    <span>Submitted date</span>
                    <strong>
                      {formatSubmittedDate(details.submittedAt)}
                    </strong>
                  </div>

                  <div>
                    <span>Verification status</span>
                    <Badge
                      variant={STATUS_VARIANTS[currentStatus] || 'neutral'}
                      size="small"
                    >
                      {STATUS_LABELS[currentStatus] || currentStatus}
                    </Badge>
                  </div>
                </div>
              </section>

              <div className={styles.contentGrid}>
                <section className={styles.card}>
                  <h2>Provider profile</h2>

                  <dl className={styles.profileDetails}>
                    <div>
                      <dt>Display name</dt>
                      <dd>{providerName}</dd>
                    </div>

                    <div>
                      <dt>Provider type</dt>
                      <dd>
                        {getProviderTypeLabel(details.providerType)}
                      </dd>
                    </div>

                    <div>
                      <dt>Bio</dt>
                      <dd>{details.bio || '—'}</dd>
                    </div>

                    <div>
                      <dt>Experience</dt>
                      <dd>
                        {details.experienceYears == null
                          ? '—'
                          : `${details.experienceYears} years`}
                      </dd>
                    </div>

                    <div>
                      <dt>Service categories</dt>
                      <dd>{categories}</dd>
                    </div>

                    <div>
                      <dt>Location</dt>
                      <dd>{getVerificationLocation(details)}</dd>
                    </div>
                  </dl>
                </section>

                <section className={styles.card}>
                  <h2>Verification documents</h2>

                  <div className={styles.privateNotice}>
                    Verification documents are private and available
                    only to authorized Admin reviewers.
                  </div>

                  {documents.length === 0 ? (
                    <div className={styles.emptyDocuments}>
                      No verification documents are available.
                    </div>
                  ) : (
                    <div className={styles.documentList}>
                      {documents.map((document) => (
                        <div
                          key={document.id}
                          className={styles.documentRow}
                        >
                          <div className={styles.documentInformation}>
                            <strong>
                              {getDocumentTypeLabel(
                                document.documentType,
                              )}
                            </strong>
                            <span>
                              {document.originalFileName || 'Unnamed document'}
                            </span>
                            <small>
                              {formatFileSize(document.bytes)}
                              {' · '}
                              {document.status || 'Status unavailable'}
                            </small>
                            <div className={styles.documentDates}>
                              <small>
                                Issue date: {formatDocumentDate(document.issueDate)}
                              </small>
                              <small>
                                Expiry date: {formatDocumentDate(document.expiryDate)}
                              </small>
                            </div>
                          </div>

                          <Button
                            variant="secondary"
                            size="small"
                            onClick={() => setPreviewDocument(document)}
                          >
                            View document
                          </Button>
                        </div>
                      ))}
                    </div>
                  )}
                </section>
              </div>

              {details.decisionReason && (
                <section className={styles.reasonNotice}>
                  <strong>Previous verification decision</strong>
                  <p>{details.decisionReason}</p>
                </section>
              )}

              <section className={styles.card}>
                <div className={styles.actionRow}>
                  <div>
                    <h2>Verification decision</h2>
                    <p>
                      Choose an action after reviewing the provider
                      profile and required documents.
                    </p>
                  </div>

                  <div className={styles.actionButtons}>
                    {startAllowed && (
                      <Button
                        loading={submitting}
                        onClick={handleStartReview}
                      >
                        Start review
                      </Button>
                    )}

                    {decisionsAllowed && (
                      <>
                        <Button
                          variant="secondary"
                          className={styles.rejectOutline}
                          disabled={submitting}
                          onClick={() => setDecision('REJECT')}
                        >
                          Reject
                        </Button>

                        <Button
                          variant="secondary"
                          className={actionButtonStyles.outlineTeal}
                          disabled={submitting}
                          onClick={() => setDecision('RESUBMISSION')}
                        >
                          Request resubmission
                        </Button>

                        <Button
                          disabled={submitting}
                          onClick={() => setDecision('APPROVE')}
                        >
                          Approve
                        </Button>
                      </>
                    )}
                  </div>
                </div>

                {!canEdit && (
                  <p className={styles.readOnlyMessage}>
                    You have read-only access to provider verification.
                  </p>
                )}

                {canEdit && !startAllowed && !decisionsAllowed && (
                  <p className={styles.readOnlyMessage}>
                    This verification is not currently available for
                    further Admin decisions.
                    {currentStatus === 'RESUBMISSION_REQUESTED'
                      ? ' Await an updated submission from the provider.'
                      : currentStatus === 'APPROVED'
                        ? ' This provider is verified. No further Admin decisions are available.'
                        : ''}
                  </p>
                )}
              </section>
            </>
          )}
        </div>
      </AdminPage>

      {previewDocument && (
        <VerificationDocumentPreview
          key={previewDocument.id}
          document={previewDocument}
          providerId={providerId}
          onClose={() => setPreviewDocument(null)}
        />
      )}

      {decision && details && (
        <VerificationDecisionDialog
          key={decision}
          action={decision}
          providerName={providerName}
          currentStatus={currentStatus}
          busy={submitting}
          onClose={() => {
            if (!submitting) setDecision(null)
          }}
          onConfirm={handleDecision}
        />
      )}
    </>
  )
}
