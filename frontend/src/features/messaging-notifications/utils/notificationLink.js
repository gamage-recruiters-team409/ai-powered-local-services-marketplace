// These routes follow the nav config and may be refined when booking detail routes exist.
export function getNotificationTarget(notification, role = 'CUSTOMER') {
  const type = notification?.type;
  const bookingId = notification?.bookingId;
  const encodedBookingId = bookingId ? encodeURIComponent(bookingId) : null;

  if (role === 'PROVIDER') {
    return type === 'NEW_MESSAGE' && encodedBookingId
      ? `/provider/messages/${encodedBookingId}`
      : '/provider/notifications';
  }

  if (type === 'NEW_MESSAGE' && encodedBookingId) {
    return `/customer/messages/${encodedBookingId}`;
  }

  if (type?.startsWith('PAYMENT_') || type === 'REFUND_PROCESSED') {
    return '/customer/account/payments';
  }

  if (encodedBookingId) {
    return '/customer/bookings';
  }

  return '/customer/notifications';
}
