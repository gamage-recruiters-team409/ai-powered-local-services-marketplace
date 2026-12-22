import { useCallback } from 'react';

import { useAuth } from '../../auth';
import { ProviderLayout } from '../../../shared/layouts/provider';
import { useUnreadCounts } from '../hooks/useUnreadCounts';
import { NotificationBell } from './NotificationBell';
import { ProviderMessagesAction } from './ProviderMessagesAction';

/**
 * Provider Common Layout wrapper wired with WP06 NotificationBell and Messages unread badge.
 */
export function ProviderMessagingLayoutRoute() {
  const { user, logout } = useAuth();
  const { messageCount } = useUnreadCounts();

  const handleLogout = useCallback(() => {
    logout();
  }, [logout]);

  return (
    <ProviderLayout
      user={{
        name: user?.fullName || user?.name || 'Provider',
        email: user?.email || '',
      }}
      messageCount={messageCount}
      messagesAction={<ProviderMessagesAction />}
      notificationsAction={<NotificationBell role="PROVIDER" />}
      onLogout={handleLogout}
    />
  );
}

export default ProviderMessagingLayoutRoute;
