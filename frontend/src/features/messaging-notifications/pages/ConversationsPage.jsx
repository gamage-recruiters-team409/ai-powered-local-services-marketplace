import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';

import { EmptyState } from '../../customer-account/components/EmptyState';
import { Pagination } from '../../customer-account/components/Pagination';
import accountStyles from '../../customer-account/customerAccount.module.css';
import { Spinner } from '../../../shared/components/feedback';
import { MessagingPageShell } from '../components/MessagingPageShell';
import { RealtimeConnectionBanner } from '../components/RealtimeConnectionBanner';
import { useRealtimeStatus } from '../hooks/useRealtimeStatus';
import { listConversations } from '../services/messagingApi';
import { subscribeMessages, subscribeNotifications } from '../services/realtimeClient';
import { createDebouncedTask } from '../utils/createDebouncedTask';
import { formatRelativeTime } from '../utils/formatRelativeTime';
import { formatBookingReference } from '../utils/formatBookingReference';
import { buildConversationPath } from '../utils/conversationRoutes';
import styles from './ConversationsPage.module.css';

const PAGE_SIZE = 10;

export function ConversationsPage({ role = 'CUSTOMER', basePath }) {
  const isProvider = role === 'PROVIDER';
  const resolvedBasePath = basePath || (isProvider ? '/provider/messages' : '/customer/messages');
  const { globalBannerMounted } = useRealtimeStatus();
  const [page, setPage] = useState(0);
  const [version, setVersion] = useState(0);
  const [result, setResult] = useState({ key: null, data: null, error: null });
  const key = `${page}:${version}`;
  const loading = result.key !== key;
  const conversations = result.data?.content || [];
  const totalElements = result.data?.totalElements ?? 0;
  const totalPages = result.data?.totalPages ?? 0;

  useEffect(() => {
    let cancelled = false;
    listConversations({ page, size: PAGE_SIZE })
      .then((data) => !cancelled && setResult({ key, data, error: null }))
      .catch((error) => !cancelled && setResult({ key, data: null, error }));

    let refreshRequestId = 0;
    const debouncedRefresh = createDebouncedTask(() => {
      if (cancelled) return;
      const requestId = ++refreshRequestId;
      void listConversations({ page, size: PAGE_SIZE })
        .then((data) => {
          if (!cancelled && requestId === refreshRequestId) {
            setResult({ key, data, error: null });
          }
        })
        .catch(() => {
          // Keep existing list state on background refresh failure; polling/manual Retry remain intact.
        });
    }, 250);

    const unsubMessages = subscribeMessages(() => {
      debouncedRefresh();
    });
    const unsubNotifications = subscribeNotifications((notification) => {
      if (notification?.type === 'NEW_MESSAGE') {
        debouncedRefresh();
      }
    });

    return () => {
      cancelled = true;
      debouncedRefresh.cancel();
      unsubMessages();
      unsubNotifications();
    };
  }, [key, page]);

  return (
    <MessagingPageShell role={role} title="Messages">
      <div className={accountStyles.accountContainer}>
        {!globalBannerMounted && <RealtimeConnectionBanner />}
        {loading ? (
          <div className={`${accountStyles.card} ${styles.loadingCard}`}><Spinner label="Loading conversations" /></div>
        ) : result.error ? (
          <div className={accountStyles.alertWarning} role="alert">
            {result.error.message || 'Failed to load conversations'}
            <button type="button" className={accountStyles.alertLink} onClick={() => setVersion((value) => value + 1)}>Retry</button>
          </div>
        ) : conversations.length === 0 ? (
          <div className={accountStyles.card}>
            <EmptyState
              title="No conversations yet"
              description={
                isProvider
                  ? 'Customer messages from your bookings and inquiries will appear here.'
                  : 'Your messages will appear here once you message a provider or create a booking.'
              }
              actionLabel={isProvider ? 'View bookings' : 'Browse services'}
              actionTo={isProvider ? '/provider/bookings' : '/search'}
            />
          </div>
        ) : (
          <div className={accountStyles.card}>
            <ul className={styles.list}>
              {conversations.map((conversation) => {
                const activity = conversation.lastMessageAt || conversation.updatedAt;
                const rowTarget = basePath && conversation.bookingId
                  ? `${resolvedBasePath}/${encodeURIComponent(conversation.bookingId)}`
                  : buildConversationPath(
                    { conversationId: conversation.id, bookingId: conversation.bookingId },
                    role,
                  );
                const bookingLabel = conversation.bookingId
                  ? `Booking ${formatBookingReference(conversation.bookingId)}`
                  : 'Pre-booking inquiry';
                const participantLabel = conversation.otherParticipantName || null;
                const showContextChip = Boolean(
                  conversation.contextLabel
                  && conversation.contextLabel !== bookingLabel
                  && !(conversation.bookingId == null && conversation.contextLabel === 'Pre-booking inquiry'),
                );
                return (
                  <li key={conversation.id}>
                    <Link className={styles.row} to={rowTarget}>
                      <div className={styles.rowMain}>
                        <div className={styles.rowHeader}>
                          {participantLabel ? (
                            <strong className={styles.participantName} title={participantLabel}>
                              {participantLabel}
                            </strong>
                          ) : null}
                          <span
                            className={`${styles.contextTag} ${!conversation.bookingId ? styles.preBookingTag : ''}`}
                          >
                            {participantLabel ? bookingLabel : <strong>{bookingLabel}</strong>}
                          </span>
                          {showContextChip ? (
                            <span className={styles.contextTag} title={conversation.contextLabel}>
                              {conversation.contextLabel}
                            </span>
                          ) : null}
                        </div>
                        {conversation.lastMessagePreview ? (
                          <div className={styles.previewRow}>
                            <p className={styles.preview} title={conversation.lastMessagePreview}>
                              {conversation.lastMessagePreview}
                            </p>
                          </div>
                        ) : null}
                      </div>
                      <time dateTime={activity} title={activity ? new Date(activity).toLocaleString() : ''}>
                        {formatRelativeTime(activity)}
                      </time>
                    </Link>
                  </li>
                );
              })}
            </ul>
            <Pagination currentPage={page} totalPages={totalPages} totalElements={totalElements} pageSize={PAGE_SIZE} itemLabel="conversations" onPageChange={setPage} />
          </div>
        )}
      </div>
    </MessagingPageShell>
  );
}

export default ConversationsPage;
