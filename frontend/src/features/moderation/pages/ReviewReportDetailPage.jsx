import { useCallback, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'

import { PageError, PageLoader, useToast } from '../../../shared/components/feedback'
import { Button, Textarea } from '../../../shared/components/forms'
import { AdminPage, Icon } from '../../../shared/layouts/admin'
import { useAreaAccess } from '../../disputes-admin/access/useAdminAccess'
import { areaPath } from '../../disputes-admin/config/adminAreas'
import { AiScoreRing } from '../components/Charts'
import { Chip, ContentTypeCell, StatusChip } from '../components/Chips'
import { FlaggedExcerpt } from '../components/FlaggedExcerpt'
import { HideContentModal } from '../components/HideContentModal'
import { RejectReportModal } from '../components/RejectReportModal'
import { ADVISORY_NOTE, NOTE_PRESETS } from '../config/moderationConfig'
import { decideCase, getCase, isRequestCancelled } from '../services/moderationService'
import { parseApiError } from '../utils/errors'
import { formatDateTime, formatLag, formatPercent, shortId } from '../utils/format'
import styles from '../moderation.module.css'

export default function ReviewReportDetailPage() {
  const { id } = useParams()
  const { isViewOnly, area } = useAreaAccess() ?? {}
  const canEdit = !isViewOnly
  const toast = useToast()
  const listPath = areaPath(area ?? 'MODERATOR', 'moderation/reported-content')

  const [reloadKey, setReloadKey] = useState(0)
  const activeKey = `${id}:${reloadKey}`
  const [state, setState] = useState({ key: null, data: null, error: null })
  const [prevId, setPrevId] = useState(id)
  const [note, setNote] = useState('')
  const [modal, setModal] = useState(null) // 'HIDE' | 'REJECT' | null
  const requestSeqRef = useRef(0)

  if (prevId !== id) {
    setPrevId(id)
    setNote('')
    setModal(null)
  }

  const loading = state.key !== activeKey
  const refresh = useCallback(() => setReloadKey((k) => k + 1), [])

  useEffect(() => {
    const requestId = ++requestSeqRef.current
    const key = activeKey
    const controller = new AbortController()
    getCase(id, controller.signal)
      .then((data) => {
        if (requestId === requestSeqRef.current) {
          setState({ key, data, error: null })
        }
      })
      .catch((error) => {
        if (!isRequestCancelled(error) && requestId === requestSeqRef.current) {
          setState({ key, data: null, error: parseApiError(error) })
        }
      })
    return () => controller.abort()
  }, [id, activeKey])

  const data = loading ? null : state.data
  const ai = data?.aiAssistance
  const content = data?.content
  const isPending = data?.status === 'PENDING'

  const submitDecision = async ({ action, reason, note: modalNote }) => {
    const updated = await decideCase(id, { action, reason, note: modalNote })
    setModal(null)
    setState((prev) => ({ ...prev, data: updated }))
    toast.success(action === 'HIDE' ? 'Content hidden and the case closed.' : 'Report rejected; the content stays visible.')
    refresh()
  }

  if (loading) {
    return (
      <AdminPage title="Report" breadcrumbs={[{ label: 'Reported content', to: listPath }]} plain>
        <PageLoader label="Loading report…" />
      </AdminPage>
    )
  }

  if (state.error) {
    return (
      <AdminPage title="Report" breadcrumbs={[{ label: 'Reported content', to: listPath }]} plain>
        <section className={styles.card}>
          <PageError
            statusCode={state.error.status}
            title="Report could not be loaded"
            message={state.error.message}
            onRetry={refresh}
          />
        </section>
      </AdminPage>
    )
  }

  return (
    <AdminPage
      title={
        <span className={styles.detailTitle}>
          Report {shortId(data.id)} <StatusChip status={data.status} />
        </span>
      }
      subtitle={`Submitted ${formatDateTime(data.createdAt)} · Flagged by ${data.flagSource ?? 'USER_REPORT'}`}
      breadcrumbs={[{ label: 'Reported content', to: listPath }]}
      plain
    >
      <div className={styles.detailGrid}>
        <div className={styles.detailMain}>
          <section className={styles.card} aria-labelledby="rc-title">
            <div className={styles.cardHead}>
              <h2 id="rc-title" className={styles.cardTitle}>
                <Icon name="fileText" size={16} /> Reported content
              </h2>
              <ContentTypeCell type={data.contentType} />
            </div>
            {content?.available ? (
              <>
                <FlaggedExcerpt text={content.excerpt} />
                <dl className={styles.metaRow}>
                  <div>
                    <dt>Author</dt>
                    <dd title={content.authorId}>{shortId(content.authorId)}</dd>
                  </div>
                  <div>
                    <dt>Content status</dt>
                    <dd>{content.status ?? '—'}</dd>
                  </div>
                  <div>
                    <dt>Reference</dt>
                    <dd title={data.contentRef}>{shortId(data.contentRef)}</dd>
                  </div>
                </dl>
              </>
            ) : (
              <p className={styles.excerptUnavailable}>
                The reported content is not available from its owning module. You can still record a decision; a Hide
                will be attempted through the owning module.
              </p>
            )}
          </section>

          <section className={styles.card} aria-labelledby="rd-title">
            <div className={styles.cardHead}>
              <h2 id="rd-title" className={styles.cardTitle}>
                <Icon name="flag" size={16} /> Report details
              </h2>
            </div>
            <dl className={styles.detailDl}>
              <div>
                <dt>Reported by</dt>
                <dd title={data.reporterId}>{shortId(data.reporterId)}</dd>
              </div>
              <div>
                <dt>Category / reason</dt>
                <dd>
                  <Chip variant="danger" plain>
                    {data.reason ?? 'Unspecified'}
                  </Chip>
                </dd>
              </div>
              <div className={styles.dlWide}>
                <dt>Reporter note</dt>
                <dd>{data.reporterNote || '— No additional note provided.'}</dd>
              </div>
              <div>
                <dt>Reported date &amp; lag</dt>
                <dd>
                  {formatDateTime(data.createdAt)}
                  {formatLag(content?.createdAt, data.createdAt) && (
                    <span className={styles.subtle}> · {formatLag(content.createdAt, data.createdAt)}</span>
                  )}
                </dd>
              </div>
              <div>
                <dt>Previous infractions</dt>
                <dd>
                  {data.previousInfractions > 0
                    ? `${data.previousInfractions} upheld previously`
                    : 'None (first upheld incident for this user)'}
                </dd>
              </div>
            </dl>
          </section>
        </div>

        <aside className={styles.detailSide}>
          <section className={styles.card} aria-labelledby="ai-title">
            <div className={styles.cardHead}>
              <h2 id="ai-title" className={styles.cardTitle}>
                <Icon name="alertCircle" size={16} /> AI assistance
              </h2>
            </div>
            {ai?.available ? (
              <>
                <AiScoreRing score={ai.score} highRisk={ai.highRisk} />
                {ai.highRisk && (
                  <p className={styles.highRisk}>
                    <Icon name="alertCircle" size={14} /> High Risk Flagged
                  </p>
                )}
                <div className={styles.intentRow}>
                  <span>Intent: {ai.intentLabel ?? '—'}</span>
                  <span className={styles.intentPct}>{formatPercent(ai.intentConfidence)}</span>
                </div>
                <div className={styles.intentTrack}>
                  <div
                    className={styles.intentFill}
                    style={{ width: `${Math.round((Number(ai.intentConfidence) || 0) * 100)}%` }}
                  />
                </div>
                <div className={styles.regexRow}>
                  <span>Regex: Contact data extraction</span>
                  <span className={ai.regexMatched ? styles.regexMatched : styles.subtle}>
                    {ai.regexMatched ? 'Matched' : 'Not matched'}
                  </span>
                </div>
                {ai.matchedPatterns?.length > 0 && (
                  <p className={styles.patterns}>Signals: {ai.matchedPatterns.join(', ')}</p>
                )}
                <p className={styles.advisoryBox}>
                  <Icon name="clock" size={14} /> {ai.advisoryNote || ADVISORY_NOTE}
                </p>
              </>
            ) : (
              <p className={styles.excerptUnavailable}>
                No AI score is attached to this report (scoring was disabled, unavailable, or not applicable). A moderator
                decides on the evidence.
              </p>
            )}
          </section>

          <section className={styles.card} aria-labelledby="act-title">
            <div className={styles.cardHead}>
              <h2 id="act-title" className={styles.cardTitle}>
                <Icon name="wrench" size={16} /> Action
              </h2>
            </div>
            {!isPending ? (
              <div className={styles.decided}>
                <StatusChip status={data.status} />
                <p className={styles.subtle}>
                  Decided by {shortId(data.decisionBy)} on {formatDateTime(data.decisionAt)}.
                </p>
                {data.decisionNote && <p className={styles.decisionNote}>“{data.decisionNote}”</p>}
              </div>
            ) : canEdit ? (
              <>
                <Textarea
                  label="Administrative note"
                  rows={3}
                  value={note}
                  maxLength={500}
                  placeholder="Enter reason for decision, policy section reference, or communication note…"
                  onChange={(event) => setNote(event.target.value)}
                  required
                />
                <div className={styles.presets}>
                  <span className={styles.presetsLabel}>Presets:</span>
                  {NOTE_PRESETS.map((p) => (
                    <button key={p.key} type="button" className={styles.presetChip} onClick={() => setNote(p.text)}>
                      {p.label}
                    </button>
                  ))}
                </div>
                <div className={styles.actionButtons}>
                  <Button className={styles.dangerBtn} onClick={() => setModal('HIDE')} icon={<Icon name="eye" size={15} />}>
                    Hide content
                  </Button>
                  <Button variant="outline" onClick={() => setModal('REJECT')}>
                    Reject report
                  </Button>
                </div>
              </>
            ) : (
              <p className={styles.subtle}>
                You have read-only access to this area. Only a Moderator can hide content or reject a report.
              </p>
            )}
          </section>
        </aside>
      </div>

      <p className={styles.backLink}>
        <Link to={listPath}>← Back to reported content</Link>
      </p>

      {modal === 'HIDE' && (
        <HideContentModal
          isOpen
          onClose={() => setModal(null)}
          excerpt={content?.available ? content.excerpt : null}
          initialNote={note}
          onSubmit={submitDecision}
        />
      )}
      {modal === 'REJECT' && (
        <RejectReportModal isOpen onClose={() => setModal(null)} initialNote={note} onSubmit={submitDecision} />
      )}
    </AdminPage>
  )
}
