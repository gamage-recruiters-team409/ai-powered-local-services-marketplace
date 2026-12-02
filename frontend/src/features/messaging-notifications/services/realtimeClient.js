import { Client } from '@stomp/stompjs';

import { refreshSession } from '../../../shared/services/apiClient';
import tokenStore from '../../../shared/services/tokenStore';

const MESSAGE_QUEUE = '/user/queue/messages';
const NOTIFICATION_QUEUE = '/user/queue/notifications';
const RECONNECT_DELAY_MS = 5000;
const HEARTBEAT_MS = 10000;
const TOKEN_EXPIRY_BUFFER_MS = 15000;
const DEFAULT_API_BASE_URL = 'http://localhost:8080/api/v1';

const INITIAL_STATE = Object.freeze({
  sessionId: null,
  status: 'idle',
  connected: false,
  bannerStatus: 'online',
});

let state = { ...INITIAL_STATE };
let activeSessionId = null;
let sessionVersion = 0;
let stompClient = null;
let subscriptions = [];
let needsTokenRefresh = false;
let hasEverConnected = false;
let intentionalDisconnect = false;
let onlineListenersAttached = false;

const statusListeners = new Set();
const messageListeners = new Set();
const notificationListeners = new Set();
const openConversations = new Map();

let clientFactory = (config) => new Client(config);

function isBrowserOffline() {
  return typeof navigator !== 'undefined' && navigator.onLine === false;
}

function computeBannerStatus(status, sessionId) {
  if (!sessionId) {
    return 'online';
  }
  if (isBrowserOffline() || status === 'offline') {
    return 'offline';
  }
  if (status === 'reconnecting') {
    return 'reconnecting';
  }
  return 'online';
}

function emitStatus(nextPartial) {
  const nextStatus = nextPartial.status ?? state.status;
  const nextSessionId = nextPartial.sessionId !== undefined ? nextPartial.sessionId : state.sessionId;
  const nextState = Object.freeze({
    sessionId: nextSessionId,
    status: nextStatus,
    connected: nextStatus === 'connected',
    bannerStatus: computeBannerStatus(nextStatus, nextSessionId),
  });
  if (
    state.sessionId === nextState.sessionId
    && state.status === nextState.status
    && state.connected === nextState.connected
    && state.bannerStatus === nextState.bannerStatus
  ) {
    return;
  }
  state = nextState;
  statusListeners.forEach((listener) => {
    try {
      listener();
    } catch {
      // Listener errors must never disrupt WebSocket state delivery.
    }
  });
}

function parseJsonSafe(rawBody) {
  if (!rawBody || typeof rawBody !== 'string') {
    return null;
  }
  try {
    return JSON.parse(rawBody);
  } catch {
    return null;
  }
}

function dispatchToListeners(listeners, payload) {
  if (!payload) {
    return;
  }
  listeners.forEach((listener) => {
    try {
      listener(payload);
    } catch {
      // Listener errors must never disrupt other subscribers.
    }
  });
}

function clearSubscriptions() {
  subscriptions.forEach((subscription) => {
    try {
      subscription?.unsubscribe?.();
    } catch {
      // Ignore cleanup errors during teardown.
    }
  });
  subscriptions = [];
}

function handleOffline() {
  if (activeSessionId) {
    emitStatus({ status: 'offline' });
  }
}

function handleOnline() {
  if (!activeSessionId) {
    return;
  }
  if (state.status !== 'connected') {
    emitStatus({ status: 'reconnecting' });
  }
  if (stompClient && !stompClient.active && !stompClient.connected) {
    try {
      stompClient.activate();
    } catch {
      // Reconnect timer handles subsequent retries.
    }
  }
}

function attachOnlineListeners() {
  if (onlineListenersAttached || typeof window === 'undefined') {
    return;
  }
  window.addEventListener('online', handleOnline);
  window.addEventListener('offline', handleOffline);
  onlineListenersAttached = true;
}

function detachOnlineListeners() {
  if (!onlineListenersAttached || typeof window === 'undefined') {
    return;
  }
  window.removeEventListener('online', handleOnline);
  window.removeEventListener('offline', handleOffline);
  onlineListenersAttached = false;
}

function teardownClient() {
  sessionVersion += 1;
  intentionalDisconnect = true;
  needsTokenRefresh = false;
  hasEverConnected = false;
  clearSubscriptions();

  const currentClient = stompClient;
  stompClient = null;
  if (currentClient) {
    try {
      void Promise.resolve(currentClient.deactivate()).catch(() => {});
    } catch {
      // Ignore teardown errors on logout or identity switch.
    }
  }
  detachOnlineListeners();
}

function isAuthError(error) {
  const status = error?.status ?? error?.response?.status;
  return status === 401;
}

/**
 * Derives the raw WebSocket STOMP URL (`ws://.../ws` or `wss://.../ws`) from env config.
 *
 * @param {string} [apiBaseUrl] API base URL override
 * @param {string} [wsUrlOverride] explicit WebSocket URL override
 * @returns {string} WebSocket endpoint URL
 */
export function buildWebSocketUrl(
  apiBaseUrl = import.meta.env.VITE_API_BASE_URL || DEFAULT_API_BASE_URL,
  wsUrlOverride = import.meta.env.VITE_WS_URL || '',
) {
  const trimmedOverride = String(wsUrlOverride || '').trim();
  if (trimmedOverride) {
    return trimmedOverride;
  }

  const trimmedApi = String(apiBaseUrl || '').trim();
  if (/^https?:\/\//i.test(trimmedApi)) {
    try {
      const parsed = new URL(trimmedApi);
      const wsProtocol = parsed.protocol === 'https:' ? 'wss:' : 'ws:';
      return `${wsProtocol}//${parsed.host}/ws`;
    } catch {
      // Fall through to window/default fallback.
    }
  }

  if (typeof window !== 'undefined' && window.location?.host) {
    const wsProtocol = window.location.protocol === 'https:' ? 'wss:' : 'ws:';
    return `${wsProtocol}//${window.location.host}/ws`;
  }

  return 'ws://localhost:8080/ws';
}

/**
 * Reads the JWT `exp` claim purely as an advisory refresh hint before WebSocket CONNECT.
 * Non-JWT strings (e.g. unit-test tokens) return false so they are sent as-is.
 */
export function isTokenExpiringSoon(token, bufferMs = TOKEN_EXPIRY_BUFFER_MS) {
  if (!token || typeof token !== 'string') {
    return false;
  }
  const parts = token.split('.');
  if (parts.length !== 3) {
    return false;
  }
  try {
    const base64 = parts[1].replace(/-/g, '+').replace(/_/g, '/');
    const padded = base64.padEnd(base64.length + ((4 - (base64.length % 4)) % 4), '=');
    const decoded = typeof atob === 'function' ? atob(padded) : '';
    if (!decoded) {
      return false;
    }
    const payload = JSON.parse(decoded);
    if (typeof payload?.exp !== 'number') {
      return false;
    }
    return payload.exp * 1000 <= Date.now() + bufferMs;
  } catch {
    return false;
  }
}

/**
 * Opens or reuses the singleton session-scoped STOMP connection for the given user session ID.
 * If the user identity changes, the previous socket and open-conversation state are reset first.
 *
 * @param {string|null} sessionId authenticated user ID
 */
export function connectSession(sessionId) {
  const normalizedSession = sessionId ? String(sessionId) : null;
  if (!normalizedSession) {
    resetSession();
    return;
  }

  if (activeSessionId === normalizedSession && stompClient) {
    return;
  }

  teardownClient();
  openConversations.clear();
  activeSessionId = normalizedSession;
  intentionalDisconnect = false;
  const connectVersion = sessionVersion;

  emitStatus({
    sessionId: normalizedSession,
    status: isBrowserOffline() ? 'offline' : 'connecting',
  });

  attachOnlineListeners();

  const client = clientFactory({
    brokerURL: buildWebSocketUrl(),
    reconnectDelay: RECONNECT_DELAY_MS,
    heartbeatIncoming: HEARTBEAT_MS,
    heartbeatOutgoing: HEARTBEAT_MS,
    beforeConnect: async () => {
      if (connectVersion !== sessionVersion || activeSessionId !== normalizedSession) {
        return;
      }
      let token = tokenStore.getAccessToken();
      if (!token || needsTokenRefresh || isTokenExpiringSoon(token)) {
        if (tokenStore.hasRefreshToken()) {
          try {
            await refreshSession();
            if (connectVersion !== sessionVersion || activeSessionId !== normalizedSession) {
              return;
            }
            token = tokenStore.getAccessToken();
            needsTokenRefresh = false;
          } catch (error) {
            if (connectVersion !== sessionVersion) {
              return;
            }
            if (isAuthError(error)) {
              resetSession();
              throw error;
            }
            emitStatus({ status: isBrowserOffline() ? 'offline' : 'reconnecting' });
            throw error;
          }
        }
      }

      if (connectVersion !== sessionVersion || activeSessionId !== normalizedSession) {
        return;
      }
      if (!token) {
        resetSession();
        throw new Error('No access token available for WebSocket connection');
      }
      client.connectHeaders = {
        Authorization: `Bearer ${token}`,
      };
    },
    onConnect: () => {
      if (connectVersion !== sessionVersion || activeSessionId !== normalizedSession) {
        return;
      }
      hasEverConnected = true;
      needsTokenRefresh = false;
      clearSubscriptions();
      subscriptions = [
        client.subscribe(MESSAGE_QUEUE, (frame) => {
          if (connectVersion !== sessionVersion) return;
          dispatchToListeners(messageListeners, parseJsonSafe(frame?.body));
        }),
        client.subscribe(NOTIFICATION_QUEUE, (frame) => {
          if (connectVersion !== sessionVersion) return;
          dispatchToListeners(notificationListeners, parseJsonSafe(frame?.body));
        }),
      ];
      emitStatus({ status: 'connected' });
    },
    onStompError: () => {
      if (connectVersion !== sessionVersion || intentionalDisconnect) {
        return;
      }
      needsTokenRefresh = true;
      emitStatus({ status: isBrowserOffline() ? 'offline' : 'reconnecting' });
    },
    onWebSocketClose: () => {
      if (connectVersion !== sessionVersion || intentionalDisconnect) {
        return;
      }
      clearSubscriptions();
      if (state.status !== 'connected') {
        needsTokenRefresh = true;
      }
      if (hasEverConnected || state.status === 'connecting' || state.status === 'reconnecting') {
        emitStatus({ status: isBrowserOffline() ? 'offline' : 'reconnecting' });
      }
    },
    onWebSocketError: () => {
      if (connectVersion !== sessionVersion || intentionalDisconnect) {
        return;
      }
      emitStatus({ status: isBrowserOffline() ? 'offline' : 'reconnecting' });
    },
  });

  stompClient = client;
  try {
    client.activate();
  } catch {
    if (connectVersion === sessionVersion && !intentionalDisconnect) {
      emitStatus({ status: isBrowserOffline() ? 'offline' : 'reconnecting' });
    }
  }
}

/**
 * Tears down the active STOMP connection and clears all session state (logout / user change).
 */
export function resetSession() {
  activeSessionId = null;
  openConversations.clear();
  teardownClient();
  emitStatus({ sessionId: null, status: 'idle' });
}

export function subscribeStatus(listener) {
  statusListeners.add(listener);
  return () => {
    statusListeners.delete(listener);
  };
}

export function getRealtimeSnapshot() {
  return state;
}

export function subscribeMessages(listener) {
  messageListeners.add(listener);
  return () => {
    messageListeners.delete(listener);
  };
}

export function subscribeNotifications(listener) {
  notificationListeners.add(listener);
  return () => {
    notificationListeners.delete(listener);
  };
}

let openEntryCounter = 0;

/**
 * Registers a currently visible conversation view so background-message toasts are suppressed.
 */
export function registerOpenConversation({ bookingId, conversationId } = {}) {
  if (!bookingId && !conversationId) {
    return () => {};
  }
  const entryId = ++openEntryCounter;
  openConversations.set(entryId, {
    bookingId: bookingId || null,
    conversationId: conversationId || null,
  });
  return () => {
    openConversations.delete(entryId);
  };
}

export function isConversationOpen(bookingId, conversationId) {
  for (const entry of openConversations.values()) {
    if (bookingId && entry.bookingId === bookingId) {
      return true;
    }
    if (conversationId && entry.conversationId === conversationId) {
      return true;
    }
  }
  return false;
}

export function __setClientFactoryForTests(factory) {
  clientFactory = typeof factory === 'function' ? factory : (config) => new Client(config);
}

export function __resetRealtimeClientForTests() {
  resetSession();
  statusListeners.clear();
  messageListeners.clear();
  notificationListeners.clear();
  clientFactory = (config) => new Client(config);
}
