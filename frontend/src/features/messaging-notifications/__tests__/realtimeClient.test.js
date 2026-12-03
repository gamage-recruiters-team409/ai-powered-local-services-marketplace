// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const refreshMock = vi.hoisted(() => ({ refreshSession: vi.fn() }));

vi.mock('../../../shared/services/apiClient', () => ({
  refreshSession: refreshMock.refreshSession,
}));

vi.mock('../../../shared/services/tokenStore', () => ({
  default: {
    getAccessToken: vi.fn(),
    hasRefreshToken: vi.fn(),
  },
}));

import tokenStore from '../../../shared/services/tokenStore';
import {
  __resetRealtimeClientForTests,
  __setClientFactoryForTests,
  buildWebSocketUrl,
  connectSession,
  getRealtimeSnapshot,
  isConversationOpen,
  isTokenExpiringSoon,
  registerOpenConversation,
  resetSession,
  retryConnection,
  subscribeMessages,
  subscribeNotifications,
  subscribeStatus,
} from '../services/realtimeClient';

function makeJwtWithExp(expSeconds) {
  const header = btoa(JSON.stringify({ alg: 'HS256', typ: 'JWT' })).replace(/=/g, '');
  const payload = btoa(JSON.stringify({ sub: 'user-1', exp: expSeconds })).replace(/=/g, '');
  return `${header}.${payload}.sig`;
}

function createFakeStompHarness() {
  const clients = [];
  __setClientFactoryForTests((config) => {
    const subs = new Map();
    const instance = {
      config,
      connectHeaders: {},
      active: false,
      connected: false,
      subscriptions: subs,
      activate: vi.fn(() => {
        instance.active = true;
      }),
      deactivate: vi.fn(() => {
        instance.active = false;
        instance.connected = false;
        return Promise.resolve();
      }),
      subscribe: vi.fn((destination, callback) => {
        const sub = { destination, callback, unsubscribe: vi.fn(() => subs.delete(destination)) };
        subs.set(destination, sub);
        return sub;
      }),
      async triggerConnect() {
        if (typeof config.beforeConnect === 'function') {
          await config.beforeConnect();
        }
        instance.connected = true;
        config.onConnect?.({});
      },
      emitFrame(destination, bodyObj) {
        const sub = subs.get(destination);
        sub?.callback?.({ body: typeof bodyObj === 'string' ? bodyObj : JSON.stringify(bodyObj) });
      },
    };
    clients.push(instance);
    return instance;
  });
  return clients;
}

describe('realtimeClient', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    vi.stubEnv('VITE_API_BASE_URL', 'http://localhost:8080/api/v1');
    vi.stubEnv('VITE_WS_URL', '');
    __resetRealtimeClientForTests();
    tokenStore.getAccessToken.mockReturnValue('access-token-1');
    tokenStore.hasRefreshToken.mockReturnValue(true);
    Object.defineProperty(navigator, 'onLine', { configurable: true, value: true });
  });

  afterEach(() => {
    __resetRealtimeClientForTests();
    vi.unstubAllEnvs();
  });

  it('derives ws and wss URLs without SockJS path suffixes', () => {
    expect(buildWebSocketUrl()).toBe('ws://localhost:8080/ws');
    vi.stubEnv('VITE_API_BASE_URL', 'http://localhost:8081/api/v1');
    expect(buildWebSocketUrl()).toBe('ws://localhost:8081/ws');
    expect(buildWebSocketUrl('http://localhost:8080/api/v1', '')).toBe('ws://localhost:8080/ws');
    expect(buildWebSocketUrl('https://api.localserve.lk/api/v1', '')).toBe('wss://api.localserve.lk/ws');
    expect(buildWebSocketUrl('http://localhost:8080/api/v1', 'wss://ws.custom.lk/ws')).toBe('wss://ws.custom.lk/ws');
  });

  it('opens a single STOMP connection per login session and subscribes to user queues', async () => {
    const clients = createFakeStompHarness();

    connectSession('user-1');
    connectSession('user-1');
    expect(clients).toHaveLength(1);
    expect(clients[0].config.brokerURL).toBe('ws://localhost:8080/ws');
    expect(clients[0].activate).toHaveBeenCalledTimes(1);

    await clients[0].triggerConnect();

    expect(clients[0].connectHeaders.Authorization).toBe('Bearer access-token-1');
    expect(getRealtimeSnapshot()).toMatchObject({
      sessionId: 'user-1',
      status: 'connected',
      connected: true,
      bannerStatus: 'online',
    });
    expect(clients[0].subscribe).toHaveBeenCalledWith('/user/queue/messages', expect.any(Function));
    expect(clients[0].subscribe).toHaveBeenCalledWith('/user/queue/notifications', expect.any(Function));
  });

  it('refreshes expiring or rejected tokens before reconnecting', async () => {
    const clients = createFakeStompHarness();
    const expiredJwt = makeJwtWithExp(Math.floor(Date.now() / 1000) - 60);
    expect(isTokenExpiringSoon(expiredJwt)).toBe(true);
    expect(isTokenExpiringSoon('plain-test-token')).toBe(false);

    tokenStore.getAccessToken
      .mockReturnValueOnce(expiredJwt)
      .mockReturnValueOnce('fresh-access-token');
    refreshMock.refreshSession.mockResolvedValue({ accessToken: 'fresh-access-token' });

    connectSession('user-1');
    await clients[0].triggerConnect();

    expect(refreshMock.refreshSession).toHaveBeenCalledTimes(1);
    expect(clients[0].connectHeaders.Authorization).toBe('Bearer fresh-access-token');

    clients[0].config.onStompError?.({ headers: { message: 'Token expired' } });
    expect(getRealtimeSnapshot()).toMatchObject({ status: 'reconnecting', connected: false, bannerStatus: 'reconnecting' });

    tokenStore.getAccessToken.mockReturnValue('refreshed-after-stomp-error');
    await clients[0].triggerConnect();

    expect(refreshMock.refreshSession).toHaveBeenCalledTimes(2);
    expect(clients[0].connectHeaders.Authorization).toBe('Bearer refreshed-after-stomp-error');
  });

  it('schedules and completes a bounded retry after a transient pre-connect refresh failure', async () => {
    vi.useFakeTimers();
    const clients = createFakeStompHarness();
    const expiredJwt = makeJwtWithExp(Math.floor(Date.now() / 1000) - 60);
    tokenStore.getAccessToken.mockReturnValue(expiredJwt);
    refreshMock.refreshSession
      .mockRejectedValueOnce(new Error('Network unavailable'))
      .mockImplementationOnce(async () => {
        tokenStore.getAccessToken.mockReturnValue('recovered-access-token');
        return { accessToken: 'recovered-access-token' };
      });

    connectSession('user-1');
    await expect(clients[0].triggerConnect()).rejects.toThrow('Network unavailable');
    expect(getRealtimeSnapshot()).toMatchObject({ status: 'reconnecting', connected: false });

    await vi.advanceTimersByTimeAsync(1000);
    expect(refreshMock.refreshSession).toHaveBeenCalledTimes(2);
    expect(clients[0].activate).toHaveBeenCalledTimes(2);

    await clients[0].triggerConnect();
    expect(clients[0].connectHeaders.Authorization).toBe('Bearer recovered-access-token');
    expect(clients[0].subscribe).toHaveBeenCalledTimes(2);
    vi.useRealTimers();
  });

  it('stops scheduled recovery for terminal authentication failure and logout', async () => {
    vi.useFakeTimers();
    const clients = createFakeStompHarness();
    const expiredJwt = makeJwtWithExp(Math.floor(Date.now() / 1000) - 60);
    tokenStore.getAccessToken.mockReturnValue(expiredJwt);
    refreshMock.refreshSession.mockRejectedValue({ response: { status: 401 } });

    connectSession('user-1');
    await expect(clients[0].triggerConnect()).rejects.toMatchObject({ response: { status: 401 } });
    expect(getRealtimeSnapshot().status).toBe('idle');
    await vi.advanceTimersByTimeAsync(60000);
    expect(refreshMock.refreshSession).toHaveBeenCalledTimes(1);

    refreshMock.refreshSession.mockReset().mockRejectedValue(new Error('Temporary outage'));
    connectSession('user-2');
    await expect(clients[1].triggerConnect()).rejects.toThrow('Temporary outage');
    resetSession();
    await vi.advanceTimersByTimeAsync(60000);
    expect(refreshMock.refreshSession).toHaveBeenCalledTimes(1);

    vi.useRealTimers();
  });

  it('exposes polling fallback after bounded recovery is exhausted and allows manual retry', async () => {
    vi.useFakeTimers();
    const clients = createFakeStompHarness();
    const expiredJwt = makeJwtWithExp(Math.floor(Date.now() / 1000) - 60);
    tokenStore.getAccessToken.mockReturnValue(expiredJwt);
    refreshMock.refreshSession.mockRejectedValue(new Error('Temporary outage'));

    connectSession('user-1');
    await expect(clients[0].triggerConnect()).rejects.toThrow('Temporary outage');
    await vi.advanceTimersByTimeAsync(63000);

    expect(getRealtimeSnapshot()).toMatchObject({
      sessionId: 'user-1',
      status: 'degraded',
      connected: false,
      bannerStatus: 'degraded',
    });

    tokenStore.getAccessToken.mockReturnValue('recovered-access-token');
    refreshMock.refreshSession.mockResolvedValue({ accessToken: 'recovered-access-token' });
    retryConnection();
    await vi.advanceTimersByTimeAsync(0);

    expect(getRealtimeSnapshot().status).toBe('reconnecting');
    expect(clients[0].activate).toHaveBeenCalledTimes(2);
    vi.useRealTimers();
  });

  it('dispatches parsed messages and notifications and ignores malformed JSON frames', async () => {
    const clients = createFakeStompHarness();
    const onMsg = vi.fn();
    const onNotif = vi.fn();
    const unsubMsg = subscribeMessages(onMsg);
    const unsubNotif = subscribeNotifications(onNotif);

    connectSession('user-1');
    await clients[0].triggerConnect();

    clients[0].emitFrame('/user/queue/messages', { id: 'm1', body: 'Hello' });
    clients[0].emitFrame('/user/queue/messages', '{not-valid-json');
    clients[0].emitFrame('/user/queue/notifications', { id: 'n1', type: 'NEW_MESSAGE' });

    expect(onMsg).toHaveBeenCalledTimes(1);
    expect(onMsg).toHaveBeenCalledWith({ id: 'm1', body: 'Hello' });
    expect(onNotif).toHaveBeenCalledTimes(1);
    expect(onNotif).toHaveBeenCalledWith({ id: 'n1', type: 'NEW_MESSAGE' });

    unsubMsg();
    unsubNotif();
  });

  it('resets socket, open conversations, and status cleanly on logout and user identity change', async () => {
    const clients = createFakeStompHarness();
    const statusListener = vi.fn();
    const unsubStatus = subscribeStatus(statusListener);
    const unregOpen = registerOpenConversation({ bookingId: 'b-1', conversationId: 'c-1' });
    expect(isConversationOpen('b-1', 'c-1')).toBe(true);

    connectSession('user-1');
    await clients[0].triggerConnect();

    connectSession('user-2');
    expect(clients[0].deactivate).toHaveBeenCalledTimes(1);
    expect(clients).toHaveLength(2);
    expect(isConversationOpen('b-1', 'c-1')).toBe(false);

    // Stale close event from user-1's client must not alter user-2's state.
    clients[0].config.onWebSocketClose?.({});
    expect(getRealtimeSnapshot().sessionId).toBe('user-2');

    resetSession();
    expect(clients[1].deactivate).toHaveBeenCalledTimes(1);
    expect(getRealtimeSnapshot()).toEqual({
      sessionId: null,
      status: 'idle',
      connected: false,
      bannerStatus: 'online',
    });

    unregOpen();
    unsubStatus();
  });
});
