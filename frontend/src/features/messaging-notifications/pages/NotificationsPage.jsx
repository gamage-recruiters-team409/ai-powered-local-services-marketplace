import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';

import { EmptyState } from '../../customer-account/components/EmptyState';
import { Pagination } from '../../customer-account/components/Pagination';
import accountStyles from '../../customer-account/customerAccount.module.css';
import { Spinner } from '../../../shared/components/feedback';
import { useToast } from '../../../shared/components/feedback';
import { MessagingPageShell } from '../components/MessagingPageShell';
import { NotificationPreferencesTab } from '../components/NotificationPreferencesTab';
import { RealtimeConnectionBanner } from '../components/RealtimeConnectionBanner';
import { useRealtimeStatus } from '../hooks/useRealtimeStatus';
import { useUnreadCounts } from '../hooks/useUnreadCounts';
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '../services/notificationsApi';
import { subscribeNotifications } from '../services/realtimeClient';
import { createDebouncedTask } from '../utils/createDebouncedTask';
import { formatRelativeTime } from '../utils/formatRelativeTime';
import { getNotificationTarget } from '../utils/notificationLink';
import styles from './NotificationsPage.module.css';

const PAGE_SIZE = 10;

function fullDate(isoString) {
  if (!isoString || Number.isNaN(Date.parse(isoString))) {
    return '';
  }
  return new Date(isoString).toLocaleString();
}

export function NotificationsPage({ role = 'CUSTOMER' }) {
  const [page, setPage] = useState(0);
  const [activeTab, setActiveTab] = useState('all');
  const [requestVersion, setRequestVersion] = useState(0);
  const [workingId, setWorkingId] = useState(null);
  const [markingAll, setMarkingAll] = useState(false);
  const [result, setResult] = useState({ key: null, data: null, error: null });
  const navigate = useNavigate();
  const toast = useToast();
  const { globalBannerMounted } = useRealtimeStatus();
  const { notificationCount, refresh } = useUnreadCounts();
  const isSettingsTab = activeTab === 'settings';
  const unread = activeTab === 'unread';
  const requestKey = `${page}:${activeTab}:${requestVersion}`;

  const loading = !isSettingsTab && result.key !== requestKey;
  const notifications = result.data?.content || [];
  const totalPages = result.data?.totalPages ?? 0;
  const totalElements = result.data?.totalElements ?? 0;
  const errorMessage = result.error?.message || '';
  const hasUnreadNotifications = notificationCount > 0 || notifications.some((notification) => !notification.read);
  const start = totalElements === 0 ? 0 : page * PAGE_SIZE + 1;
  const end = Math.min(page * PAGE_SIZE + notifications.length, totalElements);

  useEffect(() => {
    if (isSettingsTab) {
      return undefined;
    }
    let cancelled = false;
    listNotifications({ page, size: PAGE_SIZE, unread })
      .then((data) => {
        if (!cancelled) {
          if (unread && page > 0 && (data.totalPages === 0 || page >= data.totalPages)) {
            setPage(Math.max(0, data.totalPages - 1));
            return;
          }
          setResult({ key: requestKey, data, error: null });
        }
      })
      .catch((error) => {
        if (!cancelled) {
          setResult({ key: requestKey, data: null, error });
        }
      });

    let refreshRequestId = 0;
    const debouncedRefresh = createDebouncedTask(() => {
      if (cancelled) return;
      const requestId = ++refreshRequestId;
      void listNotifications({ page, size: PAGE_SIZE, unread })
        .then((data) => {
          if (cancelled || requestId !== refreshRequestId) return;
          if (unread && page > 0 && (data.totalPages === 0 || page >= data.totalPages)) {
            setPage(Math.max(0, data.totalPages - 1));
            return;
          }
          setResult({ key: requestKey, data, error: null });
        })
        .catch(() => {
          // Keep current inbox state if background refresh fails.
        });
    }, 250);

    const unsubscribe = subscribeNotifications(() => {
      debouncedRefresh();
    });

    return () => {
      cancelled = true;
      debouncedRefresh.cancel();
      unsubscribe();
    };
  }, [isSettingsTab, page, requestKey, unread]);

  const selectTab = (nextTab) => {
    setActiveTab(nextTab);
    if (nextTab !== 'settings') {
      setPage(0);
    }
  };

  const markRead = async (notification, navigateAfter) => {
    if (notification.read || workingId) {
      if (navigateAfter) {
        navigate(getNotificationTarget(notification, role));
      }
      return;
    }

    setWorkingId(notification.id);
    try {
      await markNotificationRead(notification.id);
      await refresh();
      setRequestVersion((value) => value + 1);
      if (navigateAfter) {
        navigate(getNotificationTarget(notification, role));
      }
    } catch {
      toast.error('Could not mark notification as read');
    } finally {
      setWorkingId(null);
    }
  };

  const markAllRead = async () => {
    setMarkingAll(true);
    try {
      await markAllNotificationsRead();
      toast.success('All notifications marked as read');
      setPage(0);
      setRequestVersion((value) => value + 1);
      await refresh();
    } catch {
      toast.error('Could not mark all notifications as read');
    } finally {
      setMarkingAll(false);
    }
  };

  return (
    <MessagingPageShell role={role} title="Notifications">
      <div className={accountStyles.accountContainer}>
        {!globalBannerMounted && <RealtimeConnectionBanner />}
        <div className={styles.toolbar}>
          <div className={styles.filters} aria-label="Notification filter">
            <button
              type="button"
              className={`${accountStyles.tabBtn} ${activeTab === 'all' ? accountStyles.tabBtnActive : ''}`}
              aria-pressed={activeTab === 'all'}
              onClick={() => selectTab('all')}
            >
              All
            </button>
            <button
              type="button"
              className={`${accountStyles.tabBtn} ${activeTab === 'unread' ? accountStyles.tabBtnActive : ''}`}
              aria-pressed={activeTab === 'unread'}
              onClick={() => selectTab('unread')}
            >
              Unread
            </button>
            <button
              type="button"
              className={`${accountStyles.tabBtn} ${isSettingsTab ? accountStyles.tabBtnActive : ''}`}
              aria-pressed={isSettingsTab}
              onClick={() => selectTab('settings')}
            >
              Settings
            </button>
          </div>
          {!isSettingsTab && (
            <button
              type="button"
              className={accountStyles.btnSecondary}
              disabled={!hasUnreadNotifications || loading || markingAll}
              onClick={() => void markAllRead()}
            >
              Mark all as read
            </button>
          )}
        </div>

        {isSettingsTab ? (
          <NotificationPreferencesTab />
        ) : loading ? (
          <div className={`${accountStyles.card} ${styles.loadingCard}`}>
            <Spinner label="Loading notifications" />
          </div>
        ) : errorMessage ? (
          <div className={accountStyles.alertWarning} role="alert">
            {errorMessage || 'Failed to load notifications'}
            <button type="button" className={accountStyles.alertLink} onClick={() => setRequestVersion((value) => value + 1)}>
              Retry
            </button>
          </div>
        ) : notifications.length === 0 ? (
          <div className={accountStyles.card}>
            <EmptyState
              title={unread ? 'You are all caught up' : 'No notifications yet'}
              description={unread ? 'There are no unread notifications.' : 'Notifications will appear here.'}
            />
          </div>
        ) : (
          <div className={accountStyles.card}>
            <ul className={styles.list}>
              {notifications.map((notification) => (
                <li key={notification.id} className={styles.row}>
                  <button
                    type="button"
                    className={styles.rowText}
                    onClick={() => void markRead(notification, true)}
                  >
                    <span className={styles.textContent}>
                      <strong>{notification.title}</strong>
                      <span>{notification.message}</span>
                      <time dateTime={notification.createdAt} title={fullDate(notification.createdAt)}>
                        {formatRelativeTime(notification.createdAt)}
                      </time>
                    </span>
                    {!notification.read && <span className={styles.unreadDot} aria-label="Unread" />}
                  </button>
                  {!notification.read && (
                    <button
                      type="button"
                      className={styles.markReadButton}
                      disabled={workingId === notification.id || markingAll}
                      onClick={() => void markRead(notification, false)}
                    >
                      Mark as read
                    </button>
                  )}
                </li>
              ))}
            </ul>

            <Pagination
              currentPage={page}
              totalPages={totalPages}
              totalElements={totalElements}
              pageSize={PAGE_SIZE}
              start={start}
              end={end}
              itemLabel="notifications"
              onPageChange={setPage}
            />
          </div>
        )}
      </div>
    </MessagingPageShell>
  );
}

export default NotificationsPage;
