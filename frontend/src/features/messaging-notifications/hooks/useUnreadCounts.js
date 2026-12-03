import { useCallback, useEffect, useRef, useSyncExternalStore } from 'react';

import { useAuth } from '../../auth';
import tokenStore from '../../../shared/services/tokenStore';
import { listNotifications } from '../services/notificationsApi';
import {
  getRealtimeSnapshot,
  subscribeNotifications,
  subscribeStatus,
} from '../services/realtimeClient';

const POLL_INTERVAL_MS = 30000;
const CONNECTED_POLL_INTERVAL_MS = 120000;
const MAX_SEEN_IDS = 500;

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
let realtimeConnected = false;
let unsubscribeRealtimeStatus = null;
let unsubscribeRealtimeNotifications = null;
let reconcileCount = 0;
const seenNotificationIds = new Set();

function notifyListeners() {
  listeners.forEach((listener) => listener());
}

function setState(nextState) {
  state = nextState;
  notifyListeners();
}

function resetState() {
  stateSessionId = activeSessionId;
  seenNotificationIds.clear();
  reconcileCount = 0;
  setState({ ...INITIAL_STATE });
}

function recordSeenId(id) {
  if (!id || seenNotificationIds.has(id)) {
    return;
  }
  if (seenNotificationIds.size >= MAX_SEEN_IDS) {
    const oldest = seenNotificationIds.values().next().value;
    seenNotificationIds.delete(oldest);
  }
  seenNotificationIds.add(id);
}

function isRealtimeConnectedForActiveSession() {
  if (!activeSessionId) {
    return false;
  }
  const realtime = getRealtimeSnapshot();
  return Boolean(realtime.connected && (!realtime.sessionId || realtime.sessionId === activeSessionId));
}

function activateSession(sessionId) {
  const nextSessionId = sessionId || null;
  if (activeSessionId === nextSessionId) return;
  activeSessionId = nextSessionId;
  storeVersion += 1;
  inFlightPoll = null;
  reconcileCount = 0;
  realtimeConnected = isRealtimeConnectedForActiveSession();
  resetState();
  if (subscriberCount > 0) {
    schedulePollingTimer();
  }
}

function pollUnreadCounts(sessionId = activeSessionId, options = {}) {
  const { isReconcile = false } = options;
  if (!sessionId || !tokenStore.getAccessToken()) {
    activateSession(null);
    return Promise.resolve(state);
  }
  if (sessionId !== activeSessionId) return Promise.resolve(state);
  if (typeof document !== 'undefined' && document.visibilityState === 'hidden') return Promise.resolve(state);
  if (inFlightPoll?.sessionId === sessionId) return inFlightPoll.request;

  const pollVersion = storeVersion;
  const pollRecord = {
    sessionId,
    pollVersion,
    concurrentIds: new Set(),
    request: null,
  };
  let needsReconcile = false;

  const request = listNotifications({ page: 0, size: 50, unread: true })
    .then((page) => {
      if (pollVersion !== storeVersion || sessionId !== activeSessionId) return state;
      const content = Array.isArray(page.content) ? page.content : [];
      content.forEach((item) => {
        if (item?.id) {
          recordSeenId(item.id);
        }
      });

      // A page contains at most 50 rows but totalElements describes the whole
      // unread set. Absence from this page says nothing about whether a pushed
      // notification is already represented by totalElements. Keep that server
      // count authoritative and take one fresh snapshot after concurrent push.
      needsReconcile = pollRecord.concurrentIds.size > 0;

      const totalElements = Math.max(0, Number(page.totalElements) || 0);
      const messageCount = content.filter((notification) => notification?.type === 'NEW_MESSAGE').length;
      stateSessionId = sessionId;
      setState({
        notificationCount: totalElements,
        messageCount,
        messageCountCapped: totalElements > 50,
        ready: true,
      });
      return state;
    })
    .catch(() => {
      if (pollVersion !== storeVersion || sessionId !== activeSessionId) {
        return state;
      }
      return state;
    })
    .finally(() => {
      if (inFlightPoll === pollRecord) {
        inFlightPoll = null;
      }
      if (pollVersion !== storeVersion || sessionId !== activeSessionId) {
        return;
      }
      if (needsReconcile && !isReconcile && reconcileCount < 1 && subscriberCount > 0) {
        reconcileCount += 1;
        void pollUnreadCounts(sessionId, { isReconcile: true });
      } else if (!needsReconcile) {
        reconcileCount = 0;
      }
    });

  pollRecord.request = request;
  inFlightPoll = pollRecord;
  return request;
}

function handleRealtimeNotification(notification) {
  if (!activeSessionId || subscriberCount === 0 || !notification?.id || notification.read) {
    return;
  }
  const realtime = getRealtimeSnapshot();
  if (realtime.sessionId && realtime.sessionId !== activeSessionId) {
    return;
  }
  if (seenNotificationIds.has(notification.id)) {
    return;
  }
  recordSeenId(notification.id);
  if (inFlightPoll && inFlightPoll.sessionId === activeSessionId && inFlightPoll.pollVersion === storeVersion) {
    inFlightPoll.concurrentIds.add(notification.id);
  }
  const nextNotificationCount = (Number(state.notificationCount) || 0) + 1;
  const nextMessageCount = (Number(state.messageCount) || 0)
    + (notification.type === 'NEW_MESSAGE' ? 1 : 0);
  stateSessionId = activeSessionId;
  setState({
    notificationCount: nextNotificationCount,
    messageCount: nextMessageCount,
    messageCountCapped: nextNotificationCount > 50,
    ready: true,
  });
}

function handleRealtimeStatusChange() {
  const nextConnected = isRealtimeConnectedForActiveSession();
  if (nextConnected === realtimeConnected) {
    return;
  }
  realtimeConnected = nextConnected;
  if (subscriberCount > 0) {
    schedulePollingTimer();
    if (nextConnected && activeSessionId) {
      void pollUnreadCounts(activeSessionId);
    }
  }
}

function handleVisibilityChange() {
  if (document.visibilityState === 'visible') void pollUnreadCounts();
}

function schedulePollingTimer() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
  const intervalMs = realtimeConnected ? CONNECTED_POLL_INTERVAL_MS : POLL_INTERVAL_MS;
  timer = setInterval(() => {
    if (typeof document === 'undefined' || document.visibilityState !== 'hidden') void pollUnreadCounts();
  }, intervalMs);
}

function startPolling() {
  realtimeConnected = isRealtimeConnectedForActiveSession();
  if (typeof document !== 'undefined') document.addEventListener('visibilitychange', handleVisibilityChange);
  unsubscribeRealtimeStatus = subscribeStatus(handleRealtimeStatusChange);
  unsubscribeRealtimeNotifications = subscribeNotifications(handleRealtimeNotification);
  void pollUnreadCounts();
  schedulePollingTimer();
}

function stopPolling() {
  if (timer) {
    clearInterval(timer);
    timer = null;
  }
  if (typeof document !== 'undefined') document.removeEventListener('visibilitychange', handleVisibilityChange);
  if (unsubscribeRealtimeStatus) {
    unsubscribeRealtimeStatus();
    unsubscribeRealtimeStatus = null;
  }
  if (unsubscribeRealtimeNotifications) {
    unsubscribeRealtimeNotifications();
    unsubscribeRealtimeNotifications = null;
  }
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
      realtimeConnected = false;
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
  realtimeConnected = false;
  activeSessionId = null;
  stateSessionId = null;
  reconcileCount = 0;
  seenNotificationIds.clear();
  state = { ...INITIAL_STATE };
}
