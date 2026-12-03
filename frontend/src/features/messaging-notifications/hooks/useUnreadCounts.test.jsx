// @vitest-environment jsdom
import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ user: { id: 'customer-a' } }));

vi.mock('../../../shared/services/apiClient', () => ({
  default: { get: vi.fn() },
}));

vi.mock('../../../shared/services/tokenStore', () => ({
  default: { getAccessToken: vi.fn(), hasRefreshToken: vi.fn(() => true) },
}));

vi.mock('../../auth', () => ({ useAuth: () => auth }));

import apiClient from '../../../shared/services/apiClient';
import tokenStore from '../../../shared/services/tokenStore';
import {
  __resetRealtimeClientForTests,
  __setClientFactoryForTests,
  connectSession,
  resetSession,
} from '../services/realtimeClient';
import {
  __resetUnreadStoreForTests,
  formatBadgeCount,
  useUnreadCounts,
} from './useUnreadCounts';

function notificationPage(totalElements, content = []) {
  return { data: { content, totalElements, page: 0, size: 50, totalPages: 1 } };
}

function setVisibilityState(value) {
  Object.defineProperty(document, 'visibilityState', { configurable: true, value });
}

describe('useUnreadCounts', () => {
  beforeEach(() => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    vi.clearAllMocks();
    __resetRealtimeClientForTests();
    __resetUnreadStoreForTests();
    setVisibilityState('visible');
    tokenStore.getAccessToken.mockReturnValue('access-token');
    auth.user = { id: 'customer-a' };
  });

  afterEach(() => {
    cleanup();
    __resetUnreadStoreForTests();
    __resetRealtimeClientForTests();
    vi.useRealTimers();
  });

  it('sets notification and message counts from the first poll', async () => {
    apiClient.get.mockResolvedValue(notificationPage(51, [
      { type: 'NEW_MESSAGE' },
      { type: 'BOOKING_CONFIRMED' },
      { type: 'NEW_MESSAGE' },
    ]));

    const { result } = renderHook(() => useUnreadCounts());

    await waitFor(() => expect(result.current.ready).toBe(true));
    expect(result.current.notificationCount).toBe(51);
    expect(result.current.messageCount).toBe(2);
    expect(result.current.messageCountCapped).toBe(true);
    expect(apiClient.get).toHaveBeenCalledWith('/notifications', {
      params: { page: 0, size: 50, unread: 'true' },
    });
  });

  it('polls again after thirty seconds', async () => {
    apiClient.get.mockResolvedValue(notificationPage(1));
    renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    await act(async () => {
      vi.advanceTimersByTime(30000);
      await Promise.resolve();
    });

    expect(apiClient.get).toHaveBeenCalledTimes(2);
  });

  it('skips hidden-tab polling and polls immediately when the tab becomes visible', async () => {
    apiClient.get.mockResolvedValue(notificationPage(1));
    renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    setVisibilityState('hidden');
    await act(async () => {
      vi.advanceTimersByTime(30000);
      await Promise.resolve();
    });
    expect(apiClient.get).toHaveBeenCalledTimes(1);

    setVisibilityState('visible');
    await act(async () => {
      document.dispatchEvent(new Event('visibilitychange'));
      await Promise.resolve();
    });
    expect(apiClient.get).toHaveBeenCalledTimes(2);
  });

  it('shares one request per polling tick across hook instances', async () => {
    apiClient.get.mockResolvedValue(notificationPage(1));
    const first = renderHook(() => useUnreadCounts());
    const second = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    await act(async () => {
      vi.advanceTimersByTime(30000);
      await Promise.resolve();
    });

    expect(apiClient.get).toHaveBeenCalledTimes(2);
    first.unmount();
    second.unmount();
  });

  it('does not request counts without an access token', () => {
    tokenStore.getAccessToken.mockReturnValue(null);

    const { result } = renderHook(() => useUnreadCounts());

    expect(apiClient.get).not.toHaveBeenCalled();
    expect(result.current).toMatchObject({
      notificationCount: 0,
      messageCount: 0,
      messageCountCapped: false,
      ready: false,
    });
  });

  it('keeps the previous counts when the API request fails', async () => {
    apiClient.get
      .mockResolvedValueOnce(notificationPage(4, [{ type: 'NEW_MESSAGE' }]))
      .mockRejectedValueOnce(new Error('Network unavailable'));
    const { result } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(result.current.ready).toBe(true));

    await act(async () => {
      vi.advanceTimersByTime(30000);
      await Promise.resolve();
    });

    expect(result.current).toMatchObject({
      notificationCount: 4,
      messageCount: 1,
      messageCountCapped: false,
      ready: true,
    });
  });

  it('stops polling after the last hook instance unmounts', async () => {
    apiClient.get.mockResolvedValue(notificationPage(1));
    const first = renderHook(() => useUnreadCounts());
    const second = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    first.unmount();
    await act(async () => {
      vi.advanceTimersByTime(30000);
      await Promise.resolve();
    });
    expect(apiClient.get).toHaveBeenCalledTimes(2);

    second.unmount();
    await act(async () => {
      vi.advanceTimersByTime(30000);
      await Promise.resolve();
    });
    expect(apiClient.get).toHaveBeenCalledTimes(2);
  });

  it('refreshes counts immediately when requested', async () => {
    apiClient.get.mockResolvedValue(notificationPage(1));
    const { result } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    await act(async () => {
      await result.current.refresh();
    });

    expect(apiClient.get).toHaveBeenCalledTimes(2);
  });

  it('drops a previous customer response after logout and account switch', async () => {
    let resolvePrevious;
    let resolveCurrent;
    apiClient.get
      .mockImplementationOnce(() => new Promise((resolve) => { resolvePrevious = resolve; }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveCurrent = resolve; }));
    const { result, rerender } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    await act(async () => {
      auth.user = null;
      rerender();
      auth.user = { id: 'customer-b' };
      rerender();
    });
    await act(async () => {
      vi.advanceTimersByTime(200);
      await Promise.resolve();
    });
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(2));
    await act(async () => {
      resolveCurrent(notificationPage(2, [{ type: 'NEW_MESSAGE' }]));
    });
    expect(result.current.notificationCount).toBe(2);
    expect(result.current.messageCount).toBe(1);

    await act(async () => {
      resolvePrevious(notificationPage(99, Array.from({ length: 50 }, () => ({ type: 'NEW_MESSAGE' }))));
    });
    expect(result.current.notificationCount).toBe(2);
    expect(result.current.messageCount).toBe(1);
  });

  it('ignores a rejected stale poll after an account switch', async () => {
    let rejectPrevious;
    apiClient.get
      .mockImplementationOnce(() => new Promise((_, reject) => { rejectPrevious = reject; }))
      .mockResolvedValueOnce(notificationPage(3, [{ type: 'NEW_MESSAGE' }]));
    const { result, rerender } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    await act(async () => {
      auth.user = { id: 'customer-b' };
      rerender();
    });
    await waitFor(() => expect(result.current.notificationCount).toBe(3));
    await act(async () => { rejectPrevious(new Error('old session failed')); });

    expect(result.current.notificationCount).toBe(3);
    expect(result.current.messageCount).toBe(1);
  });

  it('ignores a refresh callback captured by a previous customer session', async () => {
    apiClient.get
      .mockResolvedValueOnce(notificationPage(1, [{ type: 'NEW_MESSAGE' }]))
      .mockResolvedValueOnce(notificationPage(2, [{ type: 'NEW_MESSAGE' }]));
    const { result, rerender } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(result.current.notificationCount).toBe(1));
    const staleRefresh = result.current.refresh;

    await act(async () => {
      auth.user = { id: 'customer-b' };
      rerender();
    });
    await waitFor(() => expect(result.current.notificationCount).toBe(2));
    const requestCount = apiClient.get.mock.calls.length;

    await act(async () => {
      await staleRefresh();
    });

    expect(apiClient.get).toHaveBeenCalledTimes(requestCount);
    expect(result.current.notificationCount).toBe(2);
    expect(result.current.messageCount).toBe(1);
  });

  it('increments unread counts from real-time notifications, deduplicates by id, slows polling while connected, and resets on logout', async () => {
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
        pushNotification(notif) { subs.get('/user/queue/notifications')?.({ body: JSON.stringify(notif) }); },
      };
      return client;
    });

    apiClient.get.mockResolvedValue(notificationPage(1, [{ id: 'n1', type: 'BOOKING_CONFIRMED', read: false }]));
    const { result, rerender } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(result.current.ready).toBe(true));
    expect(result.current.notificationCount).toBe(1);
    expect(result.current.messageCount).toBe(0);

    connectSession('customer-a');
    await act(async () => {
      await client.triggerConnect();
    });

    // Duplicate of polled n1 is ignored; new n2 increments counts once
    await act(async () => {
      client.pushNotification({ id: 'n1', type: 'BOOKING_CONFIRMED', read: false });
      client.pushNotification({ id: 'n2', type: 'NEW_MESSAGE', read: false });
      client.pushNotification({ id: 'n2', type: 'NEW_MESSAGE', read: false });
    });
    expect(result.current.notificationCount).toBe(2);
    expect(result.current.messageCount).toBe(1);

    // Connected polling does not fire at 30000 ms
    const callsAfterConnect = apiClient.get.mock.calls.length;
    await act(async () => { vi.advanceTimersByTime(30000); await Promise.resolve(); });
    expect(apiClient.get).toHaveBeenCalledTimes(callsAfterConnect);

    // Logout resets unread state and socket
    await act(async () => {
      resetSession();
      auth.user = null;
      rerender();
    });
    expect(result.current.notificationCount).toBe(0);
    expect(result.current.messageCount).toBe(0);
    expect(result.current.ready).toBe(false);
  });

  it('keeps the server total authoritative and reconciles a push received during a paginated poll', async () => {
    let resolveFirstPoll;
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
        pushNotification(notif) { subs.get('/user/queue/notifications')?.({ body: JSON.stringify(notif) }); },
      };
      return client;
    });
    apiClient.get
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFirstPoll = resolve; }))
      .mockResolvedValueOnce(notificationPage(61, []));

    const { result } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));

    connectSession('customer-a');
    await act(async () => { await client.triggerConnect(); });
    await act(async () => {
      client.pushNotification({ id: 'pushed-after-snapshot', type: 'NEW_MESSAGE', read: false });
      resolveFirstPoll(notificationPage(60, Array.from({ length: 50 }, (_, index) => ({
        id: `existing-${index}`,
        type: 'BOOKING_CONFIRMED',
        read: false,
      }))));
    });

    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(result.current.notificationCount).toBe(61));
    expect(result.current.messageCount).toBe(0);
    expect(result.current.messageCountCapped).toBe(true);
  });

  it('queues one further reconciliation when a second push arrives during reconciliation', async () => {
    let resolveInitial;
    let resolveFirstReconciliation;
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
        pushNotification(notif) { subs.get('/user/queue/notifications')?.({ body: JSON.stringify(notif) }); },
      };
      return client;
    });
    apiClient.get
      .mockImplementationOnce(() => new Promise((resolve) => { resolveInitial = resolve; }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFirstReconciliation = resolve; }))
      .mockResolvedValueOnce(notificationPage(62, []));

    const { result } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));
    connectSession('customer-a');
    await act(async () => { await client.triggerConnect(); });

    await act(async () => {
      client.pushNotification({ id: 'push-1', type: 'BOOKING_CONFIRMED', read: false });
      resolveInitial(notificationPage(60, []));
    });
    await act(async () => { vi.advanceTimersByTime(200); await Promise.resolve(); });
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(2));

    await act(async () => {
      client.pushNotification({ id: 'push-2', type: 'BOOKING_CONFIRMED', read: false });
      // This older snapshot must not be the final state after push-2.
      resolveFirstReconciliation(notificationPage(61, []));
    });
    await act(async () => { vi.advanceTimersByTime(200); await Promise.resolve(); });
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(3));
    await waitFor(() => expect(result.current.notificationCount).toBe(62));
  });

  it('uses a cooldown refresh when a push arrives during the final reconciliation pass', async () => {
    let resolveInitial;
    let resolveFirstReconciliation;
    let resolveFinalReconciliation;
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
        pushNotification(notif) { subs.get('/user/queue/notifications')?.({ body: JSON.stringify(notif) }); },
      };
      return client;
    });
    apiClient.get
      .mockImplementationOnce(() => new Promise((resolve) => { resolveInitial = resolve; }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFirstReconciliation = resolve; }))
      .mockImplementationOnce(() => new Promise((resolve) => { resolveFinalReconciliation = resolve; }))
      .mockResolvedValueOnce(notificationPage(63, []));

    const { result } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));
    connectSession('customer-a');
    await act(async () => { await client.triggerConnect(); });

    await act(async () => {
      client.pushNotification({ id: 'push-1', type: 'BOOKING_CONFIRMED', read: false });
      resolveInitial(notificationPage(60, []));
    });
    await act(async () => { vi.advanceTimersByTime(200); await Promise.resolve(); });
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(2));

    await act(async () => {
      client.pushNotification({ id: 'push-2', type: 'BOOKING_CONFIRMED', read: false });
      resolveFirstReconciliation(notificationPage(61, []));
    });
    await act(async () => { vi.advanceTimersByTime(200); await Promise.resolve(); });
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(3));

    await act(async () => {
      client.pushNotification({ id: 'push-3', type: 'BOOKING_CONFIRMED', read: false });
      // The final normal reconciliation is stale; the cooldown snapshot must win.
      resolveFinalReconciliation(notificationPage(62, []));
    });
    await act(async () => { vi.advanceTimersByTime(999); await Promise.resolve(); });
    expect(apiClient.get).toHaveBeenCalledTimes(3);
    await act(async () => { vi.advanceTimersByTime(1); await Promise.resolve(); });
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(4));
    await waitFor(() => expect(result.current.notificationCount).toBe(63));
  });

  it('cancels a pending reconciliation on logout or account switch', async () => {
    let resolveInitial;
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
        pushNotification(notif) { subs.get('/user/queue/notifications')?.({ body: JSON.stringify(notif) }); },
      };
      return client;
    });
    apiClient.get.mockImplementationOnce(() => new Promise((resolve) => { resolveInitial = resolve; }));
    const { rerender } = renderHook(() => useUnreadCounts());
    await waitFor(() => expect(apiClient.get).toHaveBeenCalledTimes(1));
    connectSession('customer-a');
    await act(async () => { await client.triggerConnect(); });
    await act(async () => {
      client.pushNotification({ id: 'push-before-switch', type: 'BOOKING_CONFIRMED', read: false });
      resolveInitial(notificationPage(10, []));
      auth.user = { id: 'customer-b' };
      rerender();
    });
    await act(async () => { vi.advanceTimersByTime(500); await Promise.resolve(); });
    expect(apiClient.get).toHaveBeenCalledTimes(2); // account B's initial poll only
  });
});

describe('formatBadgeCount', () => {
  it('formats zero, ordinary, capped, and large counts', () => {
    expect(formatBadgeCount(0, false)).toBe('');
    expect(formatBadgeCount(5, false)).toBe('5');
    expect(formatBadgeCount(99, false)).toBe('99');
    expect(formatBadgeCount(120, false)).toBe('99+');
    expect(formatBadgeCount(5, true)).toBe('5+');
  });
});
