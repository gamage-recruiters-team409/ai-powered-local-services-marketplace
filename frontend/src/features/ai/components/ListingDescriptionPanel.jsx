import { useState, useEffect, useCallback, useRef } from 'react';
import { createPortal } from 'react-dom';
import { generateListingDescription } from '../services/aiApi';
import styles from './ListingDescriptionPanel.module.css';

/**
 * Props for ListingDescriptionPanel:
 * @typedef {Object} ListingDescriptionPanelProps
 * @property {boolean} open - Whether the slide-over panel is open.
 * @property {() => void} onClose - Callback when user closes the panel.
 * @property {string} [initialTitle] - Pre-filled service title (max 120 chars).
 * @property {string} [initialCategoryName] - Optional service category name.
 * @property {string} [initialDescription] - Current description for "Improve my current description" mode.
 * @property {(text: string) => void} onUseDescription - Callback receiving the confirmed/edited description.
 */

/**
 * Inner panel content component.
 * Initialises all form and workflow state directly from props upon mounting.
 * Closing the outer panel unmounts this component, guaranteeing a clean reset
 * on subsequent opens without synchronous setState inside effects.
 */
function PanelContent({
  onClose,
  initialTitle = '',
  initialCategoryName = '',
  initialDescription = '',
  onUseDescription
}) {
  // Form input state initialized from props
  const [title, setTitle] = useState(() => initialTitle || '');
  const [keyPoints, setKeyPoints] = useState('');
  const [tone, setTone] = useState('PROFESSIONAL');
  const [length, setLength] = useState('MEDIUM');
  const [useExisting, setUseExisting] = useState(() => Boolean(initialDescription && initialDescription.trim()));

  // Assistant / flow state
  // currentStep: 'form' | 'result'
  const [currentStep, setCurrentStep] = useState('form');
  const [generatedText, setGeneratedText] = useState('');
  const [cached, setCached] = useState(false);
  const [remainingToday, setRemainingToday] = useState(null);
  const [screeningIssues, setScreeningIssues] = useState([]);

  // Async / status state
  const [loading, setLoading] = useState(false);
  const [slowLoading, setSlowLoading] = useState(false);
  const [error, setError] = useState(null);
  const [retryCountdown, setRetryCountdown] = useState(0);

  useEffect(() => {
    if (!loading) return undefined;
    const timer = setTimeout(() => setSlowLoading(true), 8000);
    return () => {
      clearTimeout(timer);
      setSlowLoading(false);
    };
  }, [loading]);

  // References for accessibility & cancel safety
  const panelRef = useRef(null);
  const openerRef = useRef(null);
  const activeRequestIdRef = useRef(0);

  // Focus management on mount and restore on unmount (cleanup)
  useEffect(() => {
    openerRef.current = document.activeElement;

    // Focus first focusable element inside the panel
    if (panelRef.current) {
      const focusable = panelRef.current.querySelector(
        'input, select, textarea, button:not([disabled])'
      );
      if (focusable) {
        focusable.focus();
      }
    }

    return () => {
      // Invalidate any in-flight requests when unmounting (panel closing)
      activeRequestIdRef.current += 1;
      // Restore focus to opener element
      if (openerRef.current && typeof openerRef.current.focus === 'function') {
        openerRef.current.focus();
      }
    };
  }, []);

  // Handle rate limit 429 countdown timer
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

  // Keyboard accessibility: ESC to close, Tab trapping
  useEffect(() => {
    const handleKeyDown = (e) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onClose();
        return;
      }

      if (e.key === 'Tab' && panelRef.current) {
        const focusableElements = panelRef.current.querySelectorAll(
          'button:not([disabled]), [href], input:not([disabled]), select:not([disabled]), textarea:not([disabled]), [tabindex]:not([tabindex="-1"])'
        );
        if (focusableElements.length === 0) return;

        const firstElement = focusableElements[0];
        const lastElement = focusableElements[focusableElements.length - 1];

        if (e.shiftKey) {
          if (document.activeElement === firstElement) {
            e.preventDefault();
            lastElement.focus();
          }
        } else {
          if (document.activeElement === lastElement) {
            e.preventDefault();
            firstElement.focus();
          }
        }
      }
    };

    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, [onClose]);

  // Focus transition when switching steps
  useEffect(() => {
    if (panelRef.current) {
      const focusable = panelRef.current.querySelector(
        'textarea, input, select, button:not([disabled])'
      );
      if (focusable) {
        focusable.focus();
      }
    }
  }, [currentStep]);

  // Core generation logic
  const handleGenerate = useCallback(
    async (isRegenerate = false) => {
      if (!title || !title.trim() || loading || retryCountdown > 0) {
        return;
      }

      const requestId = ++activeRequestIdRef.current;
      setLoading(true);
      setError(null);

      const payload = {
        title: title.trim(),
        categoryName: initialCategoryName ? initialCategoryName.trim() : undefined,
        keyPoints: keyPoints ? keyPoints.trim() : undefined,
        existingDescription: useExisting && initialDescription ? initialDescription.trim() : undefined,
        tone,
        length,
        regenerate: isRegenerate
      };

      try {
        const response = await generateListingDescription(payload);

        // Cancel-safety: ignore response if unmounted or a newer request started
        if (requestId !== activeRequestIdRef.current) {
          return;
        }

        setGeneratedText(response.description || '');
        setCached(Boolean(response.cached));
        setRemainingToday(typeof response.remainingToday === 'number' ? response.remainingToday : null);
        setScreeningIssues(Array.isArray(response.screeningIssues) ? response.screeningIssues : []);
        setCurrentStep('result');
      } catch (err) {
        if (requestId !== activeRequestIdRef.current) {
          return;
        }

        const status = err.status || (err.response && err.response.status);
        const code = err.code || (err.response && err.response.data && err.response.data.error);

        if (status === 429 || code === 'AI_LIMIT_REACHED' || code === 'RATE_LIMITED') {
          const waitTime = err.retryAfterSeconds || 60;
          setRetryCountdown(waitTime);

          if (code === 'AI_LIMIT_REACHED') {
            setError({
              type: 'LIMIT_REACHED',
              title: 'Daily AI limit reached',
              message: 'You have used all AI suggestions for today. Try again tomorrow.'
            });
          } else {
            // RATE_LIMITED or general 429
            setError({
              type: 'RATE_LIMITED',
              title: 'AI is busy right now',
              message: `Too many requests. Please wait ${waitTime}s before trying again.`
            });
          }
        } else if (status === 401 || status === 403 || code === 'ACCESS_DENIED') {
          setError({
            type: 'FORBIDDEN',
            title: 'Permission denied',
            message: 'You need a provider account to use this.'
          });
        } else if (code === 'ECONNABORTED' || status === 504 || code === 'TIMEOUT') {
          setError({
            type: 'TIMEOUT',
            title: 'Request timed out',
            message: 'This is taking longer than expected. Your request may still finish, so try again in a moment.'
          });
        } else if (status === 400 || code === 'AI_INVALID_REQUEST' || code === 'MALFORMED_REQUEST') {
          setError({
            type: 'INVALID_REQUEST',
            title: 'Invalid request',
            message: "We couldn't process that request. Check the title and key points and try again."
          });
        } else {
          setError({
            type: 'UNAVAILABLE',
            title: 'No suggestion available.',
            message: 'You can continue writing your listing manually.'
          });
        }
      } finally {
        if (requestId === activeRequestIdRef.current) {
          setLoading(false);
          setSlowLoading(false);
        }
      }
    },
    [title, initialCategoryName, keyPoints, useExisting, initialDescription, tone, length, loading, retryCountdown]
  );

  const handleUse = () => {
    if (!generatedText || !generatedText.trim() || generatedText.length > 3000) {
      return;
    }
    if (typeof onUseDescription === 'function') {
      onUseDescription(generatedText, title);
    }
    onClose();
  };

  const isFormDisabled = loading || retryCountdown > 0;
  const isTitleBlank = !title || !title.trim();
  const isResultValid = generatedText && generatedText.trim().length > 0 && generatedText.length <= 3000;

  return (
    <div
      className={styles.backdrop}
      onClick={(e) => {
        if (e.target === e.currentTarget) {
          onClose();
        }
      }}
      data-testid="listing-description-panel-backdrop"
    >
      <div
        className={styles.panel}
        role="dialog"
        aria-modal="true"
        aria-labelledby="ai-panel-title"
        ref={panelRef}
      >
        {/* Header */}
        <div className={styles.header}>
          <div className={styles.headerLeft}>
            <h2 id="ai-panel-title" className={styles.title}>
              AI suggestions
            </h2>
            <span className={styles.badge}>
              <svg
                className={styles.badgeIcon}
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="m12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z" />
              </svg>
              AI-generated
            </span>
          </div>
          <button
            type="button"
            className={styles.closeBtn}
            onClick={onClose}
            aria-label="Close AI suggestions panel"
          >
            <svg
              width="18"
              height="18"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        <div className={styles.subHeader}>
          {currentStep === 'result'
            ? 'Based on your draft. Review before using.'
            : 'Draft an engaging and professional service description.'}
        </div>

        {/* Scrollable Body Content */}
        <div className={styles.body}>
          {/* Error / Rate Limit Box (when error present) */}
          {error && (
            <div
              className={`${styles.alertCard} ${
                error.type === 'LIMIT_REACHED' || error.type === 'RATE_LIMITED'
                  ? styles.alertCardWarning
                  : styles.alertCardError
              }`}
              role="alert"
            >
              <div className={styles.alertIcon} aria-hidden="true">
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
                  <circle cx="12" cy="12" r="10" />
                  <line x1="12" y1="8" x2="12" y2="12" />
                  <line x1="12" y1="16" x2="12.01" y2="16" />
                </svg>
              </div>
              <div className={styles.alertCardContent}>
                <h3 className={styles.alertTitle}>{error.title}</h3>
                <p className={styles.alertMessage}>
                  {error.type === 'RATE_LIMITED' && retryCountdown > 0
                    ? `Too many requests. Please wait ${retryCountdown}s before trying again.`
                    : error.message}
                </p>
              </div>
            </div>
          )}

          {/* 1. Loading State */}
          {loading && (
            <div
              className={styles.loadingContainer}
              aria-busy="true"
              aria-live="polite"
              data-testid="loading-state"
            >
              <div className={styles.loadingHeader}>
                <div className={styles.spinner} aria-hidden="true" />
                <div>
                  <h4 className={styles.loadingTitle}>Generating suggestions...</h4>
                  <p className={styles.loadingSubtitle}>This usually takes a few seconds.</p>
                </div>
              </div>
              {slowLoading && (
                <p className={styles.loadingSubtitle} role="status">
                  Still working, this can take up to a minute. Please keep this panel open.
                </p>
              )}
              <div className={styles.skeletonGroup}>
                <div className={styles.skeletonLine} style={{ width: '100%' }} />
                <div className={styles.skeletonLine} style={{ width: '92%' }} />
                <div className={styles.skeletonLine} style={{ width: '85%' }} />
                <div className={styles.skeletonLine} style={{ width: '78%' }} />
                <div className={styles.skeletonLine} style={{ width: '50%' }} />
              </div>
            </div>
          )}

          {/* 2. Result State (Edit mode as in frames) */}
          {!loading && currentStep === 'result' && (
            <>
              {/* Screening issues alert if detected */}
              {screeningIssues.length > 0 && (
                <div className={styles.screeningBox} role="alert" data-testid="screening-box">
                  <div className={styles.screeningHeader}>
                    <svg
                      width="16"
                      height="16"
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      strokeWidth="2"
                      strokeLinecap="round"
                      strokeLinejoin="round"
                    >
                      <path d="m21.73 18-8-14a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z" />
                      <line x1="12" y1="9" x2="12" y2="13" />
                      <line x1="12" y1="17" x2="12.01" y2="17" />
                    </svg>
                    <span>Contact information warning</span>
                  </div>
                  <ul className={styles.screeningList}>
                    {screeningIssues.map((issue, idx) => (
                      <li key={idx}>{issue}</li>
                    ))}
                  </ul>
                </div>
              )}

              {/* Editable Suggested Description */}
              <div className={styles.formGroup}>
                <div className={styles.labelRow}>
                  <label htmlFor="ai-suggested-description" className={styles.label}>
                    SUGGESTED DESCRIPTION
                  </label>
                  <span
                    className={`${styles.charCount} ${
                      generatedText.length > 3000 ? styles.charCountOver : ''
                    }`}
                  >
                    {generatedText.length} / 3000 characters
                  </span>
                </div>
                <textarea
                  id="ai-suggested-description"
                  className={`${styles.textarea} ${styles.resultTextarea}`}
                  value={generatedText}
                  onChange={(e) => setGeneratedText(e.target.value)}
                  placeholder="Generated description..."
                  rows={8}
                />
              </div>

              {/* Metadata row: cache tag, quota, back to settings */}
              <div className={styles.metaRow}>
                <div className={styles.metaInfo}>
                  {cached && <span className={styles.cacheTag}>(From cache)</span>}
                  {typeof remainingToday === 'number' && (
                    <span>
                      {remainingToday} {remainingToday === 1 ? 'generation' : 'generations'} left today
                    </span>
                  )}
                </div>
                <button
                  type="button"
                  className={styles.backBtn}
                  onClick={() => setCurrentStep('form')}
                >
                  Edit settings
                </button>
              </div>

              {/* Advisory note */}
              <div className={styles.noticeBox}>
                <svg
                  className={styles.noticeIcon}
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <circle cx="12" cy="12" r="10" />
                  <line x1="12" y1="16" x2="12" y2="12" />
                  <line x1="12" y1="8" x2="12.01" y2="8" />
                </svg>
                <span>AI suggestions are advisory. Review before publishing.</span>
              </div>
            </>
          )}

          {/* 3. Form State (Edit prompt / settings mode) */}
          {!loading && currentStep === 'form' && (
            <>
              {initialCategoryName && (
                <div className={styles.categoryPill}>
                  <span>Category:</span>
                  <strong>{initialCategoryName}</strong>
                </div>
              )}

              {/* Title Input */}
              <div className={styles.formGroup}>
                <div className={styles.labelRow}>
                  <label htmlFor="ai-form-title" className={styles.label}>
                    Service title *
                  </label>
                  <span className={styles.charCount}>{title.length} / 120</span>
                </div>
                <input
                  id="ai-form-title"
                  type="text"
                  className={styles.input}
                  maxLength={120}
                  value={title}
                  onChange={(e) => setTitle(e.target.value)}
                  placeholder="e.g. Professional AC Repair and Servicing"
                  disabled={isFormDisabled}
                  required
                />
              </div>

              {/* Key Points Input */}
              <div className={styles.formGroup}>
                <div className={styles.labelRow}>
                  <label htmlFor="ai-form-key-points" className={styles.label}>
                    Key points to mention (optional)
                  </label>
                  <span className={styles.charCount}>{keyPoints.length} / 500</span>
                </div>
                <textarea
                  id="ai-form-key-points"
                  className={styles.textarea}
                  maxLength={500}
                  value={keyPoints}
                  onChange={(e) => setKeyPoints(e.target.value)}
                  placeholder="e.g. 5+ years experience, genuine spare parts, emergency visits across Colombo..."
                  disabled={isFormDisabled}
                  rows={3}
                />
                <p className={styles.helperText}>
                  Add a few details (experience, hours, areas) for a more specific description.
                </p>
              </div>

              {/* Tone & Length Selects */}
              <div className={styles.selectRow}>
                <div className={styles.formGroup}>
                  <label htmlFor="ai-form-tone" className={styles.label}>
                    Tone
                  </label>
                  <select
                    id="ai-form-tone"
                    className={styles.select}
                    value={tone}
                    onChange={(e) => setTone(e.target.value)}
                    disabled={isFormDisabled}
                  >
                    <option value="PROFESSIONAL">Professional</option>
                    <option value="FRIENDLY">Friendly</option>
                    <option value="CONCISE">Concise</option>
                    <option value="PERSUASIVE">Persuasive</option>
                  </select>
                </div>

                <div className={styles.formGroup}>
                  <label htmlFor="ai-form-length" className={styles.label}>
                    Length
                  </label>
                  <select
                    id="ai-form-length"
                    className={styles.select}
                    value={length}
                    onChange={(e) => setLength(e.target.value)}
                    disabled={isFormDisabled}
                  >
                    <option value="SHORT">Short (~50-80 words)</option>
                    <option value="MEDIUM">Medium (~100-160 words)</option>
                    <option value="LONG">Long (~200-300 words)</option>
                  </select>
                </div>
              </div>

              {/* Improve Current Description Option */}
              {initialDescription && initialDescription.trim().length > 0 && (
                <div className={styles.checkboxRow}>
                  <input
                    id="ai-use-existing"
                    type="checkbox"
                    className={styles.checkbox}
                    checked={useExisting}
                    onChange={(e) => setUseExisting(e.target.checked)}
                    disabled={isFormDisabled}
                  />
                  <label htmlFor="ai-use-existing" className={styles.checkboxLabel}>
                    Improve my current description
                  </label>
                </div>
              )}

              {/* Advisory disclaimer */}
              <div className={styles.noticeBox}>
                <svg
                  className={styles.noticeIcon}
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  aria-hidden="true"
                >
                  <circle cx="12" cy="12" r="10" />
                  <line x1="12" y1="16" x2="12" y2="12" />
                  <line x1="12" y1="8" x2="12.01" y2="8" />
                </svg>
                <span>AI suggestions are advisory. You review and approve all content.</span>
              </div>
            </>
          )}
        </div>

        {/* Footer Actions */}
        <div className={styles.footer}>
          {currentStep === 'result' ? (
            <>
              <button
                type="button"
                className={styles.secondaryBtn}
                onClick={() => handleGenerate(true)}
                disabled={loading || retryCountdown > 0}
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
                  aria-hidden="true"
                >
                  <path d="M21 12a9 9 0 0 0-9-9 9.75 9.75 0 0 0-6.74 2.74L3 8" />
                  <path d="M3 3v5h5" />
                  <path d="M3 12a9 9 0 0 0 9 9 9.75 9.75 0 0 0 6.74-2.74L21 16" />
                  <path d="M16 21h5v-5" />
                </svg>
                {retryCountdown > 0 ? `Wait ${retryCountdown}s` : 'Regenerate'}
              </button>

              <div style={{ display: 'flex', gap: '8px', alignItems: 'center' }}>
                <button type="button" className={styles.cancelBtn} onClick={onClose}>
                  Cancel
                </button>
                {isResultValid && (
                  <button
                    type="button"
                    className={styles.primaryBtn}
                    onClick={handleUse}
                  >
                    Use this text
                  </button>
                )}
              </div>
            </>
          ) : (
            <>
              {error && error.type !== 'FORBIDDEN' ? (
                <button
                  type="button"
                  className={styles.secondaryBtn}
                  onClick={() => handleGenerate(false)}
                  disabled={loading || retryCountdown > 0}
                >
                  {retryCountdown > 0 ? `Wait ${retryCountdown}s` : 'Try again'}
                </button>
              ) : (
                <button type="button" className={styles.cancelBtn} onClick={onClose}>
                  Cancel
                </button>
              )}

              <button
                type="button"
                className={styles.primaryBtn}
                onClick={() => handleGenerate(false)}
                disabled={isFormDisabled || isTitleBlank}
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
                  aria-hidden="true"
                >
                  <path d="m12 3-1.912 5.813a2 2 0 0 1-1.275 1.275L3 12l5.813 1.912a2 2 0 0 1 1.275 1.275L12 21l1.912-5.813a2 2 0 0 1 1.275-1.275L21 12l-5.813-1.912a2 2 0 0 1-1.275-1.275L12 3Z" />
                </svg>
                Generate description
              </button>
            </>
          )}
        </div>
      </div>
    </div>
  );
}

/**
 * ListingDescriptionPanel
 * Slide-over panel wrapper that conditionally mounts PanelContent when open is true.
 */
export default function ListingDescriptionPanel({
  open,
  onClose,
  initialTitle = '',
  initialCategoryName = '',
  initialDescription = '',
  onUseDescription
}) {
  if (!open) {
    return null;
  }

  return createPortal(
    <PanelContent
      onClose={onClose}
      initialTitle={initialTitle}
      initialCategoryName={initialCategoryName}
      initialDescription={initialDescription}
      onUseDescription={onUseDescription}
    />,
    document.body
  );
}
