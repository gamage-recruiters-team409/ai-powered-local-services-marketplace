// @vitest-environment jsdom
import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../services/messagingApi', () => ({ listMessages: vi.fn(), pollMessages: vi.fn(), sendMessage: vi.fn() }));
import { listMessages, pollMessages, sendMessage } from '../services/messagingApi';
import { useConversationMessages } from './useConversationMessages';

function history(content, options = {}) { return { content, page: 0, size: 50, totalElements: content.length, totalPages: 1, ...options }; }
function poll(content, options = {}) { return { content, hasMore: false, nextSince: null, nextMessageId: null, ...options }; }
function setVisibility(value) { Object.defineProperty(document, 'visibilityState', { configurable: true, value }); }
beforeEach(() => { vi.useFakeTimers({ shouldAdvanceTime: true }); vi.clearAllMocks(); setVisibility('visible'); pollMessages.mockResolvedValue(poll([])); });
afterEach(() => { cleanup(); vi.useRealTimers(); });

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
});
