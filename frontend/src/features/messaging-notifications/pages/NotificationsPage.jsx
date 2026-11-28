import { useEffect, useState } from 'react';
import { useNavigate } from 'react-router-dom';

import { EmptyState } from '../../customer-account/components/EmptyState';
import { Pagination } from '../../customer-account/components/Pagination';
import accountStyles from '../../customer-account/customerAccount.module.css';
import { Spinner } from '../../../shared/components/feedback';
import { useToast } from '../../../shared/components/feedback';
import { CustomerPage } from '../../../shared/layouts/customer/CustomerPage';
import { useUnreadCounts } from '../hooks/useUnreadCounts';
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '../services/notificationsApi';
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

export function NotificationsPage() {
  const [page, setPage] = useState(0);
  const [unread, setUnread] = useState(false);
  const [requestVersion, setRequestVersion] = useState(0);
  const [workingId, setWorkingId] = useState(null);
  const [markingAll, setMarkingAll] = useState(false);
  const [result, setResult] = useState({ key: null, data: null, error: null });
  const navigate = useNavigate();
  const toast = useToast();
  const { refresh } = useUnreadCounts();
  const requestKey = `${page}:${unread}:${requestVersion}`;

  const loading = result.key !== requestKey;
  const notifications = result.data?.content || [];
  const totalPages = result.data?.totalPages ?? 0;
  const totalElements = result.data?.totalElements ?? 0;
  const errorMessage = result.error?.message || '';
  const hasUnreadRows = notifications.some((notification) => !notification.read);
  const start = totalElements === 0 ? 0 : page * PAGE_SIZE + 1;
  const end = Math.min(page * PAGE_SIZE + notifications.length, totalElements);

  useEffect(() => {
    let cancelled = false;
    listNotifications({ page, size: PAGE_SIZE, unread })
      .then((data) => {
        if (!cancelled) {
          setResult({ key: requestKey, data, error: null });
        }
      })
      .catch((error) => {
        if (!cancelled) {
          setResult({ key: requestKey, data: null, error });
        }
      });

    return () => {
      cancelled = true;
    };
  }, [page, requestKey, unread]);

  const changeFilter = (nextUnread) => {
    setUnread(nextUnread);
    setPage(0);
  };

  const updateReadRow = (notification) => {
    setResult((current) => {
      if (current.key !== requestKey || !current.data) {
        return current;
      }

      const readNotification = {
        ...notification,
        read: true,
        readAt: new Date().toISOString(),
      };
      const content = unread
        ? current.data.content.filter((item) => item.id !== notification.id)
        : current.data.content.map((item) => (item.id === notification.id ? readNotification : item));
      return {
        ...current,
        data: {
          ...current.data,
          content,
          totalElements: unread ? Math.max(0, current.data.totalElements - 1) : current.data.totalElements,
        },
      };
    });
  };

  const markRead = async (notification, navigateAfter) => {
    if (notification.read || workingId) {
      if (navigateAfter) {
        navigate(getNotificationTarget(notification));
      }
      return;
    }

    setWorkingId(notification.id);
    try {
      await markNotificationRead(notification.id);
      updateReadRow(notification);
      await refresh();
      if (navigateAfter) {
        navigate(getNotificationTarget(notification));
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
      setRequestVersion((value) => value + 1);
      await refresh();
    } catch {
      toast.error('Could not mark all notifications as read');
    } finally {
      setMarkingAll(false);
    }
  };

  return (
    <CustomerPage title="Notifications">
      <div className={accountStyles.accountContainer}>
        <div className={styles.toolbar}>
          <div className={styles.filters} aria-label="Notification filter">
            <button
              type="button"
              className={`${accountStyles.tabBtn} ${!unread ? accountStyles.tabBtnActive : ''}`}
              aria-pressed={!unread}
              onClick={() => changeFilter(false)}
            >
              All
            </button>
            <button
              type="button"
              className={`${accountStyles.tabBtn} ${unread ? accountStyles.tabBtnActive : ''}`}
              aria-pressed={unread}
              onClick={() => changeFilter(true)}
            >
              Unread
            </button>
          </div>
          <button
            type="button"
            className={accountStyles.btnSecondary}
            disabled={!hasUnreadRows || loading || markingAll}
            onClick={() => void markAllRead()}
          >
            Mark all as read
          </button>
        </div>

        {loading ? (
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
    </CustomerPage>
  );
}

export default NotificationsPage;
