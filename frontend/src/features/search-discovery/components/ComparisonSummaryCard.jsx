import { useEffect, useMemo, useState } from 'react';
import { isFixtureModeEnabled } from '../services/searchAdapter';
import {
  buildLocalComparisonSummary,
  fetchComparisonSummary,
} from '../services/comparisonSummaryApi.js';

export function ComparisonSummaryCard({ providers = [] }) {
  const [remoteState, setRemoteState] = useState(null);
  const [retryKey, setRetryKey] = useState(0);

  const listingIds = useMemo(
    () =>
      providers
        .map((provider) => provider?.listingId)
        .filter((listingId) => typeof listingId === 'string' && listingId.trim()),
    [providers],
  );
  const listingKey = listingIds.join('|');
  const requestKey = `${listingKey}#${retryKey}`;
  const canUseAi = listingIds.length >= 2 && !isFixtureModeEnabled();
  const localSummary = useMemo(
    () => buildLocalComparisonSummary(providers),
    [providers],
  );

  useEffect(() => {
    if (!canUseAi) {
      return undefined;
    }

    let cancelled = false;
    const controller = new AbortController();

    fetchComparisonSummary({
      listingIds: listingKey.split('|'),
      signal: controller.signal,
    })
      .then((result) => {
        if (cancelled) return;
        setRemoteState({ key: requestKey, failed: false, result });
      })
      .catch((failure) => {
        if (cancelled || failure?.name === 'CanceledError') return;
        setRemoteState({ key: requestKey, failed: true, result: null });
      });

    return () => {
      cancelled = true;
      controller.abort();
    };
  }, [canUseAi, listingKey, requestKey]);

  const requestIsCurrent = remoteState?.key === requestKey;
  const isLoading = canUseAi && !requestIsCurrent;
  const remoteResult = canUseAi && requestIsCurrent && !remoteState.failed
    ? remoteState.result
    : null;
  const isFallback = canUseAi && requestIsCurrent
    && (remoteState.failed || remoteResult?.status !== 'APPLIED');
  const summary = remoteResult?.summary || localSummary;
  const status = remoteResult?.status || (isFallback ? 'FALLBACK' : 'LOCAL');
  const isAi = status === 'APPLIED';

  return (
    <section
      className="comparison-ai-summary"
      aria-labelledby="comparison-ai-summary-title"
      aria-busy={isLoading}
    >
      <div className="comparison-ai-summary-heading">
        <div>
          <span className="comparison-ai-summary-eyebrow">
            {isAi ? 'AI comparison' : 'Comparison summary'}
          </span>
          <h3 id="comparison-ai-summary-title">
            {isAi ? 'What stands out in your shortlist' : 'Quick comparison'}
          </h3>
        </div>
        {canUseAi && (
          <button
            type="button"
            className="comparison-ai-summary-refresh"
            onClick={() => setRetryKey((value) => value + 1)}
            disabled={isLoading}
          >
            {isLoading ? 'Refreshing…' : 'Refresh summary'}
          </button>
        )}
      </div>

      {isLoading ? (
        <p className="comparison-ai-summary-loading" role="status">
          Preparing an AI comparison from the selected provider details…
        </p>
      ) : (
        <p className="comparison-ai-summary-text">{summary}</p>
      )}

      {!isLoading && isFallback && (
        <p className="comparison-ai-summary-note" role="status">
          AI summary is temporarily unavailable. Showing a quick summary instead.
        </p>
      )}
    </section>
  );
}

export default ComparisonSummaryCard;
