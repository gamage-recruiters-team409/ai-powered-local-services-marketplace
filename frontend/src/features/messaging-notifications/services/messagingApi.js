import apiClient from '../../../shared/services/apiClient';

const CHAT_IMAGE_UPLOAD_TIMEOUT_MS = 60_000;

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
 * Read-only lookup checking whether an active pre-booking conversation exists for a listing or provider
 * without creating one ahead of the first sent message.
 *
 * @param {{listingId?: string, providerId?: string}} target target identifier
 * @returns {Promise<{exists: boolean, conversation: Object|null}>}
 */
export async function lookupConversation({ listingId, providerId } = {}) {
  const params = {};
  if (listingId) params.listingId = listingId;
  if (providerId) params.providerId = providerId;
  const response = await apiClient.get('/conversations/lookup', { params });
  return response.data;
}

/**
 * Retrieves a single conversation metadata record by ID.
 *
 * @param {string} conversationId conversation identifier
 * @returns {Promise<Object>}
 */
export async function getConversation(conversationId) {
  const response = await apiClient.get(`/conversations/${encodeURIComponent(conversationId)}`);
  return response.data;
}

/**
 * Creates or reuses a conversation by sending its first message (text and/or validated image).
 *
 * @param {{bookingId?: string, listingId?: string, providerId?: string, body?: string, file?: File, onUploadProgress?: Function}} payload start payload
 * @returns {Promise<{conversation: Object, message: Object}>}
 */
export async function startConversation({ bookingId, listingId, providerId, body = '', file = null, onUploadProgress } = {}) {
  if (file) {
    const formData = new FormData();
    if (bookingId) formData.append('bookingId', bookingId);
    if (listingId) formData.append('listingId', listingId);
    if (providerId) formData.append('providerId', providerId);
    if (body) formData.append('body', body);
    formData.append('file', file);
    const response = await apiClient.post('/conversations', formData, {
      timeout: CHAT_IMAGE_UPLOAD_TIMEOUT_MS,
      onUploadProgress,
    });
    return response.data;
  }
  const response = await apiClient.post('/conversations', {
    bookingId: bookingId || null,
    listingId: listingId || null,
    providerId: providerId || null,
    body,
  });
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
 * Retrieves messages for a conversation ID (supporting pre-booking chats).
 *
 * @param {string} conversationId conversation identifier
 * @param {{page?: number, size?: number}} options pagination options
 * @returns {Promise<{content: Array, page: number, size: number, totalElements: number, totalPages: number}>}
 */
export async function listConversationMessages(conversationId, { page = 0, size = 20 } = {}) {
  const response = await apiClient.get(`/conversations/${encodeURIComponent(conversationId)}/messages`, {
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
 * Incremental cursor polling for a conversation ID.
 *
 * @param {string} conversationId conversation identifier
 * @param {{since: string, afterId?: string}} cursor polling cursor
 * @returns {Promise<Object>}
 */
export async function pollConversationMessages(conversationId, { since, afterId } = {}) {
  const params = { since };
  if (afterId !== undefined && afterId !== null) {
    params.afterId = afterId;
  }
  const response = await apiClient.get(`/conversations/${encodeURIComponent(conversationId)}/messages`, { params });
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
 * Sends a text message inside an existing conversation.
 *
 * @param {string} conversationId conversation identifier
 * @param {string} body message body
 * @returns {Promise<Object>}
 */
export async function sendConversationMessage(conversationId, body) {
  const response = await apiClient.post(`/conversations/${encodeURIComponent(conversationId)}/messages`, { body });
  return response.data;
}

/**
 * Uploads an image attachment inside a booking conversation.
 *
 * @param {string} bookingId booking identifier
 * @param {File} file validated JPEG, PNG, or WEBP image
 * @param {string} body optional caption
 * @returns {Promise<Object>}
 */
export async function sendBookingAttachment(bookingId, file, body = '', onUploadProgress) {
  const formData = new FormData();
  formData.append('file', file);
  if (body) formData.append('body', body);
  const response = await apiClient.post(
    `/bookings/${encodeURIComponent(bookingId)}/messages/attachments`,
    formData,
    { timeout: CHAT_IMAGE_UPLOAD_TIMEOUT_MS, onUploadProgress },
  );
  return response.data;
}

/**
 * Uploads an image attachment inside a conversation by conversation ID.
 *
 * @param {string} conversationId conversation identifier
 * @param {File} file validated JPEG, PNG, or WEBP image
 * @param {string} body optional caption
 * @returns {Promise<Object>}
 */
export async function sendConversationAttachment(conversationId, file, body = '', onUploadProgress) {
  const formData = new FormData();
  formData.append('file', file);
  if (body) formData.append('body', body);
  const response = await apiClient.post(
    `/conversations/${encodeURIComponent(conversationId)}/messages/attachments`,
    formData,
    { timeout: CHAT_IMAGE_UPLOAD_TIMEOUT_MS, onUploadProgress },
  );
  return response.data;
}

/**
 * Best-effort public listing summary lookup for New Conversation card display.
 *
 * @param {string} listingId listing identifier
 * @returns {Promise<Object|null>}
 */
export async function fetchPublicListingSummary(listingId) {
  if (!listingId) return null;
  try {
    const response = await apiClient.get(`/listings/${encodeURIComponent(listingId)}`, { _skipAuth: true });
    return response.data || null;
  } catch {
    return null;
  }
}

/**
 * Best-effort public provider profile lookup for New Conversation card display.
 *
 * @param {string} providerId provider user identifier
 * @returns {Promise<Object|null>}
 */
export async function fetchPublicProviderSummary(providerId) {
  if (!providerId) return null;
  try {
    const response = await apiClient.get(`/providers/${encodeURIComponent(providerId)}`, { _skipAuth: true });
    return response.data || null;
  } catch {
    return null;
  }
}

/**
 * Fetches a short-lived signed URL for a private chat image attachment.
 *
 * @param {string} messageId message identifier
 * @param {string} attachmentId attachment identifier
 * @returns {Promise<{url: string, expiresAt: string, contentType: string, fileName: string}>}
 */
export async function getAttachmentDeliveryUrl(messageId, attachmentId) {
  const response = await apiClient.get(
    `/messages/${encodeURIComponent(messageId)}/attachments/${encodeURIComponent(attachmentId)}`,
  );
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
