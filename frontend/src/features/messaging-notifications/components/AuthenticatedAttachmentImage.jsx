import { useEffect, useState } from 'react';

import { getAttachmentDeliveryUrl } from '../services/messagingApi';
import styles from '../pages/ConversationPage.module.css';

/**
 * Displays a private chat image attachment by first fetching a short-lived
 * signed URL from the authenticated delivery endpoint, then rendering the image.
 *
 * The fetched result is stored together with the request key it belongs to
 * (messageId + attachment.id). Loading and error states are derived by
 * comparing that stored key with the current key, so no synchronous
 * setState is needed inside the effect body.
 */
export function AuthenticatedAttachmentImage({ messageId, attachment, className }) {
  const attachmentId = attachment?.id;
  const requestKey = `${messageId ?? ''}|${attachmentId ?? ''}`;
  const [result, setResult] = useState(null);

  useEffect(() => {
    let cancelled = false;

    if (!messageId || !attachmentId) {
      return undefined;
    }

    getAttachmentDeliveryUrl(messageId, attachmentId)
      .then((data) => {
        if (cancelled) return;
        setResult(data?.url
          ? { key: requestKey, url: data.url }
          : { key: requestKey, error: true });
      })
      .catch(() => {
        if (!cancelled) {
          setResult({ key: requestKey, error: true });
        }
      });

    return () => {
      cancelled = true;
    };
  }, [messageId, attachmentId, requestKey]);

  const current = result && result.key === requestKey ? result : null;
  const error = !messageId || !attachmentId ? true : Boolean(current?.error);
  const url = current?.url;

  if (error) {
    return (
      <span className={styles.attachmentError} role="img" aria-label="Attachment unavailable">
        Image unavailable
      </span>
    );
  }

  if (!url) {
    return (
      <span className={styles.attachmentLoading} aria-label="Loading attachment">
        Loading…
      </span>
    );
  }

  return (
    <img
      src={url}
      alt={attachment.fileName ? `Attachment: ${attachment.fileName}` : 'Chat image attachment'}
      className={className || styles.attachmentImage}
      loading="lazy"
    />
  );
}
