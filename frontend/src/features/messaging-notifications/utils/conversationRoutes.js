/**
 * Builds the customer route for initiating a pre-booking conversation from a listing or provider profile.
 * No backend conversation document is created until the first message is sent.
 */
export function buildNewConversationPath({ listingId, providerId } = {}) {
  const params = new URLSearchParams();
  if (typeof listingId === 'string' && listingId.trim()) {
    params.set('listingId', listingId.trim());
  }
  if (typeof providerId === 'string' && providerId.trim()) {
    params.set('providerId', providerId.trim());
  }
  const query = params.toString();
  return query ? `/customer/messages/new?${query}` : '/customer/messages/new';
}

/**
 * Resolves the canonical thread URL for an existing conversation (booking-linked or pre-booking).
 */
export function buildConversationPath({ conversationId, bookingId } = {}, role = 'CUSTOMER') {
  const base = role === 'PROVIDER' ? '/provider/messages' : '/customer/messages';
  if (typeof bookingId === 'string' && bookingId.trim()) {
    return `${base}/${encodeURIComponent(bookingId.trim())}`;
  }
  if (typeof conversationId === 'string' && conversationId.trim()) {
    return `${base}/conversations/${encodeURIComponent(conversationId.trim())}`;
  }
  return base;
}
