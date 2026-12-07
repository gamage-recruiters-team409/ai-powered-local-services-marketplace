import { useEffect, useId, useRef, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';

import { EmptyState, Spinner } from '../../../shared/components/feedback';
import adminStyles from '../../../shared/layouts/admin/AdminLayout.module.css';
import { Icon as AdminIcon } from '../../../shared/layouts/admin/Icon';
import { CustomerIcon } from '../../../shared/layouts/customer/CustomerIcon';
import customerStyles from '../../../shared/layouts/customer/CustomerLayout.module.css';
import { ProviderIcon } from '../../../shared/layouts/provider/ProviderIcon';
import providerStyles from '../../../shared/layouts/provider/ProviderLayout.module.css';
import { formatBadgeCount, useUnreadCounts } from '../hooks/useUnreadCounts';
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '../services/notificationsApi';
import { subscribeNotifications } from '../services/realtimeClient';
import { createDebouncedTask } from '../utils/createDebouncedTask';
import { formatRelativeTime } from '../utils/formatRelativeTime';
import { getNotificationTarget } from '../utils/notificationLink';
import styles from './NotificationBell.module.css';

export function NotificationBell({ role = 'CUSTOMER' }) {
  const isProvider = role === 'PROVIDER';
  const isAdmin = role === 'ADMIN';
  const notificationsPath = isProvider ? '/provider/notifications' : isAdmin ? null : '/customer/notifications';
  const { notificationCount, refresh } = useUnreadCounts();
  const [open, setOpen] = useState(false);
  const [notifications, setNotifications] = useState([]);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(false);
  const [markingAll, setMarkingAll] = useState(false);
  const rootRef = useRef(null);
  const buttonRef = useRef(null);
  const mountedRef = useRef(true);
  const dialogId = useId();
  const navigate = useNavigate();

  useEffect(() => {
    mountedRef.current = true;
    return () => {
      mountedRef.current = false;
    };
  }, []);

  const loadNotifications = async () => {
    setLoading(true);
    setError(false);
    try {
      const page = await listNotifications({ page: 0, size: 5 });
      if (mountedRef.current) {
        setNotifications(Array.isArray(page.content) ? page.content : []);
      }
    } catch {
      if (mountedRef.current) {
        setError(true);
      }
    } finally {
      if (mountedRef.current) {
        setLoading(false);
      }
    }
  };

  useEffect(() => {
    if (!open) {
      return undefined;
    }

    const handlePointerDown = (event) => {
      if (!rootRef.current?.contains(event.target)) {
        setOpen(false);
      }
    };
    const handleKeyDown = (event) => {
      if (event.key === 'Escape') {
        setOpen(false);
        buttonRef.current?.focus();
      }
    };

    document.addEventListener('pointerdown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);

    let active = true;
    let refreshRequestId = 0;
    const debouncedRefresh = createDebouncedTask(() => {
      if (!active || !mountedRef.current) return;
      const requestId = ++refreshRequestId;
      void listNotifications({ page: 0, size: 5 })
        .then((page) => {
          if (active && mountedRef.current && requestId === refreshRequestId) {
            setNotifications(Array.isArray(page.content) ? page.content : []);
            setError(false);
          }
        })
        .catch(() => {
          // Keep open preview list intact on background refresh error.
        });
    }, 250);
    const unsubscribe = subscribeNotifications(() => {
      debouncedRefresh();
    });

    return () => {
      active = false;
      debouncedRefresh.cancel();
      unsubscribe();
      document.removeEventListener('pointerdown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [open]);

  const handleNotificationClick = async (notification) => {
    try {
      if (!notification.read) {
        await markNotificationRead(notification.id);
      }
    } catch {
      // Navigation remains available even if marking the preview item read fails.
    } finally {
      void refresh();
      setOpen(false);
      navigate(getNotificationTarget(notification, role));
    }
  };

  const handleMarkAllRead = async () => {
    setMarkingAll(true);
    try {
      await markAllNotificationsRead();
      await loadNotifications();
      await refresh();
    } catch {
      if (mountedRef.current) {
        setError(true);
      }
    } finally {
      if (mountedRef.current) {
        setMarkingAll(false);
      }
    }
  };

  const badgeText = formatBadgeCount(notificationCount, false);
  const hasUnread = notificationCount > 0 || notifications.some((notification) => !notification.read);
  const accessibleLabel = `Notifications, ${notificationCount} unread`;
  const handleBellClick = () => {
    if (!open) {
      void loadNotifications();
    }
    setOpen((value) => !value);
  };

  const buttonClass = isAdmin
    ? adminStyles.iconButton
    : isProvider
      ? providerStyles.iconButton
      : customerStyles.headerIconButton;
  const badgeClass = isAdmin
    ? adminStyles.badge
    : isProvider
      ? providerStyles.notificationBadge
      : `${customerStyles.countBadge} ${customerStyles.countBadgeCorner}`;

  return (
    <div className={styles.root} ref={rootRef}>
      <button
        ref={buttonRef}
        type="button"
        className={buttonClass}
        aria-label={accessibleLabel}
        aria-haspopup="dialog"
        aria-expanded={open}
        aria-controls={open ? dialogId : undefined}
        title={accessibleLabel}
        onClick={handleBellClick}
      >
        {isAdmin ? (
          <AdminIcon name="bell" size={19} />
        ) : isProvider ? (
          <ProviderIcon name="bell" size={19} />
        ) : (
          <CustomerIcon name="notifications" size={20} />
        )}
        {badgeText && (
          <span className={badgeClass} aria-hidden="true">
            {badgeText}
          </span>
        )}
      </button>

      {open && (
        <section id={dialogId} role="dialog" aria-label="Notifications" className={styles.panel}>
          <div className={styles.panelHeader}>
            <h2>Notifications</h2>
          </div>

          <div className={styles.content}>
            {loading && <Spinner size={20} label="Loading notifications" />}
            {!loading && error && (
              <div className={styles.error} role="alert">
                Unable to load notifications.
                <button type="button" onClick={() => void loadNotifications()}>Retry</button>
              </div>
            )}
            {!loading && !error && notifications.length === 0 && (
              <EmptyState title="No notifications yet" compact />
            )}
            {!loading && !error && notifications.length > 0 && (
              <ul className={styles.list}>
                {notifications.map((notification) => (
                  <li key={notification.id}>
                    <button
                      type="button"
                      className={styles.item}
                      onClick={() => void handleNotificationClick(notification)}
                    >
                      <span className={styles.itemText}>
                        <strong>{notification.title}</strong>
                        <span>{notification.message}</span>
                        <time dateTime={notification.createdAt}>{formatRelativeTime(notification.createdAt)}</time>
                      </span>
                      {!notification.read && <span className={styles.unreadDot} aria-label="Unread" />}
                    </button>
                  </li>
                ))}
              </ul>
            )}
          </div>

          <div className={styles.footer}>
            <button
              type="button"
              className={styles.markAllButton}
              disabled={!hasUnread || loading || markingAll}
              onClick={() => void handleMarkAllRead()}
            >
              Mark all as read
            </button>
            {notificationsPath && (
              <Link to={notificationsPath} onClick={() => setOpen(false)}>View all notifications</Link>
            )}
          </div>
        </section>
      )}
    </div>
  );
}
