import { useContext, useEffect, useMemo, useState } from 'react';
import { Link } from 'react-router-dom';

import { PublicLayout } from '../../../shared/layouts/public';
import { resolveAccountNavigation } from '../../../shared/layouts/public/accountNavigation';
import AiKeySetup from '../../../shared/components/ai/AiKeySetup';
import { getAiKeyStatus } from '../../../shared/services/aiKeyApi';
import { AuthContext } from '../../auth/context/authContextValue';
import SearchResultCard from '../components/SearchResultCard.jsx';
import { useCustomerFavourites } from '../hooks/useCustomerFavourites';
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
  recordAiMatchClick,
} from '../services/semanticSearchAdapter.js';
import '../styles/search-discovery.css';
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
  const auth = useContext(AuthContext);
  const signedInUser = auth?.isAuthenticated && auth?.user ? auth.user : null;
  const {
    favouritesUnavailable,
    isFavouriteTypeAvailable,
    isFavourited,
    retryFavourites,
    showFavourite,
    toggleFavourite,
  } = useCustomerFavourites();
  const { items: accountMenuItems, showBecomeProvider } = useMemo(
    () => resolveAccountNavigation(signedInUser, Boolean(auth?.mustChangePassword)),
    [auth?.mustChangePassword, signedInUser],
  );

  const [query, setQuery] = useState(getInitialValues().query);
  const [location, setLocation] = useState(getInitialValues().location);
  const [activeSearch, setActiveSearch] = useState(getInitialValues());
  const [hasSearched, setHasSearched] = useState(isFixtureModeEnabled());
  const [page, setPage] = useState(0);
  const [response, setResponse] = useState(null);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState('');
  const [searchNonce, setSearchNonce] = useState(0);
  const [keyLookup, setKeyLookup] = useState({ userId: null, nonce: 0, status: null, error: '' });
  const [keyNonce, setKeyNonce] = useState(0);

  useEffect(() => {
    if (!signedInUser) return undefined;

    const userId = signedInUser.id;
    const nonce = keyNonce;
    let cancelled = false;

    getAiKeyStatus()
      .then((status) => {
        if (!cancelled) setKeyLookup({ userId, nonce, status, error: '' });
      })
      .catch(() => {
        if (!cancelled) {
          setKeyLookup({
            userId,
            nonce,
            status: null,
            error: 'We could not load your Gemini key status.',
          });
        }
      });

    return () => {
      cancelled = true;
    };
  }, [signedInUser, keyNonce]);

  const keyLoading =
    Boolean(signedInUser) &&
    (keyLookup.userId !== signedInUser.id || keyLookup.nonce !== keyNonce);
  const keyStatus = signedInUser ? keyLookup.status : null;
  const keyError = signedInUser && !keyLoading ? keyLookup.error : '';
  const hasAiAccess = Boolean(
    signedInUser && !keyLoading && !keyError && keyStatus?.configured,
  );

  useEffect(() => {
    if (!hasAiAccess || !hasSearched || !activeSearch.query.trim()) return undefined;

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
  }, [activeSearch, hasAiAccess, hasSearched, page, searchNonce]);

  const handleSubmit = (event) => {
    event.preventDefault();
    const trimmedQuery = query.trim();
    if (!trimmedQuery || !hasAiAccess) return;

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

  const handleCityChange = (city) => {
    setLocation(city);
    if (hasSearched && query.trim()) {
      setActiveSearch({ query: query.trim(), location: city });
      setPage(0);
      setSearchNonce((current) => current + 1);
    }
  };

  const handleKeyChange = (status) => {
    setKeyLookup({
      userId: signedInUser?.id ?? null,
      nonce: keyNonce,
      status,
      error: '',
    });
    if (!status?.configured) {
      setHasSearched(false);
      setResponse(null);
      setError('');
    }
  };

  const resultCount = response?.totalCount ?? 0;
  const pageCount = response?.pageCount ?? 0;

  return (
    <PublicLayout
      selectedCity={location || 'Colombo'}
      onCityChange={handleCityChange}
      user={signedInUser}
      accountMenuItems={accountMenuItems}
      showBecomeProvider={showBecomeProvider}
      onLogout={auth?.logout}
    >
      <div className="ai-search-shell">
        <div className="ai-search-page">
          <section className="ai-search-hero" aria-labelledby="ai-search-title">
            <div className="ai-search-hero-copy">
              <span className="ai-eyebrow">
                <span className="ai-eyebrow-dot" aria-hidden="true" />
                AI-assisted discovery
              </span>
              <h1 id="ai-search-title">
                Tell us what you need.
                <span>We&apos;ll make sense of it.</span>
              </h1>
              <p>
                Describe the job in your own words. We turn it into supported filters, rank real
                marketplace listings, and show you why each provider fits.
              </p>
              <div className="ai-hero-actions">
                <a className="ai-hero-primary" href="#ai-search-workspace">
                  Start an AI search
                </a>
                <Link className="ai-hero-secondary" to="/search">
                  Browse classic search
                </Link>
              </div>
              <ul className="ai-hero-points">
                <li>Your own Gemini key</li>
                <li>Real marketplace results</li>
                <li>Rule-based ranking</li>
              </ul>
            </div>

            <div className="ai-hero-visual" aria-hidden="true">
              <div className="ai-hero-glow" />
              <div className="ai-prompt-card">
                <span className="ai-prompt-label">You type</span>
                <p>&ldquo;I need a verified plumber in Colombo this weekend under Rs. 5,000.&rdquo;</p>
              </div>
              <div className="ai-filter-card">
                <span className="ai-filter-title">We understand</span>
                <div className="ai-filter-pills">
                  <span>Plumbing</span>
                  <span>Colombo</span>
                  <span>Verified</span>
                  <span>Max Rs. 5,000</span>
                </div>
                <div className="ai-filter-foot">
                  <span className="ai-filter-check">✓</span>
                  Ranked with clear reasons
                </div>
              </div>
            </div>
          </section>

          <div className="ai-search-workspace" id="ai-search-workspace">
            <div className="ai-workspace-heading">
              <div>
                <span className="ai-workspace-kicker">Step {hasAiAccess ? '2' : '1'} of 2</span>
                <h2>{hasAiAccess ? 'Describe your job' : 'Connect your AI search key'}</h2>
              </div>
              <Link className="ai-workspace-link" to="/search">
                Prefer filters? Use classic search →
              </Link>
            </div>

            {!signedInUser && (
              <AiKeySetup authenticated={false} onChange={handleKeyChange} />
            )}

            {signedInUser && keyLoading && (
              <div className="ai-key-loading" role="status">
                <span className="ai-spinner" aria-hidden="true" />
                Checking your Gemini key…
              </div>
            )}

            {signedInUser && !keyLoading && keyError && (
              <div className="ai-key-error" role="alert">
                <p>{keyError}</p>
                <button type="button" onClick={() => setKeyNonce((current) => current + 1)}>
                  Try again
                </button>
              </div>
            )}

            {signedInUser && !keyLoading && !keyError && (!keyStatus?.configured || keyStatus?.decryptable === false) && (
              <AiKeySetup
                authenticated
                configured={Boolean(keyStatus?.configured)}
                decryptable={keyStatus?.decryptable !== false}
                hint={keyStatus?.hint}
                updatedAt={keyStatus?.updatedAt}
                onChange={handleKeyChange}
              />
            )}

            {signedInUser && !keyLoading && !keyError && keyStatus?.configured && keyStatus?.decryptable !== false && (
              <>
                <div className="ai-connected-strip">
                  <span className="ai-connected-icon" aria-hidden="true">
                    ✓
                  </span>
                  <div>
                    <strong>Gemini connected</strong>
                    <span>{keyStatus.hint || 'Your API key is saved securely.'}</span>
                  </div>
                  <Link to="/customer/account/profile">Manage key</Link>
                </div>

                <form className="ai-search-form" onSubmit={handleSubmit} role="search">
                  <div className="ai-search-field ai-search-field-query">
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
                  <span aria-hidden="true">🔒</span>
                  Queries stay in this page session. Do not enter phone numbers, email addresses, or
                  street addresses.
                </p>

                {hasSearched && (
                  <>
                    <div className="ai-search-summary">
                      <p>
                        Results for <strong>{activeSearch.query}</strong>
                        {activeSearch.location ? ` in ${activeSearch.location}` : ''}
                      </p>
                      <button type="button" onClick={handleReset}>
                        New search
                      </button>
                    </div>

                    <div className="ai-results-layout">
                      <aside className="ai-explanation-column">
                        {response && (
                          <SemanticInterpretationPanel interpretation={response.interpretation} />
                        )}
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

                        {favouritesUnavailable && (
                          <p className="ai-key-error" role="status">
                            Saved favorites are temporarily unavailable.{' '}
                            <button type="button" className="reset-all-btn" onClick={retryFavourites}>
                              Retry favorites
                            </button>
                          </p>
                        )}

                        {response?.isFixture && (
                          <p className="ai-fixture-notice">
                            Fixture mode is on. These are demo providers, not live marketplace
                            results.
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
                                <SearchResultCard
                                  key={item.id || item.providerId}
                                  item={item}
                                  isFavouriteTypeAvailable={isFavouriteTypeAvailable}
                                  isFavourited={isFavourited}
                                  onToggleFavourite={toggleFavourite}
                                  showFavourite={showFavourite}
                                  onProfileClick={(clicked) =>
                                    recordAiMatchClick({
                                      query: activeSearch.query,
                                      location: activeSearch.location,
                                      providerId: clicked.providerId || clicked.id,
                                    })
                                  }
                                />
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
                  </>
                )}
              </>
            )}
          </div>
        </div>
      </div>
    </PublicLayout>
  );
}

export default AiSearchPage;
