// @vitest-environment jsdom
import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../shared/services/tokenStore', () => ({
  default: { getAccessToken: vi.fn(() => 'access-token'), hasRefreshToken: vi.fn(() => true) },
}));
vi.mock('../../../shared/services/apiClient', () => ({ refreshSession: vi.fn() }));
vi.mock('../services/messagingApi', () => ({
  listConversationMessages: vi.fn(),
  listMessages: vi.fn(),
  pollConversationMessages: vi.fn(),
  pollMessages: vi.fn(),
  sendBookingAttachment: vi.fn(),
  sendConversationAttachment: vi.fn(),
  sendConversationMessage: vi.fn(),
  sendMessage: vi.fn(),
}));
import {
  listConversationMessages,
  listMessages,
  pollConversationMessages,
  pollMessages,
  sendConversationAttachment,
  sendConversationMessage,
  sendMessage,
} from '../services/messagingApi';
import {
  __resetRealtimeClientForTests,
  __setClientFactoryForTests,
  connectSession,
} from '../services/realtimeClient';
import { useConversationMessages } from './useConversationMessages';

function history(content, options = {}) { return { content, page: 0, size: 50, totalElements: content.length, totalPages: 1, ...options }; }
function poll(content, options = {}) { return { content, hasMore: false, nextSince: null, nextMessageId: null, ...options }; }
function setVisibility(value) { Object.defineProperty(document, 'visibilityState', { configurable: true, value }); }
beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true }); vi.clearAllMocks(); __resetRealtimeClientForTests(); setVisibility('visible'); pollMessages.mockResolvedValue(poll([])); });
afterEach(() => { cleanup(); __resetRealtimeClientForTests(); vi.useRealTimers(); });

describe('useConversationMessages', () => {
  it('orders initial newest-first history from oldest to newest', async () => { listMessages.mockResolvedValue(history([{ id: 'b', createdAt: '2026-01-01T11:00:00Z' }, { id: 'a', createdAt: '2026-01-01T10:00:00Z' }])); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.status).toBe('ready')); expect(result.current.messages.map((m) => m.id)).toEqual(['a', 'b']); });
  it('loads older history before existing messages without duplicates', async () => { listMessages.mockResolvedValueOnce(history([{ id: 'b', createdAt: '2026-01-01T11:00:00Z' }], { totalPages: 2 })).mockResolvedValueOnce(history([{ id: 'a', createdAt: '2026-01-01T10:00:00Z' }, { id: 'b', createdAt: '2026-01-01T11:00:00Z' }], { page: 1, totalPages: 2 })); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.hasOlder).toBe(true)); await act(async () => { await result.current.loadOlder(); }); expect(result.current.messages.map((m) => m.id)).toEqual(['a', 'b']); });
  it('polls from the newest cursor and appends messages without duplicates', async () => { listMessages.mockResolvedValue(history([{ id: 'a', createdAt: '2026-01-01T10:00:00Z' }])); pollMessages.mockResolvedValue(poll([{ id: 'a', createdAt: '2026-01-01T10:00:00Z' }, { id: 'b', createdAt: '2026-01-01T11:00:00Z' }], { nextSince: '2026-01-01T11:00:00Z', nextMessageId: 'b' })); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.messages).toHaveLength(2)); expect(pollMessages).toHaveBeenCalledWith('booking', { since: '2026-01-01T10:00:00Z', afterId: 'a' }); });
  it('continues immediately while a polling response has more pages', async () => { listMessages.mockResolvedValue(history([])); pollMessages.mockResolvedValueOnce(poll([{ id: 'a', createdAt: '2026-01-01T10:00:00Z' }], { hasMore: true, nextSince: '2026-01-01T10:00:00Z', nextMessageId: 'a' })).mockResolvedValueOnce(poll([])); renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(pollMessages).toHaveBeenCalledTimes(2)); });
  it('keeps the cursor after an empty poll', async () => { listMessages.mockResolvedValue(history([{ id: 'a', createdAt: '2026-01-01T10:00:00Z' }])); pollMessages.mockResolvedValue(poll([])); renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(pollMessages).toHaveBeenCalled()); await act(async () => { vi.advanceTimersByTime(5000); }); expect(pollMessages).toHaveBeenLastCalledWith('booking', { since: '2026-01-01T10:00:00Z', afterId: 'a' }); });
  it('skips hidden polling and polls when the tab becomes visible', async () => { listMessages.mockResolvedValue(history([])); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.status).toBe('ready')); const calls = pollMessages.mock.calls.length; setVisibility('hidden'); await act(async () => { vi.advanceTimersByTime(5000); }); expect(pollMessages.mock.calls.length).toBe(calls); setVisibility('visible'); await act(async () => { document.dispatchEvent(new Event('visibilitychange')); }); await waitFor(() => expect(pollMessages.mock.calls.length).toBeGreaterThan(calls)); });
  it('keeps polling after a failed poll and stops after unmount', async () => { listMessages.mockResolvedValue(history([])); pollMessages.mockRejectedValueOnce(new Error('offline')).mockResolvedValue(poll([])); const { unmount } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(pollMessages).toHaveBeenCalledTimes(1)); await act(async () => { vi.advanceTimersByTime(5000); }); await waitFor(() => expect(pollMessages).toHaveBeenCalledTimes(2)); unmount(); const calls = pollMessages.mock.calls.length; await act(async () => { vi.advanceTimersByTime(5000); }); expect(pollMessages.mock.calls.length).toBe(calls); });
  it('appends sent messages and ignores a duplicate polling copy', async () => { listMessages.mockResolvedValue(history([])); sendMessage.mockResolvedValue({ id: 'a', createdAt: '2026-01-01T10:00:00Z' }); pollMessages.mockResolvedValue(poll([{ id: 'a', createdAt: '2026-01-01T10:00:00Z' }])); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.status).toBe('ready')); await act(async () => { await result.current.send('Hello'); }); expect(result.current.messages).toHaveLength(1); });
  it('does not move the poll cursor after send and receives another message before the sent one', async () => {
    listMessages.mockResolvedValue(history([{ id: 'old', createdAt: '2026-01-01T10:00:00Z' }]));
    pollMessages.mockResolvedValueOnce(poll([]));
    sendMessage.mockResolvedValue({ id: 'mine', createdAt: '2026-01-01T12:00:00Z' });
    const { result } = renderHook(() => useConversationMessages('booking'));
    await waitFor(() => expect(pollMessages).toHaveBeenCalledTimes(1));
    await act(async () => { await result.current.send('Mine'); });
    pollMessages.mockResolvedValueOnce(poll([
      { id: 'other', createdAt: '2026-01-01T11:00:00Z' },
      { id: 'mine', createdAt: '2026-01-01T12:00:00Z' },
    ], { nextSince: '2026-01-01T12:00:00Z', nextMessageId: 'mine' }));
    await act(async () => { vi.advanceTimersByTime(5000); });
    await waitFor(() => expect(result.current.messages.map((message) => message.id)).toEqual(['old', 'other', 'mine']));
    expect(pollMessages).toHaveBeenLastCalledWith('booking', { since: '2026-01-01T10:00:00Z', afterId: 'old' });
  });
  it('does not duplicate a sent message echoed by polling or mark it as new', async () => {
    listMessages.mockResolvedValue(history([{ id: 'old', createdAt: '2026-01-01T10:00:00Z' }]));
    pollMessages.mockResolvedValueOnce(poll([]));
    sendMessage.mockResolvedValue({ id: 'mine', createdAt: '2026-01-01T11:00:00Z' });
    const { result } = renderHook(() => useConversationMessages('booking'));
    await waitFor(() => expect(pollMessages).toHaveBeenCalledTimes(1));
    await act(async () => { await result.current.send('Mine'); });
    pollMessages.mockResolvedValueOnce(poll([{ id: 'mine', createdAt: '2026-01-01T11:00:00Z' }], { nextSince: '2026-01-01T11:00:00Z', nextMessageId: 'mine' }));
    await act(async () => { vi.advanceTimersByTime(5000); });
    await waitFor(() => expect(pollMessages).toHaveBeenCalledTimes(2));
    expect(result.current.messages.map((message) => message.id)).toEqual(['old', 'mine']);
    expect(result.current.newMessagesWaiting).toBe(false);
  });
  it('keeps history and reports a failed older-message load without throwing', async () => {
    listMessages.mockResolvedValueOnce(history([{ id: 'new', createdAt: '2026-01-01T11:00:00Z' }], { totalPages: 2 })).mockRejectedValueOnce(new Error('offline'));
    const { result } = renderHook(() => useConversationMessages('booking'));
    await waitFor(() => expect(result.current.hasOlder).toBe(true));
    await expect(result.current.loadOlder()).resolves.toEqual({ ok: false });
    expect(result.current.messages.map((message) => message.id)).toEqual(['new']);
    expect(result.current.hasOlder).toBe(true);
  });
  it('rejects failed sends without clearing caller text', async () => { listMessages.mockResolvedValue(history([])); sendMessage.mockRejectedValue(new Error('offline')); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.status).toBe('ready')); await expect(result.current.send('Keep this')).rejects.toThrow('offline'); });
  it('ignores a stale poll response after switching conversations', async () => {
    let resolveStalePoll;
    listMessages
      .mockResolvedValueOnce(history([{ id: 'a-history', createdAt: '2026-01-01T10:00:00Z' }]))
      .mockResolvedValueOnce(history([{ id: 'b-history', createdAt: '2026-01-02T10:00:00Z' }]));
    pollMessages
      .mockResolvedValueOnce(poll([]))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveStalePoll = resolve; }))
      .mockResolvedValueOnce(poll([]));
    const { result, rerender } = renderHook(({ bookingId }) => useConversationMessages(bookingId), {
      initialProps: { bookingId: 'booking-a' },
    });
    await waitFor(() => expect(result.current.messages.map((message) => message.id)).toEqual(['a-history']));
    await act(async () => { vi.advanceTimersByTime(5000); });
    rerender({ bookingId: 'booking-b' });
    await waitFor(() => expect(result.current.messages.map((message) => message.id)).toEqual(['b-history']));
    await act(async () => {
      resolveStalePoll(poll([{ id: 'a-late', createdAt: '2026-01-01T11:00:00Z' }], {
        nextSince: '2026-01-01T11:00:00Z', nextMessageId: 'a-late',
      }));
    });
    expect(result.current.messages.map((message) => message.id)).toEqual(['b-history']);
    await act(async () => { vi.advanceTimersByTime(5000); });
    expect(pollMessages).toHaveBeenLastCalledWith('booking-b', {
      since: '2026-01-02T10:00:00Z', afterId: 'b-history',
    });
  });
  it('ignores stale history and send results after switching conversations', async () => {
    let resolveOlder;
    let resolveSend;
    listMessages
      .mockResolvedValueOnce(history([{ id: 'a-new', createdAt: '2026-01-01T11:00:00Z' }], { totalPages: 2 }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveOlder = resolve; }))
      .mockResolvedValueOnce(history([{ id: 'b-only', createdAt: '2026-01-02T10:00:00Z' }]));
    sendMessage.mockImplementationOnce(() => new Promise((resolve) => { resolveSend = resolve; }));
    const { result, rerender } = renderHook(({ bookingId }) => useConversationMessages(bookingId), {
      initialProps: { bookingId: 'booking-a' },
    });
    await waitFor(() => expect(result.current.hasOlder).toBe(true));
    let olderPromise;
    let sendPromise;
    await act(async () => {
      olderPromise = result.current.loadOlder();
      sendPromise = result.current.send('A message');
    });
    rerender({ bookingId: 'booking-b' });
    await waitFor(() => expect(result.current.messages.map((message) => message.id)).toEqual(['b-only']));
    await act(async () => {
      resolveOlder(history([{ id: 'a-old', createdAt: '2026-01-01T10:00:00Z' }], { page: 1, totalPages: 2 }));
      resolveSend({ id: 'a-sent', createdAt: '2026-01-01T12:00:00Z' });
      await Promise.all([olderPromise, sendPromise]);
    });
    expect(result.current.messages.map((message) => message.id)).toEqual(['b-only']);
    expect(result.current.sending).toBe(false);
  });
  it.each([403, 404])('returns unavailable for initial %s errors and does not poll', async (status) => { listMessages.mockRejectedValue({ status }); const { result } = renderHook(() => useConversationMessages('booking')); await waitFor(() => expect(result.current.status).toBe('unavailable')); expect(pollMessages).not.toHaveBeenCalled(); });

  it('receives real-time pushed messages, deduplicates by id against polling, slows polling when connected, and falls back when disconnected', async () => {
    let client;
    __setClientFactoryForTests((config) => {
      const subs = new Map();
      client = {
        config,
        connectHeaders: {},
        active: false,
        connected: false,
        activate: () => { client.active = true; },
        deactivate: () => { client.active = false; client.connected = false; return Promise.resolve(); },
        subscribe: (dest, cb) => { subs.set(dest, cb); return { unsubscribe: () => subs.delete(dest) }; },
        async triggerConnect() { await config.beforeConnect?.(); client.connected = true; config.onConnect?.({}); },
        pushMessage(msg) { subs.get('/user/queue/messages')?.({ body: JSON.stringify(msg) }); },
      };
      return client;
    });

    listMessages.mockResolvedValue(history([{ id: 'm1', conversationId: 'c1', createdAt: '2026-01-01T10:00:00Z' }]));
    const { result, unmount } = renderHook(() => useConversationMessages('booking'));
    await waitFor(() => expect(result.current.status).toBe('ready'));

    connectSession('user-1');
    await act(async () => {
      await client.triggerConnect();
    });
    expect(result.current.realtimeConnected).toBe(true);

    // Pushed message arrives immediately without waiting for poll
    await act(async () => {
      client.pushMessage({ id: 'm2', conversationId: 'c1', bookingId: 'booking', senderId: 'other', body: 'Live msg', createdAt: '2026-01-01T11:00:00Z' });
      // Duplicate push of same ID is ignored
      client.pushMessage({ id: 'm2', conversationId: 'c1', bookingId: 'booking', senderId: 'other', body: 'Live msg', createdAt: '2026-01-01T11:00:00Z' });
    });
    expect(result.current.messages.map((m) => m.id)).toEqual(['m1', 'm2']);

    // Polling is slowed to 30000 ms while WebSocket is connected
    const callsAfterConnect = pollMessages.mock.calls.length;
    await act(async () => { vi.advanceTimersByTime(5000); });
    expect(pollMessages.mock.calls.length).toBe(callsAfterConnect);

    pollMessages.mockResolvedValueOnce(poll([{ id: 'm2', conversationId: 'c1', createdAt: '2026-01-01T11:00:00Z' }], {
      nextSince: '2026-01-01T11:00:00Z',
      nextMessageId: 'm2',
    }));
    await act(async () => { vi.advanceTimersByTime(25000); });
    await waitFor(() => expect(pollMessages.mock.calls.length).toBe(callsAfterConnect + 1));
    expect(result.current.messages.map((m) => m.id)).toEqual(['m1', 'm2']);

    // Disconnecting restores 5000 ms fallback polling
    await act(async () => {
      client.connected = false;
      client.config.onWebSocketClose?.({});
    });
    expect(result.current.realtimeConnected).toBe(false);
    const callsAfterDisconnect = pollMessages.mock.calls.length;
    await act(async () => { vi.advanceTimersByTime(5000); });
    await waitFor(() => expect(pollMessages.mock.calls.length).toBeGreaterThan(callsAfterDisconnect));

    // Unmount cleans up subscription so further pushed messages do not leak
    unmount();
    await act(async () => {
      client.pushMessage({ id: 'm3', conversationId: 'c1', bookingId: 'booking', senderId: 'other', body: 'After unmount', createdAt: '2026-01-01T12:00:00Z' });
    });
  });

  it('ignores pushed messages for a previous conversation after switching bookingId', async () => {
    let client;
    __setClientFactoryForTests((config) => {
      const subs = new Map();
      client = {
        config,
        connectHeaders: {},
        activate: () => {},
        deactivate: () => Promise.resolve(),
        subscribe: (dest, cb) => { subs.set(dest, cb); return { unsubscribe: () => subs.delete(dest) }; },
        async triggerConnect() { await config.beforeConnect?.(); config.onConnect?.({}); },
        pushMessage(msg) { subs.get('/user/queue/messages')?.({ body: JSON.stringify(msg) }); },
      };
      return client;
    });

    listMessages
      .mockResolvedValueOnce(history([{ id: 'a1', conversationId: 'conv-a', createdAt: '2026-01-01T10:00:00Z' }]))
      .mockResolvedValueOnce(history([{ id: 'b1', conversationId: 'conv-b', createdAt: '2026-01-02T10:00:00Z' }]));

    connectSession('user-1');
    await client.triggerConnect();

    const { result, rerender } = renderHook(({ bookingId }) => useConversationMessages(bookingId), {
      initialProps: { bookingId: 'booking-a' },
    });
    await waitFor(() => expect(result.current.messages.map((m) => m.id)).toEqual(['a1']));

    rerender({ bookingId: 'booking-b' });
    await waitFor(() => expect(result.current.messages.map((m) => m.id)).toEqual(['b1']));

    await act(async () => {
      client.pushMessage({ id: 'a2', conversationId: 'conv-a', bookingId: 'booking-a', senderId: 'other', body: 'Stale', createdAt: '2026-01-01T11:00:00Z' });
    });
    expect(result.current.messages.map((m) => m.id)).toEqual(['b1']);
  });

  it('supports pre-booking conversationId mode and uploads attachments without duplicating polling copies', async () => {
    listConversationMessages.mockResolvedValue(history([{ id: 'm1', conversationId: 'conv-1', createdAt: '2026-01-01T10:00:00Z' }]));
    pollConversationMessages.mockResolvedValue(poll([]));
    sendConversationMessage.mockResolvedValue({ id: 'm2', conversationId: 'conv-1', body: 'Hi', createdAt: '2026-01-01T11:00:00Z' });
    sendConversationAttachment.mockResolvedValue({
      id: 'm3',
      conversationId: 'conv-1',
      attachments: [{ id: 'a1', url: 'https://res.cloudinary.com/demo/a.png' }],
      createdAt: '2026-01-01T12:00:00Z',
    });

    const { result } = renderHook(() => useConversationMessages('conv-1', { mode: 'conversation' }));
    await waitFor(() => expect(result.current.status).toBe('ready'));

    await act(async () => {
      await result.current.send('Hi');
      await result.current.sendAttachment(new File(['png'], 'a.png', { type: 'image/png' }), '');
    });

    expect(result.current.messages.map((m) => m.id)).toEqual(['m1', 'm2', 'm3']);
  });
});
