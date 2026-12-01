import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../shared/services/apiClient', () => ({
  default: {
    get: vi.fn(),
    patch: vi.fn(),
  },
}));

import apiClient from '../../../shared/services/apiClient';
import {
  getUnreadCount,
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from './notificationsApi';

describe('notificationsApi', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('lists notifications with pagination and string unread state', async () => {
    const data = { content: [] };
    apiClient.get.mockResolvedValue({ data });

    await expect(listNotifications({ page: 2, size: 10, unread: true })).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/notifications', {
      params: { page: 2, size: 10, unread: 'true' },
    });

    await listNotifications({ unread: false });
    expect(apiClient.get).toHaveBeenLastCalledWith('/notifications', {
      params: { page: 0, size: 20, unread: 'false' },
    });
  });

  it('gets the unread notification count', async () => {
    const data = { unreadCount: 3 };
    apiClient.get.mockResolvedValue({ data });

    await expect(getUnreadCount()).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/notifications/unread-count');
  });

  it('marks a URL-encoded notification id as read', async () => {
    const data = { read: true };
    apiClient.patch.mockResolvedValue({ data });

    await expect(markNotificationRead('notice/a b')).resolves.toBe(data);
    expect(apiClient.patch).toHaveBeenCalledWith('/notifications/notice%2Fa%20b/read');
  });

  it('marks all notifications as read', async () => {
    const data = { updated: 4 };
    apiClient.patch.mockResolvedValue({ data });

    await expect(markAllNotificationsRead()).resolves.toBe(data);
    expect(apiClient.patch).toHaveBeenCalledWith('/notifications/read-all');
  });
});
