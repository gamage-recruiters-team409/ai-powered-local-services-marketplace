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
  const [sending, setSending] = useState(false);
  const [newMessagesWaiting, setNewMessagesWaiting] = useState(false);
  const cursorRef = useRef({ since: EPOCH, afterId: null });
  const messagesRef = useRef([]);
  const pollRef = useRef(null);
  const activeRef = useRef(false);
  const pollingEnabledRef = useRef(false);
  const key = `${bookingId}:${retryVersion}`;
  const status = result.key !== key ? 'loading' : result.error ? (unavailable(result.error) ? 'unavailable' : 'error') : 'ready';
  const messages = result.key === key ? result.messages : [];
  const hasOlder = status === 'ready' && (result.data?.totalPages ?? 0) > olderPage + 1;

  const updateCursor = useCallback((message) => {
    if (!message?.createdAt || !message?.id) return;
    const current = cursorRef.current;
    const newer = String(message.createdAt).localeCompare(String(current.since)) > 0
      || (message.createdAt === current.since && String(message.id).localeCompare(String(current.afterId || '')) > 0);
    if (newer) cursorRef.current = { since: message.createdAt, afterId: message.id };
  }, []);

  useEffect(() => {
    let cancelled = false;
    activeRef.current = true;
    cursorRef.current = { since: EPOCH, afterId: null };
    messagesRef.current = [];
    listMessages(bookingId, { page: 0, size: HISTORY_SIZE })
      .then((data) => {
        if (cancelled) return;
        const ordered = oldestFirst(uniqueMessages(data.content || []));
        ordered.forEach(updateCursor);
        messagesRef.current = ordered;
        setOlderPage(0);
        setNewMessagesWaiting(false);
        setResult({ key, messages: ordered, data, error: null });
      })
      .catch((error) => {
        if (!cancelled) setResult({ key, messages: [], data: null, error });
      });
    return () => {
      cancelled = true;
      activeRef.current = false;
      pollingEnabledRef.current = false;
    };
  }, [bookingId, key, updateCursor]);

  const poll = useCallback(async () => {
    if (!activeRef.current || pollRef.current || document.visibilityState === 'hidden') return;
    const requestAllPages = async () => {
      let hasMore;
      do {
        const cursor = cursorRef.current;
        const response = await pollMessages(bookingId, cursor.afterId
          ? { since: cursor.since, afterId: cursor.afterId }
          : { since: cursor.since });
        if (!activeRef.current) return;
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
            setResult((current) => current.key === key
              ? { ...current, messages: messagesRef.current }
              : current);
            setNewMessagesWaiting(true);
          }
        }
        hasMore = response.hasMore;
      } while (hasMore && activeRef.current);
    };
    pollRef.current = requestAllPages()
      .catch(() => {
        // Polling is best-effort; the next interval retries silently.
      });
    try {
      await pollRef.current;
    } finally {
      pollRef.current = null;
    }
  }, [bookingId, key, updateCursor]);

  useEffect(() => {
    if (status !== 'ready') return undefined;
    pollingEnabledRef.current = true;
    void poll();
    const timer = setInterval(() => void poll(), POLL_INTERVAL_MS);
    const visible = () => {
      if (document.visibilityState === 'visible') void poll();
    };
    document.addEventListener('visibilitychange', visible);
    return () => {
      pollingEnabledRef.current = false;
      clearInterval(timer);
      document.removeEventListener('visibilitychange', visible);
    };
  }, [poll, status]);

  const loadOlder = useCallback(async () => {
    if (!hasOlder) return { ok: true };
    const nextPage = olderPage + 1;
    try {
      const data = await listMessages(bookingId, { page: nextPage, size: HISTORY_SIZE });
      if (!activeRef.current) return { ok: false };
      const older = oldestFirst(uniqueMessages(data.content || []));
      messagesRef.current = oldestFirst(uniqueMessages([...older, ...messagesRef.current]));
      setResult((current) => current.key === key
        ? { ...current, messages: messagesRef.current, data }
        : current);
      setOlderPage(nextPage);
      return { ok: true };
    } catch {
      return { ok: false };
    }
  }, [bookingId, hasOlder, key, olderPage]);

  const send = useCallback(async (body) => {
    setSending(true);
    try {
      const message = await sendMessage(bookingId, body);
      if (activeRef.current) {
        messagesRef.current = oldestFirst(uniqueMessages([...messagesRef.current, message]));
        setResult((current) => current.key === key
          ? { ...current, messages: messagesRef.current }
          : current);
      }
      return message;
    } finally {
      if (activeRef.current) setSending(false);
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
    retry: () => setRetryVersion((value) => value + 1),
    newMessagesWaiting,
    clearNewMessagesWaiting: () => setNewMessagesWaiting(false),
  };
}
