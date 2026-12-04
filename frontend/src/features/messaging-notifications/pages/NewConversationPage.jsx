import { useEffect, useId, useRef, useState } from 'react';
import { Link, useNavigate, useSearchParams } from 'react-router-dom';

import { EmptyState, PageLoader } from '../../../shared/components/feedback';
import { ImageAttachmentModal } from '../components/ImageAttachmentModal';
import { MessagingPageShell } from '../components/MessagingPageShell';
import {
  fetchPublicListingSummary,
  fetchPublicProviderSummary,
  lookupConversation,
  startConversation,
} from '../services/messagingApi';
import { buildConversationPath } from '../utils/conversationRoutes';
import styles from './NewConversationPage.module.css';

const MAX_LENGTH = 2000;

const SUGGESTED_STARTERS = [
  'Hi, is this service available this week?',
  'Could you confirm what is included in the base price?',
  'Do you cover my area for this service?',
];

function formatStartingPrice(listing) {
  const amount = listing?.basePrice;
  if (typeof amount !== 'number' || !Number.isFinite(amount)) {
    return null;
  }
  const formatted = new Intl.NumberFormat('en-LK', {
    maximumFractionDigits: 0,
  }).format(amount);
  const model = listing?.pricingModel === 'HOURLY' ? '/hr' : '';
  return `LKR ${formatted}${model}`;
}

function isSafeImageUrl(url) {
  return typeof url === 'string' && /^https?:\/\//i.test(url.trim());
}

/**
 * Empty pre-booking inquiry view shown when starting a chat from a listing or provider profile.
 * Does not persist a conversation until the first message or image is sent.
 */
export function NewConversationPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();

  const listingId = (searchParams.get('listingId') || '').trim() || null;
  const providerIdParam = (searchParams.get('providerId') || '').trim() || null;
  const hasTarget = Boolean(listingId || providerIdParam);

  const [checkingExisting, setCheckingExisting] = useState(hasTarget);
  const [listing, setListing] = useState(null);
  const [provider, setProvider] = useState(null);
  const [draft, setDraft] = useState('');
  const [sending, setSending] = useState(false);
  const [sendError, setSendError] = useState(null);
  const [attachmentOpen, setAttachmentOpen] = useState(false);

  const inputRef = useRef(null);
  const activeRef = useRef(true);
  const inputId = useId();

  useEffect(() => {
    activeRef.current = true;
    return () => {
      activeRef.current = false;
    };
  }, []);

  useEffect(() => {
    if (!hasTarget) {
      return undefined;
    }

    let cancelled = false;
    Promise.resolve().then(() => {
      if (!cancelled) {
        setCheckingExisting(true);
      }
    });

    (async () => {
      try {
        const lookup = await lookupConversation({ listingId, providerId: providerIdParam });
        if (cancelled) return;
        if (lookup?.exists && lookup?.conversation) {
          const target = buildConversationPath(
            {
              conversationId: lookup.conversation.id,
              bookingId: lookup.conversation.bookingId,
            },
            'CUSTOMER',
          );
          navigate(target, { replace: true });
          return;
        }
      } catch {
        // Proceed with best-effort new conversation composer if lookup fails.
      }

      const [listingData, initialProviderData] = await Promise.all([
        listingId ? fetchPublicListingSummary(listingId) : Promise.resolve(null),
        providerIdParam ? fetchPublicProviderSummary(providerIdParam) : Promise.resolve(null),
      ]);
      if (cancelled) return;

      let resolvedProvider = initialProviderData;
      const listingProviderId = listingData?.providerId;
      if (!resolvedProvider && listingProviderId && listingProviderId !== providerIdParam) {
        resolvedProvider = await fetchPublicProviderSummary(listingProviderId);
        if (cancelled) return;
      }

      setListing(listingData);
      setProvider(resolvedProvider);
      setCheckingExisting(false);
    })();

    return () => {
      cancelled = true;
    };
  }, [hasTarget, listingId, navigate, providerIdParam]);

  const resolvedProviderId = providerIdParam || listing?.providerId || provider?.providerId || provider?.id || null;
  const priceLabel = formatStartingPrice(listing);
  const locationLabel = listing?.baseCity || listing?.district || provider?.location || null;
  const providerName = provider?.name || provider?.businessName || null;
  const summaryTitle = listing?.title
    || (providerName ? `Inquiry for ${providerName}` : 'Start a conversation');
  const summaryMeta = [providerName && listing?.title ? providerName : null, priceLabel, locationLabel]
    .filter(Boolean)
    .join(' · ');

  const canSend = draft.trim().length > 0 && draft.trim().length <= MAX_LENGTH && !sending;

  const navigateToCreated = (response) => {
    const conversation = response?.conversation;
    const message = response?.message;
    const target = buildConversationPath(
      { conversationId: conversation?.id, bookingId: conversation?.bookingId },
      'CUSTOMER',
    );
    navigate(target, {
      replace: true,
      state: {
        initialConversation: conversation || null,
        initialMessage: message || null,
      },
    });
  };

  const handleSend = async (event) => {
    event?.preventDefault?.();
    const trimmed = draft.trim();
    if (!trimmed || trimmed.length > MAX_LENGTH || sending) {
      return;
    }
    setSending(true);
    setSendError(null);
    try {
      const created = await startConversation({
        listingId,
        providerId: resolvedProviderId,
        body: trimmed,
      });
      if (activeRef.current) {
        navigateToCreated(created);
      }
    } catch (error) {
      if (activeRef.current) {
        setSendError(
          error?.message || 'Unable to start this conversation right now. Please try again.',
        );
      }
    } finally {
      if (activeRef.current) {
        setSending(false);
      }
    }
  };

  const handleSendAttachment = async ({ file, body, onUploadProgress }) => {
    const created = await startConversation({
      listingId,
      providerId: resolvedProviderId,
      body,
      file,
      onUploadProgress,
    });
    if (activeRef.current) {
      navigateToCreated(created);
    }
  };

  const handleChipClick = (starterText) => {
    setDraft(starterText);
    setSendError(null);
    inputRef.current?.focus();
  };

  const handleKeyDown = (event) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      handleSend();
    }
  };

  if (!hasTarget) {
    return (
      <MessagingPageShell role="CUSTOMER" title="New conversation">
        <EmptyState
          title="Select a service or provider first"
          description="Open a service listing or verified provider profile to start an inquiry."
          action={<Link to="/search">Browse services</Link>}
        />
      </MessagingPageShell>
    );
  }

  if (checkingExisting) {
    return (
      <MessagingPageShell role="CUSTOMER" title="New conversation">
        <PageLoader label="Preparing conversation" />
      </MessagingPageShell>
    );
  }

  return (
    <MessagingPageShell role="CUSTOMER" title="New conversation">
      <div className={styles.container}>
        <section className={styles.summaryCard} aria-label="Service inquiry context">
          <div className={styles.summaryMain}>
            {isSafeImageUrl(listing?.coverImageUrl || provider?.image) ? (
              <img
                src={listing?.coverImageUrl || provider?.image}
                alt={summaryTitle}
                className={styles.thumbnail}
              />
            ) : null}
            <div className={styles.summaryText}>
              <p className={styles.summaryEyebrow}>Pre-booking inquiry</p>
              <h2 className={styles.summaryTitle}>{summaryTitle}</h2>
              {summaryMeta ? <p className={styles.summaryMeta}>{summaryMeta}</p> : null}
            </div>
          </div>
          {provider?.isVerified ? (
            <span className={styles.summaryMeta}>Verified provider</span>
          ) : null}
        </section>

        <div className={styles.notices}>
          <p className={styles.noticeBanner}>
            Phone numbers and emails are hidden until your booking is confirmed.
          </p>
          <p className={styles.retentionNotice}>
            Pre-booking inquiries without a booking expire automatically after 7 days.
          </p>
        </div>

        <section className={styles.startersSection} aria-label="Suggested starter messages">
          <p className={styles.startersLabel}>Suggested starter messages</p>
          <div className={styles.chips}>
            {SUGGESTED_STARTERS.map((text) => (
              <button
                key={text}
                type="button"
                className={styles.chip}
                onClick={() => handleChipClick(text)}
                disabled={sending}
              >
                {text}
              </button>
            ))}
          </div>
        </section>

        <form className={styles.composer} onSubmit={handleSend}>
          <label htmlFor={inputId} className={styles.composerLabel}>
            Message
          </label>
          <textarea
            id={inputId}
            ref={inputRef}
            className={styles.input}
            rows={4}
            maxLength={MAX_LENGTH}
            value={draft}
            onChange={(event) => {
              setDraft(event.target.value.slice(0, MAX_LENGTH));
              setSendError(null);
            }}
            onKeyDown={handleKeyDown}
            placeholder="Write your first message to start this conversation..."
            disabled={sending}
          />
          {sendError ? (
            <p className={styles.inlineError} role="alert">{sendError}</p>
          ) : null}
          <div className={styles.composerFooter}>
            <span className={styles.counter}>{draft.length}/{MAX_LENGTH}</span>
            <div className={styles.composerActions}>
              <button
                type="button"
                className={styles.attachButton}
                onClick={() => setAttachmentOpen(true)}
                disabled={sending}
              >
                Attach image
              </button>
              <button type="submit" className={styles.sendButton} disabled={!canSend}>
                {sending ? 'Sending...' : 'Send'}
              </button>
            </div>
          </div>
        </form>

        <ImageAttachmentModal
          open={attachmentOpen}
          onClose={() => setAttachmentOpen(false)}
          onSend={handleSendAttachment}
        />
      </div>
    </MessagingPageShell>
  );
}

export default NewConversationPage;
