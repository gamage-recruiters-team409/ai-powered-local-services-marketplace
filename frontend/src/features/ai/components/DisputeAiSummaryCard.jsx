import { useState, useEffect, useCallback } from 'react';
import { summarizeDispute } from '../services/aiApi';
import styles from './DisputeAiSummaryCard.module.css';

/**
 * Format ISO datetime string or Date object to local time string, e.g. "10:42 AM"
 */
function formatTime(isoString) {
  if (!isoString) return '';
  try {
    const date = new Date(isoString);
    if (Number.isNaN(date.getTime())) return '';
    return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
  } catch {
    return '';
  }
}

/**
 * DisputeAiSummaryCard
 * Displays an AI-assisted summary of a dispute case for admins.
 *
 * Rules:
 * - Never calls API automatically on mount/page load.
 * - Displays "AI-generated · Advisory" tag at all times.
 * - Text rendered strictly as plain text (no dangerouslySetInnerHTML, white-space: pre-wrap).
 * - Shows NO_SHOW DISPUTE badge if otherPartyResponded is false.
 * - Supports expandable text if length > 220 chars.
 * - Displays friendly error messages for 429, 404, 403, 503, and generic errors.
 * - For 429 (rate limit), shows countdown from retryAfterSeconds and disables retry.
 */
const DISPUTE_CATEGORY_LABELS = {
  POOR_QUALITY: 'Poor quality',
  SERVICE_NOT_DELIVERED: 'Service not delivered',
  NO_SHOW: 'No show',
  PRICING_OR_PAYMENT: 'Pricing or payment',
  PROPERTY_DAMAGE: 'Property damage',
  CONDUCT: 'Conduct',
  OTHER: 'Other',
  CUSTOMER_BEHAVIOUR: 'Customer behaviour',
  NON_PAYMENT: 'Non-payment',
};

export default function DisputeAiSummaryCard({ disputeId, category }) {
  const categoryLabel = category ? DISPUTE_CATEGORY_LABELS[category] || null : null;
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState(null);
  const [isExpanded, setIsExpanded] = useState(false);
  const [retryCountdown, setRetryCountdown] = useState(0);

  // Handle countdown for rate limiting (429)
  useEffect(() => {
    if (retryCountdown <= 0) return;
    const timer = setInterval(() => {
      setRetryCountdown((prev) => {
        if (prev <= 1) {
          clearInterval(timer);
          return 0;
        }
        return prev - 1;
      });
    }, 1000);
    return () => clearInterval(timer);
  }, [retryCountdown]);

  const handleGenerate = useCallback(async (isRegenerate = false) => {
    if (!disputeId || loading || retryCountdown > 0) return;

    setLoading(true);
    setError(null);

    try {
      const regenerate = isRegenerate === true;
      const result = await summarizeDispute(
        disputeId,
        regenerate ? { regenerate: true } : undefined
      );
      setData(result);
      setIsExpanded(false);
    } catch (err) {
      const status = err.status || (err.response && err.response.status);
      const code = err.code || (err.response && err.response.data && err.response.data.error);

      if (status === 429 || code === 'AI_LIMIT_REACHED') {
        const waitTime = err.retryAfterSeconds || 60;
        setRetryCountdown(waitTime);
        setError({
          type: 'LIMIT_REACHED',
          title: 'Daily limit reached or cooldown active',
          message: `Too many requests. Please wait ${waitTime}s before trying again.`
        });
      } else if (status === 404 || code === 'DISPUTE_NOT_FOUND') {
        setError({
          type: 'NOT_FOUND',
          title: 'No summary available.',
          message: 'The dispute was not found or has been removed.'
        });
      } else if (status === 403 || code === 'ACCESS_DENIED') {
        setError({
          type: 'FORBIDDEN',
          title: 'No summary available.',
          message: 'You do not have permission to view this dispute summary.'
        });
      } else {
        setError({
          type: 'UNAVAILABLE',
          title: 'No summary available.',
          message: 'AI summary is not available right now. Please try again later.'
        });
      }
    } finally {
      setLoading(false);
    }
  }, [disputeId, loading, retryCountdown]);

  const isLongText = data?.summary && data.summary.length > 220;

  return (
    <div className={styles.card} data-testid="dispute-ai-summary-card">
      {/* Header */}
      <div className={styles.header}>
        <div className={styles.headerLeft}>
          <div className={styles.iconWrapper} aria-hidden="true">
            <svg
              className={styles.icon}
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
            >
              {/* Sparkle icon */}
              <path d="m12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z" />
              <path d="M5 3v4" />
              <path d="M19 17v4" />
              <path d="M3 5h4" />
              <path d="M17 19h4" />
            </svg>
          </div>
          <h3 className={styles.title}>AI summary</h3>
        </div>
        <span className={styles.badge}>AI-generated · Advisory</span>
      </div>

      {/* Body */}
      <div className={styles.body}>
        {/* Dispute category chip derived from current dispute data */}
        {categoryLabel && (
          <span className={styles.noShowBadge} data-testid="dispute-category-badge">
            {categoryLabel}
          </span>
        )}

        {/* 1. Loading State */}
        {loading && (
          <div aria-busy="true" aria-live="polite">
            <div className={styles.loadingStatus}>
              <div className={styles.spinner} />
              <span>Generating summary...</span>
            </div>
            <div className={styles.skeletonGroup}>
              <div className={styles.skeletonLine} style={{ width: '100%' }} />
              <div className={styles.skeletonLine} style={{ width: '92%' }} />
              <div className={styles.skeletonLine} style={{ width: '85%' }} />
              <div className={styles.skeletonLine} style={{ width: '70%' }} />
              <div className={styles.skeletonLine} style={{ width: '45%' }} />
            </div>
          </div>
        )}

        {/* 2. Error State */}
        {!loading && error && (
          <>
            <div className={styles.errorBox} role="alert">
              <div className={styles.errorBoxIcon} aria-hidden="true">
                <svg
                  width="18"
                  height="18"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                >
                  <path d="m21.73 18-8-14a2 2 0 0 0-3.48 0l-8 14A2 2 0 0 0 4 21h16a2 2 0 0 0 1.73-3Z" />
                  <line x1="12" y1="9" x2="12" y2="13" />
                  <line x1="12" y1="17" x2="12.01" y2="17" />
                </svg>
              </div>
              <div className={styles.errorContent}>
                <h4 className={styles.errorTitle}>{error.title}</h4>
                <p className={styles.errorMessage}>
                  {retryCountdown > 0
                    ? `Too many requests. Please wait ${retryCountdown}s before trying again.`
                    : error.message}
                </p>
              </div>
            </div>

            {error.type !== 'NOT_FOUND' && error.type !== 'FORBIDDEN' && (
              <button
                type="button"
                className={styles.retryBtn}
                onClick={() => handleGenerate(false)}
                disabled={retryCountdown > 0}
              >
                <svg
                  width="13"
                  height="13"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                >
                  <path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
                  <path d="M3 3v5h5" />
                  <path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16" />
                  <path d="M16 21h5v-5" />
                </svg>
                {retryCountdown > 0 ? `Wait ${retryCountdown}s` : 'Try again'}
              </button>
            )}
          </>
        )}

        {/* 3. Result State */}
        {!loading && data && (
          <>
            <div className={styles.summaryContainer}>
              <div className={!isExpanded && isLongText ? styles.collapsed : undefined}>
                <p className={styles.summaryText}>{data.summary}</p>
                {!isExpanded && isLongText && <div className={styles.fadeOverlay} />}
              </div>

              {isLongText && (
                <button
                  type="button"
                  className={styles.toggleExpandBtn}
                  onClick={() => setIsExpanded(!isExpanded)}
                  aria-expanded={isExpanded}
                >
                  {isExpanded ? (
                    <>
                      Show less{' '}
                      <svg
                        width="14"
                        height="14"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                      >
                        <path d="m18 15-6-6-6 6" />
                      </svg>
                    </>
                  ) : (
                    <>
                      Show full summary{' '}
                      <svg
                        width="14"
                        height="14"
                        viewBox="0 0 24 24"
                        fill="none"
                        stroke="currentColor"
                        strokeWidth="2"
                        strokeLinecap="round"
                        strokeLinejoin="round"
                      >
                        <path d="m6 9 6 6 6-6" />
                      </svg>
                    </>
                  )}
                </button>
              )}
            </div>

            <div className={styles.actionBar}>
              <div className={styles.metaInfo}>
                {data.generatedAt && (
                  <span>Generated at {formatTime(data.generatedAt)}</span>
                )}
                {data.cached && (
                  <span className={styles.cacheTag}>(From cache)</span>
                )}
                {typeof data.remainingToday === 'number' && (
                  <span className={styles.remainingQuota}>
                    • {data.remainingToday} {data.remainingToday === 1 ? 'summary' : 'summaries'} left today
                  </span>
                )}
              </div>

              <button
                type="button"
                className={styles.regenerateBtn}
                onClick={() => handleGenerate(true)}
                disabled={loading || retryCountdown > 0}
              >
                <svg
                  width="13"
                  height="13"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                >
                  <path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
                  <path d="M3 3v5h5" />
                  <path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16" />
                  <path d="M16 21h5v-5" />
                </svg>
                {retryCountdown > 0 ? `Wait ${retryCountdown}s` : 'Regenerate'}
              </button>
            </div>
          </>
        )}

        {/* 4. Default State (Initial) */}
        {!loading && !error && !data && (
          <>
            <div>
              <h4 className={styles.defaultHeading}>No summary yet.</h4>
              <p className={styles.defaultDescription}>
                Generate a short summary of the booking, chat and evidence for this case.
              </p>
            </div>
            <button
              type="button"
              className={styles.generateBtn}
              onClick={() => handleGenerate(false)}
            >
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
              >
                <path d="m12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z" />
              </svg>
              Generate summary
            </button>
          </>
        )}
      </div>

      {/* Footer */}
      <div className={styles.footer}>
        <svg
          className={styles.footerIcon}
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="2"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          <circle cx="12" cy="12" r="10" />
          <line x1="12" y1="16" x2="12" y2="12" />
          <line x1="12" y1="8" x2="12.01" y2="8" />
        </svg>
        <span>AI summaries are advisory. You make the final decision.</span>
      </div>
    </div>
  );
}
