import { useState, useEffect, useRef, useContext, useMemo } from 'react';
import { useSearchParams } from 'react-router-dom';
import { PublicLayout } from '../../../shared/layouts/public';
import { resolveAccountNavigation } from '../../../shared/layouts/public/accountNavigation';
import { AuthContext } from '../../auth/context/authContextValue';
import { fetchSearchResults, isFixtureModeEnabled } from '../services/searchAdapter';
import { fetchRecommendations } from '../services/recommendationsApi';
import { resolveCategoryId } from '../services/categoryCatalogApi.js';
import SearchInputHeader from '../components/SearchInputHeader';
import SearchFiltersSidebar from '../components/SearchFiltersSidebar';
import SearchResultCard from '../components/SearchResultCard';
import SearchComparisonBanner from '../components/SearchComparisonBanner';
import FeaturePendingModal from '../components/FeaturePendingModal';
import ProviderComparisonModal from '../components/ProviderComparisonModal';
import { useCustomerFavourites } from '../hooks/useCustomerFavourites';
import SearchQueryOverlay from '../components/SearchQueryOverlay';
import FilterDrawer from '../components/FilterDrawer';
import {
  SearchResultSkeleton,
  SearchEmptyState,
  SearchErrorState,
} from '../components/SearchResultsState';
import '../styles/search-discovery.css';

const PAGE_SIZE = 12;

const DEFAULT_FILTERS = {
  standardClean: true,
  deepClean: false,
  moveOutClean: false,
  recurringClean: false,
  verifiedOnly: true,
  budgetMax: 60,
  availability: 'any',
  highRating: false,
  backgroundChecked: false,
  distance: '5',
};

// "Clear all" removes every restriction (as opposed to Reset, which restores
// the default filters). Budget and distance move to their widest values so no
// provider is excluded.
const CLEARED_FILTERS = {
  standardClean: false,
  deepClean: false,
  moveOutClean: false,
  recurringClean: false,
  verifiedOnly: false,
  budgetMax: 80,
  availability: 'any',
  highRating: false,
  backgroundChecked: false,
  distance: '25',
};

const FIXTURE_DEFAULT_QUERY = 'Home cleaning';
const FIXTURE_DEFAULT_LOCATION = 'Austin, TX 78701';
const LIVE_DEFAULT_QUERY = '';
const LIVE_DEFAULT_LOCATION = '';

function getDefaultSearchValues() {
  if (isFixtureModeEnabled()) {
    return { query: FIXTURE_DEFAULT_QUERY, location: FIXTURE_DEFAULT_LOCATION };
  }

  return { query: LIVE_DEFAULT_QUERY, location: LIVE_DEFAULT_LOCATION };
}

function getPaginationItems(currentPage, totalPages, siblingCount = 1) {
  if (totalPages <= 0) {
    return [];
  }

  const visiblePages = new Set([0, totalPages - 1]);
  const firstNearbyPage = Math.max(0, currentPage - siblingCount);
  const lastNearbyPage = Math.min(totalPages - 1, currentPage + siblingCount);

  for (let pageIndex = firstNearbyPage; pageIndex <= lastNearbyPage; pageIndex += 1) {
    visiblePages.add(pageIndex);
  }

  const sortedPages = [...visiblePages].sort((a, b) => a - b);
  const items = [];

  sortedPages.forEach((pageIndex, index) => {
    if (index > 0 && pageIndex - sortedPages[index - 1] > 1) {
      items.push(`gap-${pageIndex}`);
    }
    items.push(pageIndex);
  });

  return items;
}

/**
 * Main Search Results Page matching the approved LocalServe design.
 * Features full-width responsive header/footer, sidebar filters,
 * provider cards with authentic images, comparison tray, and pagination.
 */
function parsePage(value) {
  const parsed = Number(value);
  return Number.isInteger(parsed) && parsed >= 0 ? parsed : 0;
}

export function SearchResultsPage() {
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

  const [searchParams] = useSearchParams();
  const [defaultSearchValues] = useState(getDefaultSearchValues);
  const initialQuery = searchParams.get('q') ?? defaultSearchValues.query;
  const initialLocation = searchParams.get('location') ?? defaultSearchValues.location;
  const initialCategory = searchParams.get('category') ?? '';
  const initialSort = searchParams.get('sort') ?? 'recommended';
  const initialPage = parsePage(searchParams.get('page'));

  const [query, setQuery] = useState(initialQuery);
  const [location, setLocation] = useState(initialLocation);
  const [activeQuery, setActiveQuery] = useState(initialQuery);
  const [activeLocation, setActiveLocation] = useState(initialLocation);
  const [activeCategory, setActiveCategory] = useState(initialCategory);
  const [coordinates, setCoordinates] = useState(null);
  const [sortBy, setSortBy] = useState(initialSort);
  const [filters, setFilters] = useState(DEFAULT_FILTERS);
  const [page, setPage] = useState(initialPage);
  const [pageSize, setPageSize] = useState(PAGE_SIZE);
  const [isOverlayOpen, setIsOverlayOpen] = useState(false);
  const [isFilterDrawerOpen, setIsFilterDrawerOpen] = useState(false);

  const [results, setResults] = useState([]);
  const [totalCount, setTotalCount] = useState(3);
  const [isLoading, setIsLoading] = useState(true);
  const [error, setError] = useState(null);
  const [isFixture, setIsFixture] = useState(false);
  const [isLive, setIsLive] = useState(false);
  const [unsupportedFilters, setUnsupportedFilters] = useState([]);
  const [selectedProviders, setSelectedProviders] = useState([]);
  const [recommendations, setRecommendations] = useState([]);
  // Incremented by every explicit Search / Retry / Reset action so the request
  // effect runs even when the query and filters are unchanged.
  const [searchNonce, setSearchNonce] = useState(0);

  // Selection limit notice modal
  const [modalState, setModalState] = useState({
    isOpen: false,
    title: '',
    message: '',
    badgeText: '',
  });
  // Ref to the element that last opened the modal; focus is restored on close.
  const modalTriggerRef = useRef(null);

  // Comparison dialog state. The trigger and a stable fallback are kept so
  // focus can return somewhere sensible if the shortlist becomes empty.
  const [isComparisonOpen, setIsComparisonOpen] = useState(false);
  const comparisonTriggerRef = useRef(null);
  const resultsSectionRef = useRef(null);
  const wasComparisonOpenRef = useRef(false);

  useEffect(() => {
    if (wasComparisonOpenRef.current && !isComparisonOpen) {
      const trigger = comparisonTriggerRef.current;

      if (trigger?.isConnected && !trigger.disabled) {
        trigger.focus();
      } else {
        resultsSectionRef.current?.focus();
      }
    }

    wasComparisonOpenRef.current = isComparisonOpen;
  }, [isComparisonOpen]);

  useEffect(() => {
    let cancelled = false;
    fetchRecommendations()
      .then((data) => {
        if (!cancelled) setRecommendations(data.results ?? []);
      })
      .catch(() => {
        if (!cancelled) setRecommendations([]);
      });
    return () => {
      cancelled = true;
    };
  }, []);

  useEffect(() => {
    let isCancelled = false;

    async function loadData() {
      setIsLoading(true);
      setError(null);
      try {
        const resolvedCategory = activeCategory
          ? await resolveCategoryId(activeCategory)
          : '';
        if (isCancelled) return;
        const data = await fetchSearchResults({
          query: activeQuery,
          location: activeLocation,
          category: resolvedCategory,
          filters,
          sortBy,
          page,
          size: pageSize,
          coordinates,
        });
        if (!isCancelled) {
          const items = data.results || [];
          const responseSize =
            Number.isInteger(data.size) && data.size > 0 ? data.size : pageSize;
          setResults(items);
          setTotalCount(data.totalCount ?? items.length);
          setPageSize(responseSize);
          setIsFixture(Boolean(data.isFixture));
          setIsLive(Boolean(data.isLive));
          setUnsupportedFilters(
            Array.isArray(data.unsupportedFilters) ? data.unsupportedFilters : [],
          );

          // Seed default comparison on initial load
          setSelectedProviders((prev) => {
            if (prev.length === 0) {
              return items.filter((item) => item.inComparison);
            }
            return prev;
          });
          setError(null);
        }
      } catch (err) {
        if (!isCancelled) {
          console.error('[SearchResultsPage] Search error:', err);
          // A failed request must not leave results from a previous successful
          // search visible as if they were the current result set.
          setResults([]);
          setTotalCount(0);
          setSelectedProviders([]);
          setIsFixture(false);
          setIsLive(false);
          setUnsupportedFilters([]);
          setError('Failed to fetch provider listings. Please try again.');
        }
      } finally {
        if (!isCancelled) {
          setIsLoading(false);
        }
      }
    }

    loadData();

    return () => {
      isCancelled = true;
    };
  }, [activeQuery, activeLocation, activeCategory, filters, sortBy, page, pageSize, searchNonce, coordinates]);

  const handleSearchSubmit = ({ query: newQuery, location: newLocation, category }) => {
    setIsLoading(true);
    setPage(0);
    setCoordinates(null);
    setActiveQuery(newQuery);
    setActiveLocation(newLocation);
    setActiveCategory(category ?? activeCategory);
    setSearchNonce((n) => n + 1);
  };

  const handleOverlaySearch = ({ query: newQuery, location: newLocation, coordinates: coords }) => {
    setQuery(newQuery);
    setLocation(newLocation);
    setIsLoading(true);
    setPage(0);
    setActiveQuery(newQuery);
    setActiveLocation(newLocation);
    setActiveCategory('');
    setCoordinates(coords ?? null);
    setSearchNonce((n) => n + 1);
  };

  const handleFilterChange = (key, value) => {
    setIsLoading(true);
    setPage(0);
    setFilters((prev) => ({
      ...prev,
      [key]: value,
    }));
  };

  const handleSortChange = (value) => {
    setIsLoading(true);
    setPage(0);
    setSortBy(value);
  };

  const handleClearAllChips = () => {
    setIsLoading(true);
    setPage(0);
    setFilters(CLEARED_FILTERS);
    setSearchNonce((n) => n + 1);
  };

  const handleResetAll = () => {
    const defaults = getDefaultSearchValues();
    setQuery(defaults.query);
    setLocation(defaults.location);
    setIsLoading(true);
    setPage(0);
    setActiveQuery(defaults.query);
    setActiveLocation(defaults.location);
    setActiveCategory('');
    setSortBy('recommended');
    setFilters(DEFAULT_FILTERS);
    setSearchNonce((n) => n + 1);
  };

  const totalPages = Math.ceil(totalCount / pageSize);
  const paginationItems = getPaginationItems(page, totalPages);

  const handlePageChange = (nextPage) => {
    if (
      nextPage < 0 ||
      nextPage >= totalPages ||
      nextPage === page ||
      isLoading
    ) {
      return;
    }

    setIsLoading(true);
    setPage(nextPage);
  };

  const handleToggleComparison = (provider, isAdding, triggerEl) => {
    if (isAdding) {
      if (selectedProviders.some((p) => p.id === provider.id)) return;
      if (selectedProviders.length >= 3) {
        modalTriggerRef.current = triggerEl ?? null;
        setModalState({
          isOpen: true,
          badgeText: 'LIMIT REACHED',
          title: 'Maximum 3 Providers Allowed',
          message:
            'You can compare a maximum of 3 providers side-by-side. Please deselect one of your existing selections before adding another.',
        });
        return;
      }
      setSelectedProviders((prev) => [...prev, provider]);
    } else {
      setSelectedProviders((prev) => prev.filter((p) => p.id !== provider.id));
    }
  };

  const handleCompareClick = (triggerEl) => {
    if (selectedProviders.length < 2) {
      return;
    }

    comparisonTriggerRef.current = triggerEl ?? null;
    setIsComparisonOpen(true);
  };

  const handleCloseComparison = () => {
    setIsComparisonOpen(false);
  };

  const handleRemoveComparisonProvider = (providerId) => {
    setSelectedProviders((prev) => prev.filter((provider) => provider.id !== providerId));
  };

  const formatPaginationText = () => {
    if (!totalCount) return 'Showing 0 of 0 providers';
    if (results.length === 0) return `Showing 0 of ${totalCount} providers`;
    if (results.length === 1 && page === 0 && totalCount === 1) {
      return 'Showing 1 of 1 provider';
    }

    const start = page * pageSize + 1;
    const end = Math.min(start + results.length - 1, totalCount);
    const noun = totalCount === 1 ? 'provider' : 'providers';

    return `Showing ${start}–${end} of ${totalCount} ${noun}`;
  };

  const hasActiveUnsupportedFilters =
    filters.highRating ||
    filters.backgroundChecked ||
    (filters.distance != null && String(filters.distance).trim() !== '') ||
    Boolean(filters.availability && filters.availability !== 'any') ||
    Boolean(
      filters.standardClean ||
        filters.deepClean ||
        filters.moveOutClean ||
        filters.recurringClean,
    );
  const showUnsupportedNotice =
    isLive &&
    (unsupportedFilters.length > 0 || hasActiveUnsupportedFilters);

  return (
    <PublicLayout
      selectedCity={location || 'Colombo'}
      onCityChange={(city) => {
        setLocation(city);
        handleSearchSubmit({ query, location: city });
      }}
      user={signedInUser}
      accountMenuItems={accountMenuItems}
      showBecomeProvider={showBecomeProvider}
      onLogout={auth?.logout}
    >
      <div className="localserve-page-wrapper search-page-shell">
        {/* Main Body */}
        <div className="localserve-main-content" id="main-content">
          <div className="localserve-content-container">
            {/* Search Inputs, Breadcrumbs, Title & Active Chips */}
            <SearchInputHeader
              query={query}
              location={location}
              activeQuery={activeQuery}
              activeLocation={activeLocation}
              onQueryChange={setQuery}
              onLocationChange={setLocation}
              onSearch={handleSearchSubmit}
              totalCount={totalCount}
              sortBy={sortBy}
              onSortChange={handleSortChange}
              filters={filters}
              onToggleFilter={handleFilterChange}
              onClearAll={handleClearAllChips}
              onOpenOverlay={() => setIsOverlayOpen(true)}
              onOpenFilters={() => setIsFilterDrawerOpen(true)}
            />

          {/* Two-Column Search Layout */}
          <div className="search-layout-grid">
            {/* Left Column: Filters Sidebar */}
            <SearchFiltersSidebar
              filters={filters}
              onFilterChange={handleFilterChange}
              onReset={handleResetAll}
              isBudgetFilterDisabled={isLive}
            />

            {/* Right Column: Cards, States, Comparison & Pagination */}
            <section
              className="search-results-column"
              aria-label="Search results list"
              ref={resultsSectionRef}
              tabIndex={-1}
            >
              {isFixture && (
                <p className="search-demo-notice" role="status">
                  Demo mode: showing sample providers while live search is not connected.
                </p>
              )}

              {showUnsupportedNotice && (
                <p className="search-unsupported-notice" role="status">
                  Live search does not enforce background checks or the selected service
                  sub-types yet. Results may not reflect these preferences.
                </p>
              )}

              {favouritesUnavailable && (
                <p className="search-unsupported-notice" role="status">
                  Saved favorites are temporarily unavailable.{' '}
                  <button type="button" className="reset-all-btn" onClick={retryFavourites}>
                    Retry favorites
                  </button>
                </p>
              )}

              {error && (
                <SearchErrorState
                  error={error}
                  onRetry={() => {
                    setIsLoading(true);
                    setSearchNonce((n) => n + 1);
                  }}
                />
              )}

              {!error && recommendations.length > 0 && (
                <section className="search-recommendations" aria-label="Recommended providers">
                  <div className="search-recommendations-heading">
                    <h2>Recommended for you</h2>
                    <p>Based on your booking history and top-rated local providers.</p>
                  </div>
                  <div className="results-cards-list">
                    {recommendations.map((item) => (
                      <SearchResultCard
                        key={`rec:${item.providerId || item.id || 'provider'}:${item.listingId || 'profile'}`}
                        item={item}
                        isSelected={selectedProviders.some((p) => p.id === item.id)}
                        onToggleComparison={handleToggleComparison}
                        isFavouriteTypeAvailable={isFavouriteTypeAvailable}
                        isFavourited={isFavourited}
                        onToggleFavourite={toggleFavourite}
                        showFavourite={showFavourite}
                      />
                    ))}
                  </div>
                </section>
              )}

              {!error && (isLoading ? (
                <div className="results-cards-list" aria-busy="true">
                  {Array.from({ length: 3 }).map((_, idx) => (
                    <SearchResultSkeleton key={idx} />
                  ))}
                </div>
              ) : results.length === 0 ? (
                <SearchEmptyState query={activeQuery} onReset={handleResetAll} />
              ) : (
                <>
                  <div className="results-cards-list">
                    {results.map((item) => (
                      <SearchResultCard
                        key={`${item.providerId || item.id || 'provider'}:${item.listingId || 'profile'}`}
                        item={item}
                        isSelected={selectedProviders.some((p) => p.id === item.id)}
                        onToggleComparison={handleToggleComparison}
                        isFavouriteTypeAvailable={isFavouriteTypeAvailable}
                        isFavourited={isFavourited}
                        onToggleFavourite={toggleFavourite}
                        showFavourite={showFavourite}
                      />
                    ))}
                  </div>

                  {/* Comparison Banner */}
                  <SearchComparisonBanner
                    selectedProviders={selectedProviders}
                    onCompare={handleCompareClick}
                  />

                  {/* Pagination */}
                  <nav className="search-pagination-bar" aria-label="Search pagination">
                    <span className="pagination-info">
                      {formatPaginationText()}
                    </span>

                    <div className="pagination-controls">
                      <button
                        type="button"
                        className="pagination-btn"
                        aria-label="Previous page"
                        onClick={() => handlePageChange(page - 1)}
                        disabled={page <= 0}
                      >
                        ‹
                      </button>
                      {paginationItems.map((item) =>
                        typeof item === 'number' ? (
                          <button
                            key={item}
                            type="button"
                            className={`pagination-btn${
                              item === page ? ' pagination-btn-active' : ''
                            }`}
                            aria-current={item === page ? 'page' : undefined}
                            onClick={() => handlePageChange(item)}
                          >
                            {item + 1}
                          </button>
                        ) : (
                          <span key={item} className="pagination-ellipsis" aria-hidden="true">
                            …
                          </span>
                        ),
                      )}
                      <button
                        type="button"
                        className="pagination-btn"
                        aria-label="Next page"
                        onClick={() => handlePageChange(page + 1)}
                        disabled={page >= totalPages - 1}
                      >
                        ›
                      </button>
                    </div>
                  </nav>
                </>
              ))}
            </section>
          </div>
          </div>
        </div>

      {/* Full side-by-side provider comparison */}
      {isComparisonOpen && (
        <ProviderComparisonModal
          providers={selectedProviders}
          serviceLabel={activeQuery}
          locationLabel={activeLocation}
          filters={filters}
          onClose={handleCloseComparison}
          onRemove={handleRemoveComparisonProvider}
        />
      )}

      {/* Selection limit notice */}
      <FeaturePendingModal
        isOpen={modalState.isOpen}
        title={modalState.title}
        message={modalState.message}
        badgeText={modalState.badgeText}
        triggerRef={modalTriggerRef}
        onClose={() => setModalState({ isOpen: false, title: '', message: '', badgeText: '' })}
      />
      <SearchQueryOverlay
        isOpen={isOverlayOpen}
        onClose={() => setIsOverlayOpen(false)}
        onSearch={handleOverlaySearch}
      />
      <FilterDrawer
        isOpen={isFilterDrawerOpen}
        onClose={() => setIsFilterDrawerOpen(false)}
        filters={filters}
        onFilterChange={handleFilterChange}
        onReset={handleResetAll}
        resultCount={totalCount}
      />
      </div>
    </PublicLayout>
  );
}

export default SearchResultsPage;
