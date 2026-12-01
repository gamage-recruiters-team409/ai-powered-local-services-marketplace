import apiClient from '../../../shared/services/apiClient';

/**
 * Retrieves notifications for the authenticated user.
 *
 * @param {{page?: number, size?: number, unread?: boolean}} options pagination and read-state options
 * @returns {Promise<{content: Array, page: number, size: number, totalElements: number, totalPages: number}>}
 */
export async function listNotifications({ page = 0, size = 20, unread = false } = {}) {
  const response = await apiClient.get('/notifications', {
    params: { page, size, unread: unread ? 'true' : 'false' },
  });
  return response.data;
}

/**
 * Retrieves the number of unread notifications.
 *
 * @returns {Promise<{unreadCount: number}>}
 */
export async function getUnreadCount() {
  const response = await apiClient.get('/notifications/unread-count');
  return response.data;
}

/**
 * Marks one notification as read.
 *
 * @param {string} id notification identifier
 * @returns {Promise<Object>}
 */
export async function markNotificationRead(id) {
  const response = await apiClient.patch(`/notifications/${encodeURIComponent(id)}/read`);
  return response.data;
}

/**
 * Marks all notifications as read.
 *
 * @returns {Promise<{updated: number}>}
 */
export async function markAllNotificationsRead() {
  const response = await apiClient.patch('/notifications/read-all');
  return response.data;
}
