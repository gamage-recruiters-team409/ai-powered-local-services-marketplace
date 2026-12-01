import { CustomerCountBadge } from '../../../shared/layouts/customer/CustomerCountBadge';
import styles from '../../../shared/layouts/customer/CustomerLayout.module.css';
import { formatBadgeCount, useUnreadCounts } from '../hooks/useUnreadCounts';

export function MessagesUnreadBadge() {
  const { messageCount, messageCountCapped, ready } = useUnreadCounts();

  if (!ready || messageCount === 0) {
    return null;
  }

  const label = `${messageCount} unread message notifications`;
  const text = formatBadgeCount(messageCount, messageCountCapped);

  // CustomerCountBadge accepts numeric counts only, so preserve the shared badge styling for capped text.
  if (text !== String(messageCount) && text !== '99+') {
    return <span className={styles.countBadge} aria-label={label}>{text}</span>;
  }

  return <CustomerCountBadge count={messageCount} label={label} />;
}
