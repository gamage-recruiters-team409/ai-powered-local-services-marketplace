import { useEffect, useRef, useState } from 'react';
import { Link, useLocation, useParams } from 'react-router-dom';

import { useAuth } from '../../auth';
import { ConfirmDialog, Spinner, useToast } from '../../../shared/components/feedback';
import { ImageAttachmentModal } from '../components/ImageAttachmentModal';
import { MessagingPageShell } from '../components/MessagingPageShell';
import { RealtimeConnectionBanner } from '../components/RealtimeConnectionBanner';
import { useRealtimeStatus } from '../hooks/useRealtimeStatus';
import { useUnreadCounts } from '../hooks/useUnreadCounts';
import { useConversationMessages } from '../hooks/useConversationMessages';
import {
  getConversationBookingContext,
  isContactVisibleBookingStatus,
} from '../services/bookingContextApi';
import * as messagingApi from '../services/messagingApi';
import { listNotifications, markNotificationRead } from '../services/notificationsApi';
import { registerOpenConversation, subscribeNotifications } from '../services/realtimeClient';
import { createDebouncedTask } from '../utils/createDebouncedTask';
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

function isSafeMediaUrl(url) {
  return typeof url === 'string' && /^https?:\/\//i.test(url.trim());
}

function formatBookingStatus(status) {
  if (!status || typeof status !== 'string') {
    return '';
  }
  return status
    .toLowerCase()
    .split('_')
    .map((part) => part.charAt(0).toUpperCase() + part.slice(1))
    .join(' ');
}

function ConversationPageContent({ bookingId, conversationIdParam = null, mode = 'booking', role = 'CUSTOMER' }) {
  const isProvider = role === 'PROVIDER';
  const isConversationMode = mode === 'conversation';
  const targetId = isConversationMode ? conversationIdParam : bookingId;
  const messagesBasePath = isProvider ? '/provider/messages' : '/customer/messages';
  const location = useLocation();
  const initialConversationState = location.state?.initialConversation || null;

  const { user } = useAuth();
  const toast = useToast();
  const { globalBannerMounted } = useRealtimeStatus();
  const { refresh } = useUnreadCounts();
  const {
    messages,
    status,
    error,
    hasOlder,
    loadOlder,
    send,
    sendAttachment,
    sending,
    retry,
    newMessagesWaiting,
    clearNewMessagesWaiting,
  } = useConversationMessages(targetId, { mode });

  const metaKey = `${role}:${mode}:${targetId}`;
  const [conversationMetaState, setConversationMetaState] = useState({
    key: initialConversationState?.id === conversationIdParam ? metaKey : null,
    data: initialConversationState,
  });
  const conversationMeta = conversationMetaState.key === metaKey ? conversationMetaState.data : null;

  const effectiveBookingId = bookingId || conversationMeta?.bookingId || null;
  const conversationId = messages[0]?.conversationId || conversationMeta?.id || conversationIdParam || null;
  const latestIncomingId = [...messages].reverse().find((message) => message.senderId !== user?.id)?.id || null;
  const bookingDetailsPath = effectiveBookingId
    ? `${isProvider ? '/provider/bookings' : '/customer/bookings'}/${encodeURIComponent(effectiveBookingId)}`
    : null;
  const contextKey = `${role}:${effectiveBookingId || ''}`;
  const [bookingContextState, setBookingContextState] = useState({ key: null, data: null });
  const bookingContext = bookingContextState.key === contextKey ? bookingContextState.data : null;
  const [body, setBody] = useState('');
  const [attachmentOpen, setAttachmentOpen] = useState(false);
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
    if (!isConversationMode || !conversationIdParam || typeof messagingApi.getConversation !== 'function') {
      return undefined;
    }
    let active = true;
    void messagingApi.getConversation(conversationIdParam)
      .then((data) => {
        if (active && data) {
          setConversationMetaState({ key: metaKey, data });
        }
      })
      .catch(() => {
        // Optional metadata enhancement; message thread remains functional.
      });
    return () => {
      active = false;
    };
  }, [conversationIdParam, isConversationMode, metaKey]);

  useEffect(() => {
    if (!effectiveBookingId && !conversationId) {
      return undefined;
    }
    return registerOpenConversation({ bookingId: effectiveBookingId, conversationId });
  }, [effectiveBookingId, conversationId]);

  useEffect(() => {
    if (!effectiveBookingId) {
      return undefined;
    }
    let active = true;
    const initialController = new AbortController();
    let refreshController = null;

    void getConversationBookingContext(effectiveBookingId, role, initialController.signal).then((context) => {
      if (active && !initialController.signal.aborted) {
        setBookingContextState({ key: contextKey, data: context || null });
      }
    });

    const debouncedRefresh = createDebouncedTask(() => {
      if (!active) return;
      refreshController?.abort();
      const nextController = new AbortController();
      refreshController = nextController;
      void getConversationBookingContext(effectiveBookingId, role, nextController.signal).then((context) => {
        if (active && !nextController.signal.aborted && context) {
          setBookingContextState({ key: contextKey, data: context });
        }
      });
    }, 200);

    const unsubscribe = subscribeNotifications((notification) => {
      if (
        notification?.bookingId === effectiveBookingId
        && notification?.type
        && notification.type !== 'NEW_MESSAGE'
      ) {
        debouncedRefresh();
      }
    });

    return () => {
      active = false;
      initialController.abort();
      refreshController?.abort();
      debouncedRefresh.cancel();
      unsubscribe();
    };
  }, [contextKey, effectiveBookingId, role]);

  useEffect(() => {
    notificationSweepFirstRunRef.current = false;
    notificationSweepIncomingIdRef.current = null;
    notificationSweepInFlightRef.current = false;
    notificationSweepRetryRef.current = { incomingId: null, count: 0 };
    notificationSweepPendingRef.current = false;
    initialScrollRef.current = true;
  }, [targetId]);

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

  const handleSendAttachment = async ({ file, body: caption, onUploadProgress }) => {
    if (typeof sendAttachment !== 'function') {
      throw new Error('Image attachments are unavailable.');
    }
    await sendAttachment(file, caption, onUploadProgress);
    if (mountedRef.current) {
      inputRef.current?.focus();
    }
  };

  const confirmReport = async () => {
    const targetId = reportTargetId;
    if (!targetId || reportInFlightRef.current) return;

    reportInFlightRef.current = true;
    setReporting(true);
    try {
      await messagingApi.reportMessage(targetId);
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
    return (
      <MessagingPageShell role={role} title="Conversation">
        {!globalBannerMounted && <RealtimeConnectionBanner />}
        <div className={styles.loading}><Spinner label="Loading conversation" /></div>
      </MessagingPageShell>
    );
  }
  if (status === 'unavailable') {
    return (
      <MessagingPageShell role={role} title="Conversation">
        {!globalBannerMounted && <RealtimeConnectionBanner />}
        <div className={styles.state}>
          This conversation is not available. <Link to={messagesBasePath}>Back to messages</Link>
        </div>
      </MessagingPageShell>
    );
  }
  if (status === 'error') {
    return (
      <MessagingPageShell role={role} title="Conversation">
        {!globalBannerMounted && <RealtimeConnectionBanner />}
        <div className={styles.state} role="alert">
          {error?.message || 'Failed to load conversation'} <button type="button" onClick={retry}>Retry</button>
        </div>
      </MessagingPageShell>
    );
  }

  const bookingConfirmed = Boolean(
    effectiveBookingId
    && (isContactVisibleBookingStatus(bookingContext?.status) || conversationMeta?.contactVisible),
  );
  const counterpartyName = (isProvider ? bookingContext?.customerName : bookingContext?.providerName)
    || conversationMeta?.otherParticipantName;
  const scheduleSummary = [
    bookingContext?.localDate,
    bookingContext?.localStart && bookingContext?.localEnd
      ? `${bookingContext.localStart}–${bookingContext.localEnd}`
      : null,
  ].filter(Boolean).join(' · ');

  return (
    <MessagingPageShell role={role} title="Conversation">
      {!globalBannerMounted && <RealtimeConnectionBanner />}
      <div className={styles.chat}>
        <header className={styles.header}>
          <Link to={messagesBasePath}>Back to messages</Link>
          <div className={styles.headerMeta}>
            {effectiveBookingId ? (
              <>
                <strong>Booking {bookingContext?.ref || formatBookingReference(effectiveBookingId)}</strong>
                {bookingDetailsPath ? <Link to={bookingDetailsPath}>View booking</Link> : null}
              </>
            ) : (
              <strong>{conversationMeta?.otherParticipantName || 'Pre-booking inquiry'}</strong>
            )}
          </div>
        </header>

        {(bookingContext || conversationMeta) && (
          <section className={styles.contextCard} aria-label={effectiveBookingId ? 'Booking context' : 'Conversation context'}>
            <div className={styles.contextPrimary}>
              <strong>
                {bookingContext?.serviceTitle
                  || conversationMeta?.contextLabel
                  || (effectiveBookingId
                    ? `Booking ${bookingContext?.ref || formatBookingReference(effectiveBookingId)}`
                    : 'Pre-booking inquiry')}
              </strong>
              {bookingContext?.status ? (
                <span className={styles.contextStatus}>{formatBookingStatus(bookingContext.status)}</span>
              ) : !effectiveBookingId ? (
                <span className={styles.contextStatus}>Pre-booking</span>
              ) : null}
            </div>
            <div className={styles.contextMeta}>
              {counterpartyName && (
                <span>{isProvider ? `Customer: ${counterpartyName}` : `Provider: ${counterpartyName}`}</span>
              )}
              {scheduleSummary && <span>{scheduleSummary}</span>}
              {bookingContext?.address?.district && <span>{bookingContext.address.district}</span>}
              {!effectiveBookingId && (
                <span>Pre-booking inquiries without a booking expire after 7 days.</span>
              )}
            </div>
          </section>
        )}

        {!bookingConfirmed ? (
          <p className={styles.notice}>Phone numbers and emails are hidden until your booking is confirmed.</p>
        ) : (
          <p className={styles.notice}>Booking confirmed. Contact details can now be shared in this conversation.</p>
        )}

        {hasOlder && <button type="button" className={styles.older} onClick={() => void loadOlderWithoutScrollJump()}>Load older messages</button>}
        <div ref={listRef} className={styles.messageList} aria-label="Conversation messages">
          {messages.length === 0 ? (
            <p className={styles.emptyMessages}>No messages yet. Send a message to start the conversation.</p>
          ) : (
            messages.map((message) => {
              if (message.messageType === 'SYSTEM') {
                return (
                  <div key={message.id} className={styles.systemEvent}>
                    <span className={styles.systemBadge} title={fullDate(message.createdAt)}>
                      {message.body || 'Booking created'}
                    </span>
                  </div>
                );
              }
              const mine = message.senderId === user?.id;
              const hidden = message.status === 'HIDDEN';
              const attachments = !hidden && Array.isArray(message.attachments)
                ? message.attachments.filter((item) => isSafeMediaUrl(item?.url))
                : [];
              const canReport = !mine && !hidden && Boolean(message.id);
              return (
                <div key={message.id} className={`${styles.message} ${mine ? styles.mine : styles.theirs}`}>
                  <div className={`${styles.bubble} ${hidden ? styles.hidden : ''}`}>
                    {hidden ? (
                      'This message was removed by a moderator.'
                    ) : (
                      <>
                        {attachments.length > 0 && (
                          <div className={styles.attachmentList}>
                            {attachments.map((attachment, idx) => (
                              <a
                                key={attachment.id || `${message.id}-att-${idx}`}
                                href={attachment.url}
                                target="_blank"
                                rel="noopener noreferrer"
                                className={styles.attachmentLink}
                              >
                                <img
                                  src={attachment.url}
                                  alt={attachment.fileName ? `Attachment: ${attachment.fileName}` : 'Chat image attachment'}
                                  className={styles.attachmentImage}
                                  loading="lazy"
                                />
                              </a>
                            ))}
                          </div>
                        )}
                        {message.body ? (
                          attachments.length > 0
                            ? <p className={styles.messageText}>{message.body}</p>
                            : message.body
                        ) : null}
                      </>
                    )}
                  </div>
                  <div className={styles.messageMeta}>
                    <time dateTime={message.createdAt} title={fullDate(message.createdAt)}>{formatRelativeTime(message.createdAt)}</time>
                    {canReport && <button type="button" className={styles.report} aria-label="Report message" onClick={() => setReportTargetId(message.id)}>Report</button>}
                  </div>
                </div>
              );
            })
          )}
        </div>
        {newMessagesWaiting && <button type="button" className={styles.newMessages} onClick={() => { listRef.current?.scrollTo({ top: listRef.current.scrollHeight }); clearNewMessagesWaiting(); }}>New messages</button>}
        <div className={styles.composer}>
          <label htmlFor="message-body">Message</label>
          <textarea id="message-body" ref={inputRef} maxLength={2000} value={body} onChange={(event) => setBody(event.target.value)} onKeyDown={keyDown} />
          <div className={styles.composerFooter}>
            <span>{body.length}/2000</span>
            <div className={styles.composerActions}>
              <button
                type="button"
                className={styles.attachButton}
                onClick={() => setAttachmentOpen(true)}
                disabled={sending}
              >
                Attach image
              </button>
              <button
                type="button"
                className={styles.sendButton}
                onClick={() => void submit()}
                disabled={!body.trim() || body.length > 2000 || sending}
              >
                Send
              </button>
            </div>
          </div>
        </div>
      </div>
      <ImageAttachmentModal
        open={attachmentOpen}
        onClose={() => setAttachmentOpen(false)}
        onSend={handleSendAttachment}
      />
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
    </MessagingPageShell>
  );
}

export function ConversationPage({ role = 'CUSTOMER', mode = 'booking' }) {
  const { bookingId, conversationId } = useParams();
  const key = `${role}:${mode}:${mode === 'conversation' ? conversationId : bookingId}`;
  return (
    <ConversationPageContent
      key={key}
      bookingId={bookingId}
      conversationIdParam={conversationId}
      mode={mode}
      role={role}
    />
  );
}

export default ConversationPage;
