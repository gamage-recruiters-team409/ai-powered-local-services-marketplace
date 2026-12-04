import { ProviderHeaderIconLink } from '../../../shared/layouts/provider';
import { useUnreadCounts } from '../hooks/useUnreadCounts';

/**
 * Provider header icon link to /provider/messages with live unread message badge.
 */
export function ProviderMessagesAction() {
  const { messageCount, messageCountCapped } = useUnreadCounts();

  return (
    <ProviderHeaderIconLink
      to="/provider/messages"
      icon="messages"
      label="Messages"
      count={messageCount}
      capped={messageCountCapped}
    />
  );
}

export default ProviderMessagesAction;
