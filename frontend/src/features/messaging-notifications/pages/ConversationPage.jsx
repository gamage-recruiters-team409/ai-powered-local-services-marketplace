import { useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';

import { useAuth } from '../../auth';
import { ConfirmDialog, Spinner, useToast } from '../../../shared/components/feedback';
import { CustomerPage } from '../../../shared/layouts/customer/CustomerPage';
import { useUnreadCounts } from '../hooks/useUnreadCounts';
import { useConversationMessages } from '../hooks/useConversationMessages';
import { reportMessage } from '../services/messagingApi';
import { listNotifications, markNotificationRead } from '../services/notificationsApi';
import { formatBookingReference } from '../utils/formatBookingReference';
import { formatRelativeTime } from '../utils/formatRelativeTime';
import styles from './ConversationPage.module.css';

const NOTIFICATION_PAGE_SIZE = 50;
const MAX_NOTIFICATION_PAGES = 10;
const SWEEP_DELAY_MS = 1500;
const MAX_SWEEP_RETRIES = 3;

function fullDate(isoString) {
  return isoString && !Number.isNaN(Date.parse(isoString)) ? new Date(isoString).toLocaleString() : '';
}

function ConversationPageContent({ bookingId }) {
  const { user } = useAuth();
  const toast = useToast();
  const { refresh } = useUnreadCounts();
  const { messages, status, error, hasOlder, loadOlder, send, sending, retry, newMessagesWaiting, clearNewMessagesWaiting } = useConversationMessages(bookingId);
  const conversationId = messages[0]?.conversationId;
  const latestIncomingId = [...messages].reverse().find((message) => message.senderId !== user?.id)?.id || null;
  const [body, setBody] = useState('');
  const [reportTargetId, setReportTargetId] = useState(null);
  const [reporting, setReporting] = useState(false);
  const listRef = useRef(null);
  const inputRef = useRef(null);
  const mountedRef = useRef(false);
  const reportInFlightRef = useRef(false);
  const notificationSweepFirstRunRef = useRef(false);
  const notificationSweepIncomingIdRef = useRef(null);
  const notificationSweepInFlightRef = useRef(false);
  const notificationSweepRetryRef = useRef({ incomingId: null, count: 0 });
  const notificationSweepPendingRef = useRef(false);
  const initialScrollRef = useRef(true);

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    notificationSweepFirstRunRef.current = false;
    notificationSweepIncomingIdRef.current = null;
    notificationSweepInFlightRef.current = false;
    notificationSweepRetryRef.current = { incomingId: null, count: 0 };
    notificationSweepPendingRef.current = false;
    initialScrollRef.current = true;
  }, [bookingId]);

  useEffect(() => {
    if (status !== 'ready' || !conversationId) return undefined;

    let cancelled = false;
    let timer = null;

    const scheduleRetry = () => {
      if (notificationSweepRetryRef.current.count >= MAX_SWEEP_RETRIES || timer) return;
      notificationSweepPendingRef.current = true;
      notificationSweepRetryRef.current.count += 1;
      timer = setTimeout(runScheduledSweep, SWEEP_DELAY_MS);
    };

    const sweep = async () => {
      if (cancelled || notificationSweepInFlightRef.current) return;
      const isFirstRun = !notificationSweepFirstRunRef.current;
      const hasNewIncoming = latestIncomingId !== notificationSweepIncomingIdRef.current;
      if (!isFirstRun && !hasNewIncoming && !notificationSweepPendingRef.current) return;

      notificationSweepInFlightRef.current = true;
      try {
        if (notificationSweepRetryRef.current.incomingId !== latestIncomingId) {
          notificationSweepRetryRef.current = { incomingId: latestIncomingId, count: 0 };
        }

        const matching = [];
        for (let page = 0; page < MAX_NOTIFICATION_PAGES; page += 1) {
          const unreadPage = await listNotifications({ page, size: NOTIFICATION_PAGE_SIZE, unread: true });
          if (cancelled) return;
          matching.push(...(unreadPage.content || []).filter(
            (item) => item.type === 'NEW_MESSAGE' && item.data?.conversationId === conversationId,
          ));
          if (page + 1 >= (unreadPage.totalPages || 0)) break;
        }

        const results = await Promise.all(matching.map(async (item) => {
          try {
            await markNotificationRead(item.id);
            return true;
          } catch {
            return false;
          }
        }));
        if (cancelled) return;
        const complete = matching.length > 0 && results.every(Boolean);
        if (matching.length > 0 || isFirstRun) await refresh();
        notificationSweepFirstRunRef.current = true;
        if (complete) {
          notificationSweepIncomingIdRef.current = latestIncomingId;
          notificationSweepRetryRef.current = { incomingId: latestIncomingId, count: 0 };
          notificationSweepPendingRef.current = false;
        } else {
          scheduleRetry();
        }
      } catch {
        if (!cancelled) scheduleRetry();
      } finally {
        notificationSweepInFlightRef.current = false;
      }
    };

    const runScheduledSweep = () => {
      timer = null;
      if (document.visibilityState !== 'visible') return;
      if (notificationSweepInFlightRef.current) {
        timer = setTimeout(runScheduledSweep, SWEEP_DELAY_MS);
        return;
      }
      void sweep();
    };

    const scheduleSweep = () => {
      if (timer || document.visibilityState !== 'visible') return;
      timer = setTimeout(() => {
        runScheduledSweep();
      }, SWEEP_DELAY_MS);
    };

    const handleVisibilityChange = () => {
      if (document.visibilityState === 'visible') scheduleSweep();
    };

    if (document.visibilityState === 'visible') {
      scheduleSweep();
    }
    document.addEventListener('visibilitychange', handleVisibilityChange);

    return () => {
      cancelled = true;
      if (timer) clearTimeout(timer);
      document.removeEventListener('visibilitychange', handleVisibilityChange);
    };
  }, [status, conversationId, latestIncomingId, refresh]);

  useEffect(() => {
    if (status !== 'ready' || messages.length === 0) return;
    const list = listRef.current;
    if (!list) return;
    const nearBottom = list.scrollHeight - list.scrollTop - list.clientHeight < 80;
    if (initialScrollRef.current || nearBottom) {
      list.scrollTop = list.scrollHeight;
      initialScrollRef.current = false;
      clearNewMessagesWaiting();
    }
  }, [clearNewMessagesWaiting, messages, status]);

  const submit = async () => {
    const trimmed = body.trim();
    if (!trimmed || trimmed.length > 2000 || sending) return;
    try {
      await send(trimmed);
      if (mountedRef.current) {
        setBody('');
        inputRef.current?.focus();
      }
    } catch {
      toast.error('Could not send message');
    }
  };

  const keyDown = (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      void submit();
    }
  };

  const confirmReport = async () => {
    const targetId = reportTargetId;
    if (!targetId || reportInFlightRef.current) return;

    reportInFlightRef.current = true;
    setReporting(true);
    try {
      await reportMessage(targetId);
      if (mountedRef.current) {
        toast.success('Message reported. A moderator will review it.');
      }
    } catch {
      if (mountedRef.current) {
        toast.error('Could not report this message. Please try again.');
      }
    } finally {
      reportInFlightRef.current = false;
      if (mountedRef.current) {
        setReporting(false);
        setReportTargetId(null);
      }
    }
  };

  const cancelReport = () => {
    if (!reporting) setReportTargetId(null);
  };

  const loadOlderWithoutScrollJump = async () => {
    const list = listRef.current;
    const previousHeight = list?.scrollHeight || 0;
    const previousTop = list?.scrollTop || 0;
    const outcome = await loadOlder();
    if (!outcome?.ok) {
      toast.error('Could not load older messages');
      return;
    }
    requestAnimationFrame(() => {
      if (mountedRef.current && list) list.scrollTop = previousTop + list.scrollHeight - previousHeight;
    });
  };

  if (status === 'loading') {
    return <CustomerPage title="Conversation"><div className={styles.loading}><Spinner label="Loading conversation" /></div></CustomerPage>;
  }
  if (status === 'unavailable') {
    return <CustomerPage title="Conversation"><div className={styles.state}>This conversation is not available. <Link to="/customer/messages">Back to messages</Link></div></CustomerPage>;
  }
  if (status === 'error') {
    return <CustomerPage title="Conversation"><div className={styles.state} role="alert">{error?.message || 'Failed to load conversation'} <button type="button" onClick={retry}>Retry</button></div></CustomerPage>;
  }

  return (
    <CustomerPage title="Conversation">
      <div className={styles.chat}>
        <header className={styles.header}><Link to="/customer/messages">Back to messages</Link><strong>Booking {formatBookingReference(bookingId)}</strong></header>
        <p className={styles.notice}>Phone numbers and emails are hidden until your booking is confirmed.</p>
        {hasOlder && <button type="button" className={styles.older} onClick={() => void loadOlderWithoutScrollJump()}>Load older messages</button>}
        <div ref={listRef} className={styles.messageList} aria-label="Conversation messages">
          {messages.map((message) => {
            const mine = message.senderId === user?.id;
            const hidden = message.status === 'HIDDEN';
            const canReport = !mine && !hidden && Boolean(message.id);
            return <div key={message.id} className={`${styles.message} ${mine ? styles.mine : styles.theirs}`}>
              <div className={`${styles.bubble} ${hidden ? styles.hidden : ''}`}>{hidden ? 'This message was removed by a moderator.' : message.body}</div>
              <div className={styles.messageMeta}>
                <time dateTime={message.createdAt} title={fullDate(message.createdAt)}>{formatRelativeTime(message.createdAt)}</time>
                {canReport && <button type="button" className={styles.report} aria-label="Report message" onClick={() => setReportTargetId(message.id)}>Report</button>}
              </div>
            </div>;
          })}
        </div>
        {newMessagesWaiting && <button type="button" className={styles.newMessages} onClick={() => { listRef.current?.scrollTo({ top: listRef.current.scrollHeight }); clearNewMessagesWaiting(); }}>New messages</button>}
        <div className={styles.composer}>
          <label htmlFor="message-body">Message</label>
          <textarea id="message-body" ref={inputRef} maxLength={2000} value={body} onChange={(event) => setBody(event.target.value)} onKeyDown={keyDown} />
          <div className={styles.composerFooter}><span>{body.length}/2000</span><button type="button" onClick={() => void submit()} disabled={!body.trim() || body.length > 2000 || sending}>Send</button></div>
        </div>
      </div>
      <ConfirmDialog
        open={reportTargetId !== null}
        title="Report this message?"
        message="A moderator will review this message. The other person will not be told who reported it."
        confirmLabel="Report"
        cancelLabel="Cancel"
        variant="default"
        loading={reporting}
        onConfirm={() => void confirmReport()}
        onCancel={cancelReport}
      />
    </CustomerPage>
  );
}

export function ConversationPage() {
  const { bookingId } = useParams();
  return <ConversationPageContent key={bookingId} bookingId={bookingId} />;
}

export default ConversationPage;
