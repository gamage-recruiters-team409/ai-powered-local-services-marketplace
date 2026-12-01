import { useCallback, useEffect, useRef, useState } from 'react';

import { listMessages, pollMessages, sendMessage } from '../services/messagingApi';

const HISTORY_SIZE = 50;
const POLL_INTERVAL_MS = 5000;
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

export function useConversationMessages(bookingId) {
  const [result, setResult] = useState({ key: null, messages: [], data: null, error: null });
  const [retryVersion, setRetryVersion] = useState(0);
  const [olderPage, setOlderPage] = useState(0);
  const [sendingKey, setSendingKey] = useState(null);
  const [newMessagesWaitingState, setNewMessagesWaitingState] = useState({ key: null, value: false });
  const cursorRef = useRef({ since: EPOCH, afterId: null });
  const messagesRef = useRef([]);
  const pollRef = useRef(null);
  const activeRef = useRef(false);
  const generationRef = useRef(0);
  const key = `${bookingId}:${retryVersion}`;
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
    const isCurrent = () => activeRef.current && generationRef.current === generation;

    listMessages(bookingId, { page: 0, size: HISTORY_SIZE })
      .then((data) => {
        if (!isCurrent()) return;
        const ordered = oldestFirst(uniqueMessages(data.content || []));
        ordered.forEach(updateCursor);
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
  }, [bookingId, key, updateCursor]);

  const poll = useCallback(async () => {
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    if (!isCurrent() || document.visibilityState === 'hidden' || pollRef.current?.generation === generation) return;

    const requestAllPages = async () => {
      let hasMore;
      do {
        if (!isCurrent()) return;
        const cursor = cursorRef.current;
        const response = await pollMessages(bookingId, cursor.afterId
          ? { since: cursor.since, afterId: cursor.afterId }
          : { since: cursor.since });
        if (!isCurrent()) return;
        const incoming = uniqueMessages(response.content || []);
        if (incoming.length > 0) {
          incoming.forEach(updateCursor);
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
  }, [bookingId, key, updateCursor]);

  useEffect(() => {
    if (status !== 'ready') return undefined;
    void poll();
    const timer = setInterval(() => void poll(), POLL_INTERVAL_MS);
    const visible = () => {
      if (document.visibilityState === 'visible') void poll();
    };
    document.addEventListener('visibilitychange', visible);
    return () => {
      clearInterval(timer);
      document.removeEventListener('visibilitychange', visible);
    };
  }, [poll, status]);

  const loadOlder = useCallback(async () => {
    if (!hasOlder) return { ok: true };
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    const nextPage = olderPage + 1;
    try {
      const data = await listMessages(bookingId, { page: nextPage, size: HISTORY_SIZE });
      if (!isCurrent()) return { ok: false };
      const older = oldestFirst(uniqueMessages(data.content || []));
      messagesRef.current = oldestFirst(uniqueMessages([...older, ...messagesRef.current]));
      setResult((current) => current.key === key ? { ...current, messages: messagesRef.current, data } : current);
      setOlderPage(nextPage);
      return { ok: true };
    } catch {
      return { ok: false };
    }
  }, [bookingId, hasOlder, key, olderPage]);

  const send = useCallback(async (body) => {
    const generation = generationRef.current;
    const isCurrent = () => activeRef.current && generationRef.current === generation;
    setSendingKey(key);
    try {
      const message = await sendMessage(bookingId, body);
      if (isCurrent()) {
        messagesRef.current = oldestFirst(uniqueMessages([...messagesRef.current, message]));
        setResult((current) => current.key === key ? { ...current, messages: messagesRef.current } : current);
      }
      return message;
    } finally {
      if (isCurrent()) setSendingKey(null);
    }
  }, [bookingId, key]);

  return {
    messages,
    status,
    error: result.error,
    hasOlder,
    loadOlder,
    send,
    sending,
    retry,
    newMessagesWaiting,
    clearNewMessagesWaiting,
  };
}
