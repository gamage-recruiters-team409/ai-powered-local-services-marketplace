import { getSemanticListingId } from '../services/semanticSearchAdapter.js';

const STATUS_LABELS = {
  APPLIED: 'AI interpreted',
  FALLBACK: 'Rule-based fallback',
  FALLBACK_RATE_LIMITED: 'Rate limit fallback',
};

function formatFilterChips(filters = {}) {
  const chips = [];

  if (filters.category) chips.push(`Category: ${filters.category}`);
  if (filters.location) chips.push(`Location: ${filters.location}`);
  if (filters.maxPrice != null) chips.push(`Max price: ${filters.maxPrice}`);
  if (filters.verified) chips.push('Verified providers');
  if (filters.minRating != null) chips.push(`Rating: ${filters.minRating}+`);
  if (filters.date) chips.push(`Date: ${filters.date}`);

  return chips;
}

export function SemanticInterpretationPanel({ interpretation }) {
  const source = interpretation || {};
  const chips = formatFilterChips(source.filters);
  const status = STATUS_LABELS[source.status] || source.status || 'Rule-based fallback';

  return (
    <section className="ai-panel" aria-labelledby="ai-interpretation-heading">
      <div className="ai-panel-heading-row">
        <h2 id="ai-interpretation-heading">AI interpretation</h2>
        <span className="ai-status-chip" data-status={source.status}>
          {status}
        </span>
      </div>
      {source.normalizedQuery && (
        <p className="ai-normalized-query">
          Understood as <strong>{source.normalizedQuery}</strong>
        </p>
      )}
      <div className="ai-chip-row" aria-label="Applied interpretation">
        {chips.map((chip) => (
          <span className="ai-chip ai-chip-applied" key={chip}>
            {chip}
          </span>
        ))}
        {(source.assumptions || []).map((assumption) => (
          <span className="ai-chip ai-chip-note" key={assumption}>
            {assumption}
          </span>
        ))}
        {(source.unsupported || []).map((unsupported) => (
          <span className="ai-chip ai-chip-unsupported" key={unsupported}>
            Not supported: {unsupported}
          </span>
        ))}
      </div>
    </section>
  );
}

export function RankingExplanationPanel({ ranking, results = [] }) {
  const reasons = ranking?.reasonsById || {};
  const mode = ranking?.mode === 'ai_reranked' ? 'AI-assisted order' : 'Rule-based order';

  return (
    <section className="ai-panel ai-ranking-panel" aria-labelledby="ai-ranking-heading">
      <div className="ai-panel-heading-row">
        <h2 id="ai-ranking-heading">Why these results</h2>
        <span className="ai-status-chip" data-status={ranking?.mode}>
          {mode}
        </span>
      </div>
      <p className="ai-ranking-intro">
        Order uses verified status, provider rating, price fit, and location fit. Availability is only
        shown when a provider supplies a real signal.
      </p>
      <ul className="ai-ranking-list">
        {results.map((item) => {
          const listingId = getSemanticListingId(item);
          const reason = (listingId && reasons[listingId]) ||
            'Rule-based order with no additional signal available.';
          return (
            <li className="ai-ranking-item" key={listingId || item.providerId || item.name}>
              <span className="ai-ranking-name">{item.name || listingId || 'Provider'}</span>
              <span className="ai-ranking-reason">{reason.replace(/; /g, ' · ')}</span>
            </li>
          );
        })}
      </ul>
    </section>
  );
}
