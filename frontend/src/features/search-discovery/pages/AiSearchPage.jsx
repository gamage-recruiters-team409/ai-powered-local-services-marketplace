import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';

import LocalServeFooter from '../components/LocalServeFooter.jsx';
import LocalServeNavbar from '../components/LocalServeNavbar.jsx';
import SearchResultCard from '../components/SearchResultCard.jsx';
import {
  SearchEmptyState,
  SearchErrorState,
  SearchResultSkeleton,
} from '../components/SearchResultsState.jsx';
import {
  RankingExplanationPanel,
  SemanticInterpretationPanel,
} from '../components/SemanticSearchPanels.jsx';
import {
  DEFAULT_SEMANTIC_SIZE,
  fetchSemanticSearchResults,
  isFixtureModeEnabled,
} from '../services/semanticSearchAdapter.js';
import '../styles/ai-search.css';

const LIVE_DEFAULTS = { query: '', location: '' };
const FIXTURE_DEFAULTS = {
  query: 'Home cleaning',
  location: 'Austin, TX 78701',
};

function getInitialValues() {
  return isFixtureModeEnabled() ? FIXTURE_DEFAULTS : LIVE_DEFAULTS;
}

export function AiSearchPage() {
  const [query, setQuery] = useState(getInitialValues().query);
  const [location, setLocation] = useState(getInitialValues().location);
  const [activeSearch, setActiveSearch] = useState(getInitialValues());
  const [hasSearched, setHasSearched] = useState(isFixtureModeEnabled());
  const [page, setPage] = useState(0);
  const [response, setResponse] = useState(null);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState('');
  const [searchNonce, setSearchNonce] = useState(0);

  useEffect(() => {
    if (!hasSearched || !activeSearch.query.trim()) return undefined;

    let cancelled = false;

    async function loadData() {
      setIsLoading(true);
      setError('');
      try {
        const data = await fetchSemanticSearchResults({
          query: activeSearch.query,
          location: activeSearch.location,
          page,
          size: DEFAULT_SEMANTIC_SIZE,
        });
        if (!cancelled) setResponse(data);
      } catch (failure) {
        if (cancelled) return;
        setResponse(null);
        setError(failure?.message || 'AI search could not be completed. Please try again.');
      } finally {
        if (!cancelled) setIsLoading(false);
      }
    }

    loadData();

    return () => {
      cancelled = true;
    };
  }, [activeSearch, hasSearched, page, searchNonce]);

  const handleSubmit = (event) => {
    event.preventDefault();
    const trimmedQuery = query.trim();
    if (!trimmedQuery) return;

    setActiveSearch({ query: trimmedQuery, location: location.trim() });
    setPage(0);
    setHasSearched(true);
    setSearchNonce((current) => current + 1);
  };

  const handleReset = () => {
    setQuery('');
    setLocation('');
    setActiveSearch(LIVE_DEFAULTS);
    setResponse(null);
    setError('');
    setHasSearched(false);
    setPage(0);
  };

  const handleRetry = () => {
    setSearchNonce((current) => current + 1);
  };

  const resultCount = response?.totalCount ?? 0;
  const pageCount = response?.pageCount ?? 0;

  return (
    <div className="localserve-page-wrapper ai-search-page">
      <LocalServeNavbar />
      <main className="ai-search-main">
        <section className="ai-search-hero" aria-labelledby="ai-search-title">
          <div className="ai-search-hero-copy">
            <span className="ai-eyebrow">AI-assisted discovery</span>
            <h1 id="ai-search-title">Describe the service you need</h1>
            <p>
              Ask in plain language. We turn it into supported filters, keep the results rule-based,
              and explain the order.
            </p>
          </div>
          <Link className="ai-classic-link" to="/search">
            Classic search
          </Link>
        </section>

        <form className="ai-search-form" onSubmit={handleSubmit} role="search">
          <div className="ai-search-field">
            <label htmlFor="ai-search-query">WHAT DO YOU NEED?</label>
            <input
              id="ai-search-query"
              type="text"
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              placeholder="e.g. reliable plumber near Colombo"
              maxLength={120}
            />
          </div>
          <div className="ai-search-field">
            <label htmlFor="ai-search-location">WHERE?</label>
            <input
              id="ai-search-location"
              type="text"
              value={location}
              onChange={(event) => setLocation(event.target.value)}
              placeholder="City or area"
              maxLength={120}
            />
          </div>
          <button type="submit" disabled={!query.trim() || isLoading}>
            {isLoading ? 'Searching…' : 'Find matches'}
          </button>
        </form>

        <p className="ai-privacy-note">
          Queries stay in this page session. Do not enter phone numbers, email addresses, or street
          addresses.
        </p>

        {hasSearched && (
          <div className="ai-results-layout">
            <aside className="ai-explanation-column">
              {response && <SemanticInterpretationPanel interpretation={response.interpretation} />}
              {response && (
                <RankingExplanationPanel
                  ranking={response.ranking}
                  results={response.results}
                />
              )}
            </aside>

            <section className="ai-results-column" aria-live="polite">
              <div className="ai-results-title-row">
                <h2>Matches</h2>
                <span>
                  {resultCount} {resultCount === 1 ? 'provider' : 'providers'}
                </span>
              </div>

              {response?.isFixture && (
                <p className="ai-fixture-notice">
                  Fixture mode is on. These are demo providers, not live marketplace results.
                </p>
              )}

              {isLoading && (
                <div className="ai-result-list">
                  {[0, 1, 2].map((key) => (
                    <SearchResultSkeleton key={key} />
                  ))}
                </div>
              )}

              {!isLoading && error && (
                <SearchErrorState error={error} onRetry={handleRetry} />
              )}

              {!isLoading && !error && response?.results?.length === 0 && (
                <SearchEmptyState query={activeSearch.query} onReset={handleReset} />
              )}

              {!isLoading && !error && response?.results?.length > 0 && (
                <>
                  <div className="ai-result-list">
                    {response.results.map((item) => (
                      <SearchResultCard key={item.id || item.providerId} item={item} />
                    ))}
                  </div>
                  <div className="ai-pagination">
                    <button
                      type="button"
                      onClick={() => setPage((current) => Math.max(0, current - 1))}
                      disabled={page <= 0}
                    >
                      Previous
                    </button>
                    <span>
                      Page {page + 1} of {Math.max(pageCount, 1)}
                    </span>
                    <button
                      type="button"
                      onClick={() => setPage((current) => current + 1)}
                      disabled={page + 1 >= pageCount}
                    >
                      Next
                    </button>
                  </div>
                </>
              )}
            </section>
          </div>
        )}
      </main>
      <LocalServeFooter />
    </div>
  );
}

export default AiSearchPage;
