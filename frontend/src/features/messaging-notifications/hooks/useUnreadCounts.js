import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react';

import { useAuth } from '../../auth';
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
let stateSessionId = null;
let activeSessionId = null;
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

function resetState() {
  stateSessionId = activeSessionId;
  setState({ ...INITIAL_STATE });
}

function activateSession(sessionId) {
  const nextSessionId = sessionId || null;
  if (activeSessionId === nextSessionId) return;
  activeSessionId = nextSessionId;
  storeVersion += 1;
  inFlightPoll = null;
  resetState();
}

function pollUnreadCounts(sessionId = activeSessionId) {
  if (!sessionId || !tokenStore.getAccessToken()) {
    activateSession(null);
    return Promise.resolve(state);
  }
  if (sessionId !== activeSessionId) return Promise.resolve(state);
  if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return Promise.resolve(state);
  if (inFlightPoll?.sessionId === sessionId) return inFlightPoll.request;

  const pollVersion = storeVersion;
  const request = listNotifications({ page: 0, size: 50, unread: true })
    .then((page) => {
      if (pollVersion !== storeVersion || sessionId !== activeSessionId) return state;
      const content = Array.isArray(page.content) ? page.content : [];
      const totalElements = Number(page.totalElements) || 0;
      stateSessionId = sessionId;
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
      if (inFlightPoll?.request === request) inFlightPoll = null;
    });

  inFlightPoll = { sessionId, request };
  return request;
}

function handleVisibilityChange() {
  if (document.visibilityState === 'visible') void pollUnreadCounts();
}

function startPolling() {
  if (typeof document !== 'undefined') document.addEventListener('visibilitychange', handleVisibilityChange);
  void pollUnreadCounts();
  timer = setInterval(() => {
    if (typeof document === 'undefined' || document.visibilityState !== 'hidden') void pollUnreadCounts();
  }, POLL_INTERVAL_MS);
}

function stopPolling() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
  if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', handleVisibilityChange);
}

function subscribe(listener) {
  listeners.add(listener);
  subscriberCount += 1;
  if (subscriberCount === 1) startPolling();

  let active = true;
  return () => {
    if (!active) return;
    active = false;
    listeners.delete(listener);
    subscriberCount -= 1;
    if (subscriberCount === 0) {
      stopPolling();
      storeVersion += 1;
      inFlightPoll = null;
      resetState();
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
  if (!count || count < 1) return '';
  if (count > 99) return '99+';
  return capped ? `${count}+` : String(count);
}

/**
 * Shares unread notification and message counts across authenticated hook consumers.
 *
 * @returns {{notificationCount: number, messageCount: number, messageCountCapped: boolean, ready: boolean, refresh: () => Promise<Object>}}
 */
export function useUnreadCounts() {
  const { user } = useAuth();
  const sessionId = user?.id || null;
  const snapshot = useSyncExternalStore(subscribe, getSnapshot, getSnapshot);
  const lifecycleSessionRef = useRef(sessionId);

  useEffect(() => {
    lifecycleSessionRef.current = sessionId;
    activateSession(sessionId);
    if (sessionId) void pollUnreadCounts(sessionId);
  }, [sessionId]);

  const refresh = useCallback(() => {
    if (lifecycleSessionRef.current !== sessionId || activeSessionId !== sessionId) {
      return Promise.resolve(state);
    }
    return pollUnreadCounts(sessionId);
  }, [sessionId]);

  const visibleSnapshot = stateSessionId === sessionId ? snapshot : INITIAL_STATE;
  return { ...visibleSnapshot, refresh };
}

export function __resetUnreadStoreForTests() {
  storeVersion += 1;
  stopPolling();
  listeners.clear();
  subscriberCount = 0;
  inFlightPoll = null;
  activeSessionId = null;
  stateSessionId = null;
  state = { ...INITIAL_STATE };
}
