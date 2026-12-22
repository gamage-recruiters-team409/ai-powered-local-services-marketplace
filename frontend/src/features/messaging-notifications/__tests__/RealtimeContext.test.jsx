// @vitest-environment jsdom
import { act, cleanup, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const authState = vi.hoisted(() => ({
  user: null,
  isAuthenticated: false,
  mustChangePassword: false,
}));

vi.mock('../../auth', () => ({
  useAuth: () => authState,
}));

vi.mock('../../../shared/services/tokenStore', () => ({
  default: {
    getAccessToken: vi.fn(() => 'access-token'),
    hasRefreshToken: vi.fn(() => true),
  },
}));

vi.mock('../../../shared/services/apiClient', () => ({
  refreshSession: vi.fn(),
}));

import { ToastProvider } from '../../../shared/components/feedback';
import { RealtimeProvider } from '../context/RealtimeContext';
import {
  __resetRealtimeClientForTests,
  __setClientFactoryForTests,
  registerOpenConversation,
} from '../services/realtimeClient';

function installFakeClient() {
  const clients = [];
  __setClientFactoryForTests((config) => {
    const subs = new Map();
    const client = {
      config,
      connectHeaders: {},
      active: false,
      connected: false,
      activate: vi.fn(() => {
        client.active = true;
      }),
      deactivate: vi.fn(() => {
        client.active = false;
        client.connected = false;
        return Promise.resolve();
      }),
      subscribe: vi.fn((destination, callback) => {
        const sub = { destination, callback, unsubscribe: vi.fn() };
        subs.set(destination, sub);
        return sub;
      }),
      async triggerConnect() {
        await config.beforeConnect?.();
        client.connected = true;
        config.onConnect?.({});
      },
      pushMessage(msg) {
        subs.get('/user/queue/messages')?.callback?.({ body: JSON.stringify(msg) });
      },
    };
    clients.push(client);
    return client;
  });
  return clients;
}

describe('RealtimeProvider', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    __resetRealtimeClientForTests();
    authState.user = null;
    authState.isAuthenticated = false;
    authState.mustChangePassword = false;
    Object.defineProperty(navigator, 'onLine', { configurable: true, value: true });
  });

  afterEach(() => {
    cleanup();
    __resetRealtimeClientForTests();
  });

  it('connects on login, displays ConnectionBanner while reconnecting, and resets on logout', async () => {
    const clients = installFakeClient();
    const { rerender } = render(
      <ToastProvider>
        <RealtimeProvider>
          <div>App body</div>
        </RealtimeProvider>
      </ToastProvider>,
    );
    expect(clients).toHaveLength(0);

    authState.user = { id: 'user-1', role: 'CUSTOMER' };
    authState.isAuthenticated = true;
    rerender(
      <ToastProvider>
        <RealtimeProvider>
          <div>App body</div>
        </RealtimeProvider>
      </ToastProvider>,
    );
    expect(clients).toHaveLength(1);

    await act(async () => {
      await clients[0].triggerConnect();
    });
    expect(screen.queryByText('Connection lost, reconnecting...')).toBeNull();

    await act(async () => {
      clients[0].config.onWebSocketClose?.({});
    });
    expect(screen.getByText('Connection lost, reconnecting...')).toBeTruthy();

    authState.user = null;
    authState.isAuthenticated = false;
    rerender(
      <ToastProvider>
        <RealtimeProvider>
          <div>App body</div>
        </RealtimeProvider>
      </ToastProvider>,
    );
    expect(clients[0].deactivate).toHaveBeenCalledTimes(1);
    expect(screen.queryByText('Connection lost, reconnecting...')).toBeNull();
  });

  it('shows a toast only for incoming messages in conversations that are not open', async () => {
    const clients = installFakeClient();
    authState.user = { id: 'user-1', role: 'PROVIDER' };
    authState.isAuthenticated = true;

    render(
      <ToastProvider>
        <RealtimeProvider>
          <div>App body</div>
        </RealtimeProvider>
      </ToastProvider>,
    );

    await act(async () => {
      await clients[0].triggerConnect();
    });

    const unregisterOpen = registerOpenConversation({ bookingId: 'booking-open', conversationId: 'conv-open' });

    await act(async () => {
      clients[0].pushMessage({
        id: 'm-open',
        bookingId: 'booking-open',
        conversationId: 'conv-open',
        senderId: 'cust-1',
        body: 'In open chat',
        status: 'VISIBLE',
      });
    });
    expect(screen.queryByText('In open chat')).toBeNull();

    await act(async () => {
      clients[0].pushMessage({
        id: 'm-closed',
        bookingId: 'booking-12345',
        conversationId: 'conv-closed',
        senderId: 'cust-1',
        body: 'Please confirm arrival',
        status: 'VISIBLE',
      });
    });
    expect(await screen.findByText('New message · Booking #BK-2345')).toBeTruthy();
    expect(screen.getByText('Please confirm arrival')).toBeTruthy();

    unregisterOpen();
  });
});
