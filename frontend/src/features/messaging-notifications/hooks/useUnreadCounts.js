import { useCallback, useSyncExternalStore } from 'react';
import tokenStore from '../../../shared/services/tokenStore';
import { listNotifications } from '../services/notificationsApi';

const POLL_INTERVAL_MS = 30000;
const INITIAL_STATE = {
  notificationCount: 0,
  messageCount: 0,
  messageCountCapped: false,
  ready: false,
};

let state = { ...INITIAL_STATE };
const listeners = new Set();
let subscriberCount = 0;
let timer = null;
let inFlightPoll = null;
let storeVersion = 0;

function notifyListeners() {
  listeners.forEach((listener) => listener());
}

function setState(nextState) {
  state = nextState;
  notifyListeners();
}

function resetStateForMissingToken() {
  if (
    state.notificationCount !== 0 ||
    state.messageCount !== 0 ||
    state.messageCountCapped ||
    state.ready
  ) {
    setState({ ...INITIAL_STATE });
  }
}

function pollUnreadCounts() {
  if (!tokenStore.getAccessToken()) {
    resetStateForMissingToken();
    return Promise.resolve(state);
  }

  if (typeof document !== 'undefined' && document.visibilityState === 'hidden') {
    return Promise.resolve(state);
  }

  if (inFlightPoll) {
    return inFlightPoll;
  }

  const pollVersion = storeVersion;
  const request = listNotifications({ page: 0, size: 50, unread: true })
    .then((page) => {
      if (pollVersion !== storeVersion) {
        return state;
      }

      const content = Array.isArray(page.content) ? page.content : [];
      const totalElements = Number(page.totalElements) || 0;
      setState({
        notificationCount: totalElements,
        messageCount: content.filter((notification) => notification.type === 'NEW_MESSAGE').length,
        messageCountCapped: totalElements > 50,
        ready: true,
      });
      return state;
    })
    .catch(() => state)
    .finally(() => {
      if (inFlightPoll === request) {
        inFlightPoll = null;
      }
    });

  inFlightPoll = request;
  return request;
}

function handleVisibilityChange() {
  if (document.visibilityState === 'visible') {
    void pollUnreadCounts();
  }
}

function startPolling() {
  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', handleVisibilityChange);
  }
  void pollUnreadCounts();
  timer = setInterval(() => {
    if (typeof document === 'undefined' || document.visibilityState !== 'hidden') {
      void pollUnreadCounts();
    }
  }, POLL_INTERVAL_MS);
}

function stopPolling() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', handleVisibilityChange);
  }
}

function subscribe(listener) {
  listeners.add(listener);
  subscriberCount += 1;
  if (subscriberCount === 1) {
    startPolling();
  }

  let active = true;
  return () => {
    if (!active) {
      return;
    }
    active = false;
    listeners.delete(listener);
    subscriberCount -= 1;
    if (subscriberCount === 0) {
      stopPolling();
    }
  };
}

function getSnapshot() {
  return state;
}

/**
 * Formats a notification badge count.
 *
 * @param {number} count unread count
 * @param {boolean} capped whether the count is a lower bound
 * @returns {string} badge text
 */
export function formatBadgeCount(count, capped) {
  if (!count || count < 1) {
    return '';
  }
  if (count > 99) {
    return '99+';
  }
  return capped ? `${count}+` : String(count);
}

/**
 * Shares unread notification and message counts across all hook consumers.
 *
 * @returns {{notificationCount: number, messageCount: number, messageCountCapped: boolean, ready: boolean, refresh: () => Promise<Object>}}
 */
export function useUnreadCounts() {
  const snapshot = useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
  const refresh = useCallback(() => pollUnreadCounts(), []);

  return { ...snapshot, refresh };
}

export function __resetUnreadStoreForTests() {
  storeVersion += 1;
  stopPolling();
  listeners.clear();
  subscriberCount = 0;
  inFlightPoll = null;
  state = { ...INITIAL_STATE };
}
