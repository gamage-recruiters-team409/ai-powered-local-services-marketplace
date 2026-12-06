import { useCallback, useContext, useEffect, useRef, useState, useSyncExternalStore } from 'react';

import { AuthContext } from '../../auth/context/authContextValue';
import * as messagingApi from '../services/messagingApi';
import { getRealtimeSnapshot, subscribeMessages, subscribeStatus } from '../services/realtimeClient';

const HISTORY_SIZE = 50;
const POLL_INTERVAL_MS = 5000;
const CONNECTED_POLL_INTERVAL_MS = 30000;
const EPOCH = '1970-01-01T00:00:00Z';

function uniqueMessages(messages) {
  const seen = new Set();
  return messages.filter((message) => message?.id && !seen.has(message.id) && seen.add(message.id));
}

function oldestFirst(messages) {
  return [...messages].sort((left, right) => {
    const time = String(left.createdAt || '').localeCompare(String(right.createdAt || ''));
    return time || String(left.id).localeCompare(String(right.id));
  });
}

function unavailable(error) {
  const status = error?.status ?? error?.response?.status;
  return status === 403 || status === 404;
}

export function useConversationMessages(targetId, { mode = 'booking' } = {}) {
  const isConversationMode = mode === 'conversation';
  const authContext = useContext(AuthContext);
  const currentUserId = authContext?.user?.id ? String(authContext.user.id) : null;
  const realtimeSnapshot = useSyncExternalStore(subscribeStatus, getRealtimeSnapshot, getRealtimeSnapshot);
  const realtimeConnected = Boolean(
    realtimeSnapshot.connected
    && (!currentUserId || !realtimeSnapshot.sessionId || realtimeSnapshot.sessionId === currentUserId),
  );

  const [result, setResult] = useState({ key: null, messages: [], data: null, error: null });
  const [retryVersion, setRetryVersion] = useState(0);
  const [olderPage, setOlderPage] = useState(0);
  const [sendingKey, setSendingKey] = useState(null);
  const [newMessagesWaitingState, setNewMessagesWaitingState] = useState({ key: null, value: false });
  const cursorRef = useRef({ since: EPOCH, afterId: null });
  const messagesRef = useRef([]);
  const knownConversationIdRef = useRef(isConversationMode && targetId ? targetId : null);
  const pollRef = useRef(null);
  const activeRef = useRef(false);
  const generationRef = useRef(0);
  const key = `${mode}:${targetId}:${currentUserId || ''}:${retryVersion}`;
  const status = result.key !== key ? 'loading' : result.error ? (unavailable(result.error) ? 'unavailable' : 'error') : 'ready';
  const messages = result.key === key ? result.messages : [];
  const hasOlder = status === 'ready' && (result.data?.totalPages ?? 0) > olderPage + 1;
  const sending = sendingKey === key;
  const newMessagesWaiting = newMessagesWaitingState.key === key && newMessagesWaitingState.value;

  const updateCursor = useCallback((message) => {
    if (!message?.createdAt || !message?.id) return;
    const current = cursorRef.current;
    const newer = String(message.createdAt).localeCompare(String(current.since)) > 0
      || (message.createdAt === current.since && String(message.id).localeCompare(String(current.afterId || '')) > 0);
    if (newer) cursorRef.current = { since: message.createdAt, afterId: message.id };
  }, []);

  const clearNewMessagesWaiting = useCallback(() => {
    setNewMessagesWaitingState((current) => (
      current.key === key && !current.value ? current : { key, value: false }
    ));
  }, [key]);

  const retry = useCallback(() => {
    setRetryVersion((value) => value + 1);
  }, []);

  useEffect(() => {
    const generation = generationRef.current + 1;
    generationRef.current = generation;
    activeRef.current = true;
    cursorRef.current = { since: EPOCH, afterId: null };
    messagesRef.current = [];
    knownConversationIdRef.current = isConversationMode && targetId ? targetId : null;
    const isCurrent = () => activeRef.current && generationRef.current === generation;

    const loadPage = isConversationMode ? messagingApi.listConversationMessages : messagingApi.listMessages;
    loadPage(targetId, { page: 0, size: HISTORY_SIZE })
      .then((data) => {
        if (!isCurrent()) return;
        const ordered = oldestFirst(uniqueMessages(data.content || []));
        ordered.forEach(updateCursor);
        const firstConversationId = ordered.find((message) => message.conversationId)?.conversationId || null;
        if (firstConversationId && !knownConversationIdRef.current) {
          knownConversationIdRef.current = firstConversationId;
        }
        messagesRef.current = ordered;
        setOlderPage(0);
        setNewMessagesWaitingState((current) => (
          current.key === key && !current.value ? current : { key, value: false }
        ));
        setResult({ key, messages: ordered, data, error: null });
      })
      .catch((error) => {
        if (isCurrent()) setResult({ key, messages: [], data: null, error });
      });

    return () => {
      if (generationRef.current === generation) activeRef.current = false;
    };
  }, [isConversationMode, key, targetId, updateCursor]);

  const poll = useCallback(async () => {
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    if (!isCurrent() || document.visibilityState === 'hidden' || pollRef.current?.generation === generation) return;

    const pollFn = isConversationMode ? messagingApi.pollConversationMessages : messagingApi.pollMessages;
    const requestAllPages = async () => {
      let hasMore;
      do {
        if (!isCurrent()) return;
        const cursor = cursorRef.current;
        const response = await pollFn(targetId, cursor.afterId
          ? { since: cursor.since, afterId: cursor.afterId }
          : { since: cursor.since });
        if (!isCurrent()) return;
        const incoming = uniqueMessages(response.content || []);
        if (incoming.length > 0) {
          incoming.forEach(updateCursor);
          const conversationId = incoming.find((message) => message.conversationId)?.conversationId || null;
          if (conversationId && !knownConversationIdRef.current) {
            knownConversationIdRef.current = conversationId;
          }
          if (response.nextSince && response.nextMessageId) {
            cursorRef.current = { since: response.nextSince, afterId: response.nextMessageId };
          }
          const knownIds = new Set(messagesRef.current.map((message) => message.id));
          const newIncoming = incoming.filter((message) => !knownIds.has(message.id));
          if (newIncoming.length > 0) {
            messagesRef.current = oldestFirst(uniqueMessages([...messagesRef.current, ...newIncoming]));
            setResult((current) => current.key === key ? { ...current, messages: messagesRef.current } : current);
            setNewMessagesWaitingState({ key, value: true });
          }
        }
        hasMore = response.hasMore;
      } while (hasMore && isCurrent());
    };

    const request = requestAllPages().catch(() => {
      // Polling is best-effort; the next interval retries silently.
    });
    pollRef.current = { generation, request };
    try {
      await request;
    } finally {
      if (pollRef.current?.generation === generation && pollRef.current.request === request) pollRef.current = null;
    }
  }, [isConversationMode, key, targetId, updateCursor]);

  useEffect(() => {
    if (status !== 'ready') return undefined;
    void poll();
    const intervalMs = realtimeConnected ? CONNECTED_POLL_INTERVAL_MS : POLL_INTERVAL_MS;
    const timer = setInterval(() => void poll(), intervalMs);
    const visible = () => {
      if (document.visibilityState === 'visible') void poll();
    };
    document.addEventListener('visibilitychange', visible);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', visible);
    };
  }, [poll, realtimeConnected, status]);

  useEffect(() => {
    if (status !== 'ready') return undefined;
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;

    return subscribeMessages((incoming) => {
      if (!isCurrent() || !incoming?.id) return;
      const matchesBooking = !isConversationMode && Boolean(incoming.bookingId && incoming.bookingId === targetId);
      const effectiveConversationId = knownConversationIdRef.current || (isConversationMode ? targetId : null);
      const matchesConversation = Boolean(
        effectiveConversationId
        && incoming.conversationId
        && incoming.conversationId === effectiveConversationId,
      );
      if (!matchesBooking && !matchesConversation) return;

      if (incoming.conversationId && !knownConversationIdRef.current) {
        knownConversationIdRef.current = incoming.conversationId;
      }
      if (messagesRef.current.some((message) => message.id === incoming.id)) {
        return;
      }

      messagesRef.current = oldestFirst(uniqueMessages([...messagesRef.current, incoming]));
      setResult((current) => current.key === key ? { ...current, messages: messagesRef.current } : current);
      if (!currentUserId || incoming.senderId !== currentUserId) {
        setNewMessagesWaitingState({ key, value: true });
      }
    });
  }, [currentUserId, isConversationMode, key, status, targetId, updateCursor]);

  const loadOlder = useCallback(async () => {
    if (!hasOlder) return { ok: true };
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    const nextPage = olderPage + 1;
    const loadPage = isConversationMode ? messagingApi.listConversationMessages : messagingApi.listMessages;
    try {
      const data = await loadPage(targetId, { page: nextPage, size: HISTORY_SIZE });
      if (!isCurrent()) return { ok: false };
      const older = oldestFirst(uniqueMessages(data.content || []));
      messagesRef.current = oldestFirst(uniqueMessages([...older, ...messagesRef.current]));
      setResult((current) => current.key === key ? { ...current, messages: messagesRef.current, data } : current);
      setOlderPage(nextPage);
      return { ok: true };
    } catch {
      return { ok: false };
    }
  }, [hasOlder, isConversationMode, key, olderPage, targetId]);

  const send = useCallback(async (body) => {
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    const sendFn = isConversationMode ? messagingApi.sendConversationMessage : messagingApi.sendMessage;
    setSendingKey(key);
    try {
      const message = await sendFn(targetId, body);
      if (isCurrent()) {
        if (message?.conversationId && !knownConversationIdRef.current) {
          knownConversationIdRef.current = message.conversationId;
        }
        messagesRef.current = oldestFirst(uniqueMessages([...messagesRef.current, message]));
        setResult((current) => current.key === key ? { ...current, messages: messagesRef.current } : current);
      }
      return message;
    } finally {
      if (isCurrent()) setSendingKey(null);
    }
  }, [isConversationMode, key, targetId]);

  const sendAttachment = useCallback(async (file, body = '', onUploadProgress) => {
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    const uploadFn = isConversationMode ? messagingApi.sendConversationAttachment : messagingApi.sendBookingAttachment;
    setSendingKey(key);
    try {
      const message = await uploadFn(targetId, file, body, onUploadProgress);
      if (isCurrent()) {
        if (message?.conversationId && !knownConversationIdRef.current) {
          knownConversationIdRef.current = message.conversationId;
        }
        messagesRef.current = oldestFirst(uniqueMessages([...messagesRef.current, message]));
        setResult((current) => current.key === key ? { ...current, messages: messagesRef.current } : current);
      }
      return message;
    } finally {
      if (isCurrent()) setSendingKey(null);
    }
  }, [isConversationMode, key, targetId]);

  return {
    messages,
    status,
    error: result.error,
    hasOlder,
    loadOlder,
    send,
    sendAttachment,
    sending,
    retry,
    newMessagesWaiting,
    clearNewMessagesWaiting,
    realtimeConnected,
  };
}
