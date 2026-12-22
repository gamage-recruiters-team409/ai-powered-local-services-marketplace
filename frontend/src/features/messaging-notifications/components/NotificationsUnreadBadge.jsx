import { CustomerCountBadge } from '../../../shared/layouts/customer/CustomerCountBadge';
import { useUnreadCounts } from '../hooks/useUnreadCounts';

export function NotificationsUnreadBadge() {
  const { notificationCount, ready } = useUnreadCounts();

  if (!ready || notificationCount === 0) {
    return null;
  }

  return (
    <CustomerCountBadge
      count={notificationCount}
      label={`${notificationCount} unread notifications`}
    />
  );
}
