import { beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../shared/services/apiClient', () => ({
  default: {
    get: vi.fn(),
    post: vi.fn(),
  },
}));

import apiClient from '../../../shared/services/apiClient';
import {
  getConversation,
  listConversationMessages,
  listConversations,
  listMessages,
  lookupConversation,
  pollConversationMessages,
  pollMessages,
  reportMessage,
  sendBookingAttachment,
  sendConversationAttachment,
  sendConversationMessage,
  sendMessage,
  startConversation,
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

  it('supports pre-booking lookup, conversation start, and conversation-ID message endpoints', async () => {
    const data = { exists: false, conversation: null };
    apiClient.get.mockResolvedValue({ data });
    apiClient.post.mockResolvedValue({ data: { conversation: { id: 'c1' }, message: { id: 'm1' } } });

    await expect(lookupConversation({ listingId: 'l-1' })).resolves.toBe(data);
    expect(apiClient.get).toHaveBeenCalledWith('/conversations/lookup', { params: { listingId: 'l-1' } });

    await getConversation('conv/1');
    expect(apiClient.get).toHaveBeenCalledWith('/conversations/conv%2F1');

    await startConversation({ listingId: 'l-1', providerId: 'p-1', body: 'Hello' });
    expect(apiClient.post).toHaveBeenCalledWith('/conversations', {
      bookingId: null,
      listingId: 'l-1',
      providerId: 'p-1',
      body: 'Hello',
    });

    await listConversationMessages('conv-1', { page: 0, size: 20 });
    expect(apiClient.get).toHaveBeenCalledWith('/conversations/conv-1/messages', { params: { page: 0, size: 20 } });

    await pollConversationMessages('conv-1', { since: '2026-01-01T00:00:00Z', afterId: 'm1' });
    expect(apiClient.get).toHaveBeenCalledWith('/conversations/conv-1/messages', {
      params: { since: '2026-01-01T00:00:00Z', afterId: 'm1' },
    });

    await sendConversationMessage('conv-1', 'Hi again');
    expect(apiClient.post).toHaveBeenCalledWith('/conversations/conv-1/messages', { body: 'Hi again' });
  });

  it('uploads image attachments using FormData for bookings, conversations, and new threads', async () => {
    const file = new File(['abc'], 'leak.jpg', { type: 'image/jpeg' });
    const onUploadProgress = vi.fn();
    apiClient.post.mockResolvedValue({ data: { id: 'm-img' } });

    await sendBookingAttachment('booking-1', file, 'Pipe leak', onUploadProgress);
    expect(apiClient.post).toHaveBeenCalledWith('/bookings/booking-1/messages/attachments', expect.any(FormData), { timeout: 60000, onUploadProgress });
    const bookingForm = apiClient.post.mock.calls[0][1];
    expect(bookingForm.get('file')).toBe(file);
    expect(bookingForm.get('body')).toBe('Pipe leak');

    await sendConversationAttachment('conv-1', file, '', onUploadProgress);
    expect(apiClient.post).toHaveBeenCalledWith('/conversations/conv-1/messages/attachments', expect.any(FormData), { timeout: 60000, onUploadProgress });

    await startConversation({ listingId: 'l-1', body: 'First photo', file, onUploadProgress });
    expect(apiClient.post).toHaveBeenCalledWith('/conversations', expect.any(FormData), { timeout: 60000, onUploadProgress });
  });
});
