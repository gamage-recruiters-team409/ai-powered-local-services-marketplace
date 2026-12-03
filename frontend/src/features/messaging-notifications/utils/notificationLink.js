// These routes follow the nav config and may be refined when booking detail routes exist.
export function getNotificationTarget(notification, role = 'CUSTOMER') {
  const type = notification?.type;
  const bookingId = notification?.bookingId;
  const conversationId = notification?.data?.conversationId;
  const encodedBookingId = bookingId ? encodeURIComponent(bookingId) : null;
  const encodedConversationId = conversationId ? encodeURIComponent(conversationId) : null;

  if (role === 'PROVIDER') {
    if (type === 'NEW_MESSAGE') {
      if (encodedBookingId) return `/provider/messages/${encodedBookingId}`;
      if (encodedConversationId) return `/provider/messages/conversations/${encodedConversationId}`;
    }
    return '/provider/notifications';
  }

  if (type === 'NEW_MESSAGE') {
    if (encodedBookingId) return `/customer/messages/${encodedBookingId}`;
    if (encodedConversationId) return `/customer/messages/conversations/${encodedConversationId}`;
  }

  if (type?.startsWith('PAYMENT_') || type === 'REFUND_PROCESSED') {
    return '/customer/account/payments';
  }

  if (encodedBookingId) {
    return '/customer/bookings';
  }

  return '/customer/notifications';
}
