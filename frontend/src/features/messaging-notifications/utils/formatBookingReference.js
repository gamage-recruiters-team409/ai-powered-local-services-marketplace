export function formatBookingReference(bookingId) {
  if (!bookingId) return '—';
  if (bookingId.startsWith('#')) return bookingId;
  if (bookingId.length <= 8) return `#${bookingId.toUpperCase()}`;
  return `#BK-${bookingId.slice(-4).toUpperCase()}`;
}
