import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../shared/services/apiClient', () => ({
  default: {
    get: vi.fn(),
    post: vi.fn(),
  },
}));

import apiClient from '../../../shared/services/apiClient';
import {
  listConversations,
  listMessages,
  pollMessages,
  reportMessage,
  sendMessage,
} from './messagingApi';

describe('messagingApi', () => {
  beforeEach(() => {
    vi.clearAllMocks();
  });

  it('lists conversations with pagination parameters', async () => {
    const data = { content: [] };
    apiClient.get.mockResolvedValue({ data });

    await expect(listConversations({ page: 1, size: 15 })).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/conversations', { params: { page: 1, size: 15 } });
  });

  it('lists messages with a URL-encoded booking id and pagination parameters', async () => {
    const data = { content: [] };
    apiClient.get.mockResolvedValue({ data });

    await expect(listMessages('booking/a b', { page: 3, size: 5 })).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/bookings/booking%2Fa%20b/messages', {
      params: { page: 3, size: 5 },
    });
  });

  it('polls messages without afterId when it is not supplied', async () => {
    const data = { content: [] };
    apiClient.get.mockResolvedValue({ data });

    await expect(pollMessages('booking/a', { since: '2026-01-02T03:04:05.000Z' })).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/bookings/booking%2Fa/messages', {
      params: { since: '2026-01-02T03:04:05.000Z' },
    });
  });

  it('polls messages with afterId when it is supplied', async () => {
    const data = { content: [] };
    apiClient.get.mockResolvedValue({ data });

    await expect(pollMessages('booking-1', {
      since: '2026-01-02T03:04:05.000Z',
      afterId: 'message-2',
    })).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/bookings/booking-1/messages', {
      params: { since: '2026-01-02T03:04:05.000Z', afterId: 'message-2' },
    });
  });

  it('sends only the message body to a URL-encoded booking path', async () => {
    const data = { id: 'message-1' };
    apiClient.post.mockResolvedValue({ data });

    await expect(sendMessage('booking/a b', 'Hello')).resolves.toBe(data);
    expect(apiClient.post).toHaveBeenCalledWith('/bookings/booking%2Fa%20b/messages', { body: 'Hello' });
  });

  it('reports a message to the WP09 reporting endpoint, creating a moderation case', async () => {
    const ack = { reportId: 'case-1', status: 'PENDING', createdAt: '2026-12-01T10:00:00Z' };
    apiClient.post.mockResolvedValue({ data: ack });

    await expect(reportMessage('message/a b')).resolves.toEqual(ack);
    expect(apiClient.post).toHaveBeenCalledWith('/reports', {
      contentType: 'MESSAGE',
      contentRef: 'message/a b',
      reason: 'OTHER',
    });
  });
});
