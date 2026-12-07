import { useCallback, useEffect, useState } from 'react'
import { Link, useLocation, useNavigate, useParams } from 'react-router-dom'

import { Badge, Button } from '../../../../shared/components/forms'
import { PageError, useToast } from '../../../../shared/components/feedback'
import { AdminPage } from '../../../../shared/layouts/admin'
import { useAreaAccess } from '../../../disputes-admin/access/useAdminAccess'

import CompletionIcon from '../../components/CompletionIcons'
import ModerationDecisionDialog from '../../components/admin/ModerationDecisionDialog'
import { StarRatingDisplay } from '../../components/StarRating'
import { moderationApi } from '../../api'
import { formatDateTime } from '../../utils/completionUtils'
import {
  actionLabel,
  aiCategoryText,
  availableActions,
  flagLabel,
  formatScore,
  highlightSegments,
  isConflict,
  isReplyHeld,
  MODERATION_CHANGED_EVENT,
  moderationErrorMessage,
  publishReasonLabel,
  removalReasonLabel,
  reportReasonCounts,
  reportReasonLabel,
  riskLevel,
  sourceLabel,
  sourceVariant,
} from '../../utils/moderationUtils'
import { reviewStatusBadge } from '../../utils/reviewUtils'

const UNDO_TOAST_MS = 10000

const RULE_CHECK_TEXT = {
  CONTACT_DETAILS: 'phone number or e-mail address found in the review text.',
  LINK: 'web link or domain name found in the review text.',
  BLOCKED_WORDS: 'blocked word or phrase found in the review text.',
  AI_SCORE: 'the AI-004 risk score reached the hold threshold.',
}

/** Toast after a decision; the message names the provider whose page changed. */
function decisionToast(kind, providerName) {
  const page = providerName ? `${providerName}’s page` : 'the provider page'
  switch (kind) {
    case 'REMOVE':
      return { variant: 'error', title: 'Review removed', message: `It is no longer visible on ${page}. The customer and the provider have been notified.` }
    case 'KEEP':
      return { variant: 'success', title: 'Review kept', message: `It stays visible on ${page}. The user reports were closed.` }
    case 'APPROVE_REPLY':
      return { variant: 'success', title: 'Reply approved', message: `The provider’s reply is now visible on ${page}. The customer has been notified.` }
    case 'HIDE_REPLY':
      return { variant: 'error', title: 'Reply hidden', message: `The provider’s reply is not shown on ${page}. The review stays as it is.` }
    case 'RESTORE':
      return { variant: 'success', title: 'Review restored', message: `It is visible again on ${page}. The customer and the provider have been notified.` }
    default:
      return { variant: 'success', title: 'Review published', message: `It is now visible on ${page}. The customer has been notified.` }
  }
}

function HighlightedText({ text }) {
  return (
    <p className="rm-quote">
      “{highlightSegments(text).map((segment, index) =>
        segment.hit ? <mark key={index}>{segment.text}</mark> : <span key={index}>{segment.text}</span>,
      )}”
    </p>
  )
}

function AiAssistCard({ review }) {
  const score = review.aiRiskScore
  const level = riskLevel(score)
  return (
    <section className="rm-card rm-ai" aria-labelledby="rm-ai-title">
      <div className="rm-card-head">
        <h2 id="rm-ai-title" className="rm-ai-title">
          <span className="rm-ai-icon"><CompletionIcon name="sparkles" size={18} /></span>
          AI assist
        </h2>
        <span className="rm-ai-chip">AI suggestion – advisory</span>
      </div>
      {score == null ? (
        <p className="rm-muted">This review has no AI score (the AI check was not available when it was posted).</p>
      ) : (
        <>
          <div className="rm-ai-score">
            <span className="rm-muted">Risk score</span>
            <strong className={`rm-score rm-score--${level}`}>{formatScore(score)}</strong>
          </div>
          <div
            className="rm-meter"
            role="meter"
            aria-label="AI risk score"
            aria-valuemin={0}
            aria-valuemax={1}
            aria-valuenow={score}
          >
            <span className={`rm-meter-bar rm-meter-bar--${level}`} style={{ width: `${Math.round(score * 100)}%` }} />
          </div>
          <p className="rm-ai-text">
            {aiCategoryText(review.aiRiskCategory)} The final decision is made by the moderator (BR-016).
          </p>
        </>
      )}
    </section>
  )
}

/**
 * S15 – Reviews_Admin_ModerationDetail. Review, user reports, context, AI assist and history, with the decisions
 * the backend accepts for its status (publish / keep, remove, restore). Decisions (S16) send the
 * moderationRevision that was loaded; when another moderator decided first the backend answers 409 and the review
 * is reloaded. After a decision the toast offers "Undo" for a few seconds.
 * Super Admin (view only) sees no decision buttons.
 */
export default function ModerationDetailPage({ api = moderationApi }) {
  const { reviewId } = useParams()
  const navigate = useNavigate()
  const location = useLocation()
  const toast = useToast()
  const { canEdit } = useAreaAccess()
  const [state, setState] = useState({ loading: true, error: null, detail: null })
  const [dialog, setDialog] = useState({ kind: null, loading: false, error: null })
  const [notice, setNotice] = useState(null)
  const queueSearch = location.state?.queueSearch ?? ''
  const backTo = { pathname: '..', search: queueSearch }

  const load = useCallback(async () => {
    setState((prev) => ({ ...prev, loading: true, error: null }))
    try {
      const detail = await api.getReview(reviewId)
      setState({ loading: false, error: null, detail })
    } catch (error) {
      setState({ loading: false, error: moderationErrorMessage(error), detail: null })
    }
  }, [api, reviewId])

  useEffect(() => {
    load()
  }, [load])

  const undo = async (decided) => {
    try {
      await api.undoDecision(reviewId, { revision: decided.moderationRevision })
      toast.success('The review is back in its earlier state.', { title: 'Decision undone' })
    } catch (error) {
      toast.error(moderationErrorMessage(error), { title: 'Could not undo' })
    }
    window.dispatchEvent(new Event(MODERATION_CHANGED_EVENT))
  }

  const decide = async ({ reasonCode, note }) => {
    const { kind } = dialog
    const revision = state.detail.review.moderationRevision
    setDialog((prev) => ({ ...prev, loading: true, error: null }))
    try {
      let decided
      if (kind === 'REMOVE') {
        decided = await api.removeReview(reviewId, { reasonCode, note, revision })
      } else if (kind === 'APPROVE_REPLY') {
        await api.approveReply(reviewId, { note, revision })
      } else if (kind === 'HIDE_REPLY') {
        await api.hideReply(reviewId, { reasonCode, note, revision })
      } else if (kind === 'RESTORE') {
        decided = await api.restoreReview(reviewId, { note, revision })
      } else {
        decided = await api.publishReview(reviewId, { reasonCode, note, revision })
      }
      setDialog({ kind: null, loading: false, error: null })
      const { variant, title, message } = decisionToast(kind, state.detail.review.providerName)
      toast.show(variant, message, {
        title,
        duration: UNDO_TOAST_MS,
        // Reply decisions have no undo (decided stays empty for them)
        action: decided ? { label: 'Undo', onClick: () => undo(decided) } : undefined,
      })
      window.dispatchEvent(new Event(MODERATION_CHANGED_EVENT))
      navigate(backTo, { relative: 'path' })
    } catch (error) {
      if (isConflict(error)) {
        setDialog({ kind: null, loading: false, error: null })
        setNotice(moderationErrorMessage(error))
        load()
      } else {
        setDialog((prev) => ({ ...prev, loading: false, error: moderationErrorMessage(error) }))
      }
    }
  }

  const breadcrumbs = ['Moderation', { label: 'Review moderation', to: '..' }, 'Review details']

  if (state.loading && !state.detail) {
    return (
      <AdminPage title="Review details" breadcrumbs={breadcrumbs}>
        <p className="rm-muted" role="status">Loading the review…</p>
      </AdminPage>
    )
  }
  if (state.error) {
    return (
      <AdminPage title="Review details" breadcrumbs={breadcrumbs}>
        <PageError title="Could not load this review" message={state.error} onRetry={load} />
        <Link to={backTo} relative="path" className="rm-back">‹ Back to queue</Link>
      </AdminPage>
    )
  }

  const { review, openReports = [], history = [] } = state.detail
  const badge = reviewStatusBadge(review.status)
  const actions = availableActions(review)
  const showActions = canEdit && (actions.publish || actions.remove || actions.restore)
  const openDialog = (kind) => setDialog({ kind, loading: false, error: null })
  const reasonCounts = reportReasonCounts(openReports)

  return (
    <AdminPage
      title={
        <span className="rm-title">
          Review details <Badge variant={badge.variant} size="small">{badge.label}</Badge>
        </span>
      }
      breadcrumbs={breadcrumbs}
      plain
      actions={
        showActions ? (
          <>
            {actions.remove && (
              <Button variant="destructive" onClick={() => openDialog('REMOVE')}>
                <CompletionIcon name="trash" size={18} /> Remove
              </Button>
            )}
            {actions.publish && (
              <Button variant="primary" onClick={() => openDialog(actions.publish)}>
                {actions.publish === 'KEEP' ? 'Keep review' : 'Publish'}
              </Button>
            )}
            {actions.restore && (
              <Button variant="primary" onClick={() => openDialog('RESTORE')}>
                <CompletionIcon name="restore" size={18} /> Restore
              </Button>
            )}
          </>
        ) : null
      }
    >
      <p className="rm-backline">
        <Link to={backTo} relative="path" className="rm-back">‹ Back to queue</Link>
        <span className="rm-muted"> · Opened from Review moderation</span>
      </p>

      {notice && (
        <p className="sc-callout sc-callout--warning" role="alert">
          <CompletionIcon name="alert" />
          <span>{notice}</span>
        </p>
      )}

      <div className="rm-grid">
        <div className="rm-main">
          <section className="rm-card" aria-labelledby="rm-review-title">
            <h2 id="rm-review-title">Review</h2>
            <div className="rm-author">
              <span className="rm-avatar" aria-hidden="true">{(review.customerName ?? 'C').charAt(0).toUpperCase()}</span>
              <div>
                <strong>{review.customerName ?? 'Customer'}</strong>
                <div className="rm-muted">{formatDateTime(review.createdAt)}{review.edited ? ' · edited' : ''}</div>
              </div>
            </div>
            <StarRatingDisplay value={review.rating} />
            {review.comment ? <HighlightedText text={review.comment} /> : <p className="rm-muted"><em>No comment</em></p>}
            {review.moderationFlags?.length > 0 && (
              <ul className="rm-checks" aria-label="Automatic check results">
                {review.moderationFlags.map((flag) => (
                  <li key={flag} className="rm-check">
                    <CompletionIcon name={flag === 'CONTACT_DETAILS' ? 'phone' : flag === 'AI_SCORE' ? 'sparkles' : 'alert'} size={18} />
                    <span>
                      <strong>{flag === 'AI_SCORE' ? 'AI check' : 'Rule check'}:</strong>{' '}
                      {RULE_CHECK_TEXT[flag] ?? `${flagLabel(flag)}.`}
                    </span>
                  </li>
                ))}
              </ul>
            )}
            {review.removalReason && <p className="rm-muted">Removed: {review.removalReason}</p>}
            {review.providerReply?.text && (
              <div className={isReplyHeld(review) ? 'rm-reply rm-reply--held' : 'rm-reply'}>
                <p className="rm-reply-head">
                  <strong>Provider reply</strong>
                  {isReplyHeld(review) && <Badge variant="warning" size="small">Awaiting moderation</Badge>}
                </p>
                {isReplyHeld(review)
                  ? <HighlightedText text={review.providerReply.text} />
                  : <p className="rm-text">{review.providerReply.text}</p>}
                {isReplyHeld(review) && (
                  <>
                    <ul className="rm-checks" aria-label="Automatic check results for the reply">
                      {(review.providerReply.flags ?? []).map((flag) => (
                        <li key={flag} className="rm-check">
                          <CompletionIcon name={flag === 'CONTACT_DETAILS' ? 'phone' : flag === 'AI_SCORE' ? 'sparkles' : 'alert'} size={18} />
                          <span>
                            <strong>{flag === 'AI_SCORE' ? 'AI check' : 'Rule check'}:</strong>{' '}
                            {(RULE_CHECK_TEXT[flag] ?? `${flagLabel(flag)}.`).replace('review text', 'reply')}
                          </span>
                        </li>
                      ))}
                    </ul>
                    <p className="rm-muted">Customers do not see this reply until a moderator approves it.</p>
                    {canEdit && (
                      <div className="rm-reply-actions">
                        <Button variant="destructive" size="small" onClick={() => openDialog('HIDE_REPLY')}>Hide reply</Button>
                        <Button variant="primary" size="small" onClick={() => openDialog('APPROVE_REPLY')}>Approve reply</Button>
                      </div>
                    )}
                  </>
                )}
              </div>
            )}
          </section>

          <section className="rm-card" aria-labelledby="rm-reports-title">
            <h2 id="rm-reports-title">User reports</h2>
            {openReports.length === 0 ? (
              <p className="rm-muted">No open reports.</p>
            ) : (
              <>
                <p className="rm-report-summary">
                  <Badge variant="error" size="small">{openReports.length} {openReports.length === 1 ? 'report' : 'reports'}</Badge>
                  <span className="rm-muted">
                    {reasonCounts.map((entry) => `“${entry.label}” (${entry.count})`).join(' · ')}
                  </span>
                </p>
                <ul className="rm-list">
                  {openReports.map((report) => (
                    <li key={report.id}>
                      <Badge variant="neutral" size="small">{reportReasonLabel(report.reason)}</Badge>{' '}
                      <span className="rm-muted">by a {report.reporterRole === 'PROVIDER' ? 'provider' : 'customer'} · {formatDateTime(report.createdAt)}</span>
                      {report.details && <p className="rm-text">{report.details}</p>}
                    </li>
                  ))}
                </ul>
              </>
            )}
          </section>

          <section className="rm-card" aria-labelledby="rm-history-title">
            <h2 id="rm-history-title">History</h2>
            {history.length === 0 ? (
              <p className="rm-muted">No decisions yet.</p>
            ) : (
              <ol className="rm-list">
                {history.map((entry, index) => (
                  <li key={`${entry.action}-${entry.at}-${index}`}>
                    <strong>{actionLabel(entry.action)}</strong>
                    {entry.undoneAction && <span> ({actionLabel(entry.undoneAction).toLowerCase()})</span>}
                    <span className="rm-muted"> · {formatDateTime(entry.at)}</span>
                    {entry.reasonCode && <p className="rm-text">Reason: {removalReasonLabel(entry.reasonCode)}</p>}
                    {entry.publishReason && <p className="rm-text">Reason: {publishReasonLabel(entry.publishReason)}</p>}
                    {entry.note && <p className="rm-text">Note: {entry.note}</p>}
                  </li>
                ))}
              </ol>
            )}
          </section>
        </div>

        <aside className="rm-side">
          <section className="rm-card" aria-labelledby="rm-context-title">
            <h2 id="rm-context-title">Context</h2>
            <dl className="rm-dl">
              <dt>Booking</dt><dd>{review.bookingId}</dd>
              <dt>Provider</dt><dd>{review.providerName ?? review.providerId}</dd>
              <dt>Customer</dt><dd>{review.customerName ?? review.customerId}</dd>
              <dt>Submitted</dt><dd>{formatDateTime(review.createdAt)}</dd>
              <dt>Source</dt>
              <dd><Badge variant={sourceVariant(review.source)} size="small">{sourceLabel(review.source)}</Badge></dd>
            </dl>
          </section>

          <AiAssistCard review={review} />

          {!canEdit && <p className="rm-muted">View only: decisions are made by moderators.</p>}
        </aside>
      </div>

      {dialog.kind && (
        <ModerationDecisionDialog
          key={dialog.kind}
          kind={dialog.kind}
          isOpen
          loading={dialog.loading}
          error={dialog.error}
          onClose={() => setDialog({ kind: null, loading: false, error: null })}
          onSubmit={decide}
        />
      )}
    </AdminPage>
  )
}
