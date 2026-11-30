import apiClient from '../../../shared/services/apiClient';

/**
 * Retrieves conversations for the authenticated user.
 *
 * @param {{page?: number, size?: number}} options pagination options
 * @returns {Promise<{content: Array, page: number, size: number, totalElements: number, totalPages: number}>}
 */
export async function listConversations({ page = 0, size = 20 } = {}) {
  const response = await apiClient.get('/conversations', { params: { page, size } });
  return response.data;
}

/**
 * Retrieves messages for a booking.
 *
 * @param {string} bookingId booking identifier
 * @param {{page?: number, size?: number}} options pagination options
 * @returns {Promise<{content: Array, page: number, size: number, totalElements: number, totalPages: number}>}
 */
export async function listMessages(bookingId, { page = 0, size = 20 } = {}) {
  const response = await apiClient.get(`/bookings/${encodeURIComponent(bookingId)}/messages`, {
    params: { page, size },
  });
  return response.data;
}

/**
 * Retrieves messages created after the current polling cursor.
 *
 * @param {string} bookingId booking identifier
 * @param {{since: string, afterId?: string}} cursor polling cursor
 * @returns {Promise<{content: Array, size: number, totalElements: number, totalPages: number, hasMore: boolean, nextSince: string|null, nextMessageId: string|null}>}
 */
export async function pollMessages(bookingId, { since, afterId } = {}) {
  const params = { since };
  if (afterId !== undefined && afterId !== null) {
    params.afterId = afterId;
  }
  const response = await apiClient.get(`/bookings/${encodeURIComponent(bookingId)}/messages`, { params });
  return response.data;
}

/**
 * Sends a message for a booking.
 *
 * @param {string} bookingId booking identifier
 * @param {string} body message body
 * @returns {Promise<Object>}
 */
export async function sendMessage(bookingId, body) {
  const response = await apiClient.post(`/bookings/${encodeURIComponent(bookingId)}/messages`, { body });
  return response.data;
}

/**
 * Flags a message for moderator review.
 *
 * @param {string} messageId message identifier
 * @returns {Promise<void>}
 */
export async function reportMessage(messageId) {
  await apiClient.post(`/messages/${encodeURIComponent(messageId)}/report`);
}
