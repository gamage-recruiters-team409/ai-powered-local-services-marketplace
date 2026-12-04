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
 * Reports a message for moderator review (WP09, FR-ADM-005).
 *
 * Posts to the WP09 reporting endpoint so the report opens a PENDING moderation_case that shows up in the
 * moderation Reported-content queue and increments the dashboard Pending / Reports-per-day / Reports-by-reason
 * counts. WP09 still enforces the WP06 participant rule and flags the message (via its content gateway), so the
 * message also keeps surfacing in the "Flagged messages" tile. The conversation UI has no reason picker, so a
 * neutral "OTHER" category is sent; the optional details are left empty.
 *
 * @param {string} messageId message identifier
 * @returns {Promise<{reportId: string, status: string, createdAt: string}>} reporter-facing acknowledgement
 */
export async function reportMessage(messageId) {
  const { data } = await apiClient.post('/reports', {
    contentType: 'MESSAGE',
    contentRef: messageId,
    reason: 'OTHER',
  });
  return data;
}
