import { useEffect, useState } from 'react'
import { Skeleton } from '../../../shared/components/feedback'
import { Icon } from '../../../shared/layouts/admin'
import { reasonText, SETTLEMENT_STATE } from '../config/adminDisputeConfig'
import { formatDateTime } from '../../disputes/utils/format'
import { getAdminDisputeChatHistory, isRequestCancelled } from '../services/adminDisputesService'
import { SettlementChip } from './AdminDisputeChips'
import styles from '../adminDisputes.module.css'

/** A titled card on the case page. */
export function Panel({ title, icon, aside, children, id }) {
  const titleId = id ?? `panel-${title.replace(/\s+/g, '-').toLowerCase()}`
  return (
    <section className={styles.panel} aria-labelledby={titleId}>
      <div className={styles.panelHeader}>
        <h2 id={titleId} className={styles.panelTitle}>
          {icon && <span className={styles.panelIcon} aria-hidden="true"><Icon name={icon} size={16} /></span>}
          {title}
        </h2>
        {aside}
      </div>
      {children}
    </section>
  )
}

function StepRow({ label, state }) {
  return (
    <div className={styles.stepRow}>
      <span>{label}</span>
      <SettlementChip state={state ?? 'PENDING'} />
    </div>
  )
}

/**
 * Read-only settlement progress for a final case: finance first, then the booking step; the overall state and its
 * reason in plain words. Shown only to admins.
 */
export function SettlementPanel({ settlement }) {
  if (!settlement) {
    return null
  }
  const overall = SETTLEMENT_STATE[settlement.state]
  const reason = reasonText(settlement.manualReviewReason) ?? reasonText(settlement.notAppliedReason)
  return (
    <Panel title="Settlement" icon="creditCard" aside={<SettlementChip state={settlement.state} />}>
      <p className={styles.muted}>{overall?.text}</p>
      {reason && <p className={styles.reason}>{reason}</p>}
      <div className={styles.steps}>
        <StepRow label="1. Finance (payout, refund, penalty)" state={settlement.financeState} />
        <StepRow label="2. Booking status" state={settlement.bookingState} />
      </div>
      <dl className={styles.facts}>
        <div><dt>Failed attempts</dt><dd>{settlement.attempts ?? 0}</dd></div>
        {settlement.lastAttemptAt && <div><dt>Last attempt</dt><dd>{formatDateTime(settlement.lastAttemptAt)}</dd></div>}
        {settlement.nextAttemptAt && <div><dt>Next retry</dt><dd>{formatDateTime(settlement.nextAttemptAt)}</dd></div>}
        {settlement.lastErrorCode && <div><dt>Last error</dt><dd><code>{settlement.lastErrorCode}</code></dd></div>}
      </dl>
    </Panel>
  )
}

/** Neat placeholder card for a part that is not connected yet (no fake data). */
export function PlaceholderPanel({ title, icon, text }) {
  return (
    <Panel title={title} icon={icon} aside={<span className={styles.soonTag}>Not connected</span>}>
      <div className={styles.placeholder}>
        <p>{text}</p>
      </div>
    </Panel>
  )
}

/** Read-only booking chat history panel for dispute mediation (WP06 Messaging). */
export function ChatHistoryPanel({ disputeId }) {
  const [state, setState] = useState({ loading: true, data: null, error: false })

  useEffect(() => {
    if (!disputeId || typeof getAdminDisputeChatHistory !== 'function') {
      setState({ loading: false, data: null, error: false })
      return undefined
    }
    const controller = new AbortController()
    setState({ loading: true, data: null, error: false })
    getAdminDisputeChatHistory(disputeId, { page: 0, size: 50 }, controller.signal)
      .then((data) => setState({ loading: false, data, error: false }))
      .catch((err) => {
        if (!isRequestCancelled(err)) {
          setState({ loading: false, data: null, error: true })
        }
      })
    return () => controller.abort()
  }, [disputeId])

  if (state.loading) {
    return (
      <Panel title="Chat history" icon="message">
        <div role="status" aria-label="Loading chat history" style={{ display: 'flex', flexDirection: 'column', gap: 10 }}>
          <Skeleton width="75%" height={14} />
          <Skeleton width="60%" height={14} />
          <Skeleton width="80%" height={14} />
        </div>
      </Panel>
    )
  }

  if (state.error || !state.data || state.data.available === false) {
    return (
      <PlaceholderPanel
        title="Chat history"
        icon="message"
        text={state.data?.reason || 'Chat history will appear when messaging is connected.'}
      />
    )
  }

  const messages = state.data.messages || []
  const total = state.data.totalElements ?? messages.length

  return (
    <Panel
      title="Chat history"
      icon="message"
      aside={<span className={styles.soonTag}>{total} {total === 1 ? 'message' : 'messages'}</span>}
    >
      {messages.length === 0 ? (
        <div className={styles.placeholder}>
          <p>No chat messages were recorded for this booking.</p>
        </div>
      ) : (
        <div
          style={{
            display: 'flex',
            flexDirection: 'column',
            gap: 10,
            maxHeight: 320,
            overflowY: 'auto',
            paddingRight: 4,
          }}
        >
          {messages.map((msg) => {
            const roleLabel =
              msg.senderRole === 'CUSTOMER'
                ? 'Customer'
                : msg.senderRole === 'PROVIDER'
                  ? 'Provider'
                  : 'User'
            const displaySender = msg.senderName ? `${msg.senderName} (${roleLabel})` : roleLabel
            const isHidden = msg.status === 'HIDDEN'
            return (
              <div
                key={msg.id}
                style={{
                  background: msg.flagged ? '#fef2f2' : '#f8fafc',
                  border: `1px solid ${msg.flagged ? '#fecaca' : '#e2e8f0'}`,
                  borderRadius: 8,
                  padding: '8px 10px',
                }}
              >
                <div
                  style={{
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'center',
                    gap: 8,
                    fontSize: '0.75rem',
                    color: '#64748b',
                    marginBottom: 4,
                  }}
                >
                  <strong style={{ color: '#0f172a' }}>{displaySender}</strong>
                  <span>{msg.createdAt ? formatDateTime(msg.createdAt) : ''}</span>
                </div>
                <p style={{ margin: 0, fontSize: '0.875rem', color: isHidden ? '#64748b' : '#1e293b', fontStyle: isHidden ? 'italic' : 'normal' }}>
                  {isHidden ? `[Hidden] ${msg.body || ''}` : msg.body}
                </p>
                {msg.flagged && (
                  <span style={{ display: 'inline-block', marginTop: 4, fontSize: '0.7rem', fontWeight: 600, color: '#dc2626' }}>
                    Flagged
                  </span>
                )}
              </div>
            )
          })}
        </div>
      )}
    </Panel>
  )
}
