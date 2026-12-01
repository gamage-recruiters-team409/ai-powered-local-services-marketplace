// @vitest-environment jsdom
import { act, cleanup, renderHook, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ user: { id: 'customer-a' } }));

vi.mock('../../../shared/services/apiClient', () => ({
  default: { get: vi.fn() },
}));

vi.mock('../../../shared/services/tokenStore', () => ({
  default: { getAccessToken: vi.fn() },
}));

vi.mock('../../auth', () => ({ useAuth: () => auth }));

import apiClient from '../../../shared/services/apiClient';
import tokenStore from '../../../shared/services/tokenStore';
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
    __resetUnreadStoreForTests();
    setVisibilityState('visible');
    tokenStore.getAccessToken.mockReturnValue('access-token');
    auth.user = { id: 'customer-a' };
  });

  afterEach(() => {
    cleanup();
    __resetUnreadStoreForTests();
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
