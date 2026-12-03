import apiClient from '../../../shared/services/apiClient';

const CONTACT_VISIBLE_STATUSES = new Set([
  'CONFIRMED',
  'IN_PROGRESS',
  'COMPLETION_PENDING',
  'COMPLETED',
  'DISPUTED',
]);

export function isContactVisibleBookingStatus(status) {
  return Boolean(status && CONTACT_VISIBLE_STATUSES.has(status));
}

/**
 * Loads best-effort booking summary details for the conversation context card.
 * Never throws on API errors so chat history remains available if booking metadata fails.
 *
 * @param {string} bookingId booking identifier
 * @param {'CUSTOMER'|'PROVIDER'} [role='CUSTOMER'] current viewer role
 * @param {AbortSignal} [signal] cancellation signal
 * @returns {Promise<Object|null>}
 */
export async function getConversationBookingContext(bookingId, role = 'CUSTOMER', signal) {
  if (!bookingId) {
    return null;
  }

  try {
    const { data: booking } = await apiClient.get(
      `/bookings/${encodeURIComponent(bookingId)}`,
      { signal },
    );
    if (!booking || typeof booking !== 'object') {
      return null;
    }

    let customerName = null;
    let providerName = null;

    if (role === 'PROVIDER') {
      try {
        const { data: names } = await apiClient.get('/bookings/customer-names', {
          params: { bookingIds: bookingId },
          signal,
        });
        customerName = names?.[bookingId] ?? null;
      } catch {
        // Customer short name is best-effort enrichment only.
      }
    } else if (booking.providerId) {
      try {
        const { data: provider } = await apiClient.get(
          `/providers/${encodeURIComponent(booking.providerId)}`,
          { signal },
        );
        providerName = provider?.name ?? null;
      } catch {
        // Provider public name is best-effort enrichment only.
      }
    }

    return {
      ...booking,
      customerName,
      providerName,
    };
  } catch {
    return null;
  }
}
