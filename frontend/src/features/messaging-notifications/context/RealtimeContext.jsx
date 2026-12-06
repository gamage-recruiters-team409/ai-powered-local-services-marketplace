import { useEffect, useMemo, useRef } from 'react';

import { useAuth } from '../../auth';
import { useToast } from '../../../shared/components/feedback';
import {
  connectSession,
  isConversationOpen,
  resetSession,
  subscribeMessages,
} from '../services/realtimeClient';
import { formatBookingReference } from '../utils/formatBookingReference';
import { RealtimeConnectionBanner } from '../components/RealtimeConnectionBanner';
import { RealtimeContext } from './realtimeContextValue';

function formatToastPreview(message) {
  if (message?.status === 'HIDDEN') {
    return 'A message in this conversation was removed.';
  }
  const raw = typeof message?.body === 'string' ? message.body.trim() : '';
  const hasAttachment = Array.isArray(message?.attachments) && message.attachments.length > 0;
  if (hasAttachment) {
    const combined = raw ? `Photo: ${raw}` : 'Sent a photo attachment.';
    return combined.length > 120 ? `${combined.slice(0, 117)}...` : combined;
  }
  if (!raw) {
    return message?.messageType === 'SYSTEM' ? 'Booking created' : 'You received a new message.';
  }
  return raw.length > 120 ? `${raw.slice(0, 117)}...` : raw;
}

/**
 * Session-scoped real-time manager mounted once at app root.
 * - Opens a single STOMP connection after login and resets on logout/user change.
 * - Displays ConnectionBanner while reconnecting/offline.
 * - Shows a toast for incoming messages in conversations that are not currently open.
 */
export function RealtimeProvider({ children }) {
  const { user, isAuthenticated, mustChangePassword } = useAuth();
  const toast = useToast();
  const sessionId = isAuthenticated && !mustChangePassword && user?.id ? String(user.id) : null;
  const shownMessageIdsRef = useRef(new Set());

  useEffect(() => {
    shownMessageIdsRef.current.clear();
    if (sessionId) {
      connectSession(sessionId);
    } else {
      resetSession();
    }
  }, [sessionId]);

  useEffect(() => () => {
    resetSession();
  }, []);

  useEffect(() => {
    if (!sessionId) {
      return undefined;
    }

    return subscribeMessages((incoming) => {
      if (!incoming || incoming.senderId === sessionId) {
        return;
      }
      if (isConversationOpen(incoming.bookingId, incoming.conversationId)) {
        return;
      }
      if (incoming.id) {
        if (shownMessageIdsRef.current.has(incoming.id)) {
          return;
        }
        shownMessageIdsRef.current.add(incoming.id);
        if (shownMessageIdsRef.current.size > 200) {
          const oldest = shownMessageIdsRef.current.values().next().value;
          shownMessageIdsRef.current.delete(oldest);
        }
      }
      const title = incoming.bookingId
        ? `New message · Booking ${formatBookingReference(incoming.bookingId)}`
        : 'New message';
      toast.message(formatToastPreview(incoming), { title });
    });
  }, [sessionId, toast]);

  const contextValue = useMemo(() => ({ globalBannerMounted: true }), []);

  return (
    <RealtimeContext.Provider value={contextValue}>
      <RealtimeConnectionBanner />
      {children}
    </RealtimeContext.Provider>
  );
}

export default RealtimeProvider;
