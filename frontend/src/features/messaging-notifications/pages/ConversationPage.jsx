import { useEffect, useRef, useState } from 'react';
import { Link, useParams } from 'react-router-dom';

import { useAuth } from '../../auth';
import { Spinner, useToast } from '../../../shared/components/feedback';
import { CustomerPage } from '../../../shared/layouts/customer/CustomerPage';
import { useUnreadCounts } from '../hooks/useUnreadCounts';
import { useConversationMessages } from '../hooks/useConversationMessages';
import { listNotifications, markNotificationRead } from '../services/notificationsApi';
import { formatBookingReference } from '../utils/formatBookingReference';
import { formatRelativeTime } from '../utils/formatRelativeTime';
import styles from './ConversationPage.module.css';

function fullDate(isoString) {
  return isoString && !Number.isNaN(Date.parse(isoString)) ? new Date(isoString).toLocaleString() : '';
}

export function ConversationPage() {
  const { bookingId } = useParams();
  const { user } = useAuth();
  const toast = useToast();
  const { refresh } = useUnreadCounts();
  const { messages, status, error, hasOlder, loadOlder, send, sending, retry, newMessagesWaiting, clearNewMessagesWaiting } = useConversationMessages(bookingId);
  const conversationId = messages[0]?.conversationId;
  const [body, setBody] = useState('');
  const listRef = useRef(null);
  const inputRef = useRef(null);
  const notificationSweepDoneRef = useRef(false);
  const initialScrollRef = useRef(true);

  useEffect(() => {
    notificationSweepDoneRef.current = false;
    initialScrollRef.current = true;
  }, [bookingId]);

  useEffect(() => {
    if (status !== 'ready' || !conversationId || notificationSweepDoneRef.current) return undefined;
    notificationSweepDoneRef.current = true;
    let cancelled = false;
    listNotifications({ page: 0, size: 50, unread: true })
      .then(async (page) => {
        const matching = (page.content || []).filter((item) => item.type === 'NEW_MESSAGE' && item.data?.conversationId === conversationId);
        await Promise.all(matching.map((item) => markNotificationRead(item.id).catch(() => undefined)));
        if (!cancelled) await refresh();
      })
      .catch(() => undefined);
    return () => { cancelled = true; };
  }, [bookingId, conversationId, refresh, status]);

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
      setBody('');
      inputRef.current?.focus();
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
      if (list) list.scrollTop = previousTop + list.scrollHeight - previousHeight;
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
            return <div key={message.id} className={`${styles.message} ${mine ? styles.mine : styles.theirs}`}>
              <div className={`${styles.bubble} ${hidden ? styles.hidden : ''}`}>{hidden ? 'This message was removed by a moderator.' : message.body}</div>
              <time dateTime={message.createdAt} title={fullDate(message.createdAt)}>{formatRelativeTime(message.createdAt)}</time>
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
    </CustomerPage>
  );
}

export default ConversationPage;
