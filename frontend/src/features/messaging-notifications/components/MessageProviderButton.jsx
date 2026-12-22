import { Link } from 'react-router-dom';

import { buildNewConversationPath } from '../utils/conversationRoutes';

/**
 * Reusable entry point for teammates' listing detail and public provider profile pages
 * to route customers into WP06's pre-booking New Conversation view without creating empty
 * conversation records ahead of the first sent message.
 */
export function MessageProviderButton({
  listingId = null,
  providerId = null,
  label = 'Message provider',
  className = '',
  onClick = undefined,
}) {
  const hasListing = typeof listingId === 'string' && listingId.trim().length > 0;
  const hasProvider = typeof providerId === 'string' && providerId.trim().length > 0;

  if (!hasListing && !hasProvider) {
    return (
      <button type="button" className={className} disabled aria-disabled="true">
        {label}
      </button>
    );
  }

  return (
    <Link
      to={buildNewConversationPath({ listingId, providerId })}
      className={className}
      onClick={onClick}
    >
      {label}
    </Link>
  );
}

export default MessageProviderButton;
