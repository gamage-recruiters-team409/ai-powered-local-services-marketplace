import { Link } from 'react-router-dom';

const SERVICE_CHIPS = [
  ['standardClean', 'Standard clean'],
  ['deepClean', 'Deep cleaning'],
  ['moveOutClean', 'Move-out cleaning'],
  ['recurringClean', 'Recurring service'],
];

const TRUST_CHIPS = [
  ['verifiedOnly', 'Verified'],
  ['highRating', '4.5 stars & above'],
  ['backgroundChecked', 'Background checked'],
];

const AVAILABILITY_LABELS = {
  today: 'Available today',
  tomorrow: 'Available tomorrow',
  custom: 'Choose a date',
};

export function SearchInputHeader({
  query,
  location,
  activeQuery = query,
  activeLocation = location,
  onQueryChange,
  onLocationChange,
  onSearch,
  totalCount,
  sortBy,
  onSortChange,
  filters = {},
  onToggleFilter,
  onClearAll,
  onOpenOverlay,
  onOpenFilters,
}) {
  const handleSubmit = (e) => {
    e.preventDefault();
    onSearch?.({ query, location });
  };

  const formatCount = (count) => {
    if (count === 1) return '1 local provider';
    return `${count} local providers`;
  };

  const contextQuery = String(activeQuery ?? '').trim();
  const contextLocation = String(activeLocation ?? '').trim();
  const serviceLabel = contextQuery || 'Local services';
  const pageTitle = contextLocation ? `${serviceLabel} in ${contextLocation}` : serviceLabel;

  const activeFilterChips = [
    ...SERVICE_CHIPS.filter(([key]) => filters[key]),
    ...TRUST_CHIPS.filter(([key]) => filters[key]),
  ];
  const availabilityLabel = AVAILABILITY_LABELS[filters.availability];
  const hasActiveChips = activeFilterChips.length > 0 || Boolean(availabilityLabel);

  return (
    <div className="search-header-section">
      <div className="search-hero-eyebrow">
        <span className="search-live-dot" aria-hidden="true" />
        <span>Admin-verified providers across Sri Lanka</span>
        <Link to="/search/ai" className="search-ai-link">
          Try AI search →
        </Link>
      </div>

      {/* Search Input Bar Card */}
      <form className="search-bar-card" onSubmit={handleSubmit} role="search">
        <div className="search-field-group">
          <label className="search-field-label" htmlFor="search-service-input">
            WHAT DO YOU NEED?
          </label>
          <input
            id="search-service-input"
            type="text"
            className="search-field-input"
            value={query}
            onChange={(e) => onQueryChange?.(e.target.value)}
            placeholder="e.g. Home cleaning, AC repair"
          />
        </div>

        <div className="search-field-divider" aria-hidden="true" />

        <div className="search-field-group">
          <label className="search-field-label" htmlFor="search-location-input">
            WHERE?
          </label>
          <input
            id="search-location-input"
            type="text"
            className="search-field-input"
            value={location}
            onChange={(e) => onLocationChange?.(e.target.value)}
            placeholder="e.g. Colombo, Kandy"
          />
        </div>

        <button type="submit" className="search-bar-btn">
          Search
        </button>
      </form>

      <div className="search-header-actions">
        <button type="button" className="search-action-btn" onClick={onOpenOverlay}>
          Quick search
        </button>
        <Link className="search-action-link" to="/categories">
          Browse categories
        </Link>
        <button type="button" className="mobile-filter-btn" onClick={onOpenFilters}>
          Filters
        </button>
      </div>

      {/* Breadcrumbs */}
      <nav className="search-breadcrumbs" aria-label="Breadcrumbs">
        <Link to="/">Home</Link>
        <span className="breadcrumb-separator">/</span>
        <Link to="/search">Find services</Link>
        {contextQuery && (
          <>
            <span className="breadcrumb-separator">/</span>
            <span className="breadcrumb-current">{contextQuery}</span>
          </>
        )}
        {contextLocation && (
          <>
            <span className="breadcrumb-separator">/</span>
            <span className="breadcrumb-current">{contextLocation}</span>
          </>
        )}
      </nav>

      {/* Header Title & Sort Bar */}
      <div className="search-title-bar">
        <div>
          <h1 className="search-title">{pageTitle}</h1>
          <p className="search-subtitle">
            {formatCount(totalCount)} · Admin-verified providers · Prices shown before booking
          </p>
        </div>

        <div className="search-sort-wrapper">
          <label htmlFor="search-sort-select" className="search-sort-label">
            Sort:
          </label>
          <select
            id="search-sort-select"
            className="search-sort-select"
            value={sortBy}
            onChange={(e) => onSortChange?.(e.target.value)}
          >
            <option value="recommended">Recommended ⌄</option>
            <option value="best_match">Best match</option>
            <option value="price_asc">Price: Low to High</option>
            <option value="price_desc">Price: High to Low</option>
          </select>
        </div>
      </div>

      {/* Active Filter Chips */}
      {hasActiveChips && (
        <div className="active-chips-row" aria-label="Active filters">
          {activeFilterChips.map(([key, label]) => (
            <button
              key={key}
              type="button"
              className="filter-chip filter-chip-active"
              onClick={() => onToggleFilter?.(key, false)}
              aria-label={`Remove ${label} filter`}
            >
              {label} <span className="chip-x">✕</span>
            </button>
          ))}

          {availabilityLabel && (
            <button
              type="button"
              className="filter-chip filter-chip-active"
              onClick={() => onToggleFilter?.('availability', 'any')}
              aria-label={`Remove ${availabilityLabel} filter`}
            >
              {availabilityLabel} <span className="chip-x">✕</span>
            </button>
          )}

          <button
            type="button"
            className="filter-chip-clear"
            onClick={onClearAll}
          >
            Clear all
          </button>
        </div>
      )}
    </div>
  );
}

export default SearchInputHeader;
