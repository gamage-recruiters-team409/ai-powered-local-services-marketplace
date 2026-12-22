import { Link } from 'react-router-dom';
import { FALLBACK_PROVIDER_IMAGE } from '../fixtures/providerImages.js';

function resolveFavouriteTarget(item) {
  if (!item) return null;

  const listingId = typeof item.listingId === 'string' ? item.listingId.trim() : '';
  if (listingId) {
    return { type: 'LISTING', targetId: listingId };
  }

  const providerId = typeof item.providerId === 'string' ? item.providerId.trim() : '';
  const fallbackId = typeof item.id === 'string' ? item.id.trim() : '';
  const targetId = providerId || fallbackId;

  return targetId ? { type: 'PROVIDER', targetId } : null;
}

/**
 * Reusable Provider & Listing Search Result Card matching the approved reference design.
 * Features photo, verification badge, rating, description, response metrics,
 * next availability, hourly pricing, comparison checkbox, and "View profile" CTA.
 */
export function SearchResultCard({
  item,
  isSelected = false,
  onToggleComparison,
  isFavouriteTypeAvailable,
  isFavourited,
  onToggleFavourite,
  showFavourite = true,
  onProfileClick,
}) {
  if (!item) return null;

  const favouriteTarget = resolveFavouriteTarget(item);
  const favouriteTypeReady = favouriteTarget
    ? (typeof isFavouriteTypeAvailable === 'function'
      ? Boolean(isFavouriteTypeAvailable(favouriteTarget.type))
      : true)
    : false;
  const isFavorited = favouriteTarget
    ? Boolean(isFavourited?.(favouriteTarget.type, favouriteTarget.targetId))
    : false;

  const handleFavouriteClick = () => {
    if (!favouriteTarget) return;
    onToggleFavourite?.(favouriteTarget.type, favouriteTarget.targetId);
  };

  const handleImageError = (event) => {
    const image = event.currentTarget;
    if (image.dataset.fallbackApplied) return;
    image.dataset.fallbackApplied = 'true';
    image.src = FALLBACK_PROVIDER_IMAGE;
  };

  const {
    id,
    name,
    image,
    isVerified,
    rating,
    reviewCount,
    description,
    distanceText,
    responseTimeText,
    nextAvailable,
    pricing = {},
    providerId,
  } = item;

  const profileId = providerId || id;
  const pricingCurrency =
    typeof pricing.currency === 'string' ? pricing.currency.trim() : '';
  const pricingUnit =
    typeof pricing.unit === 'string' ? pricing.unit.trim() : '';
  const hasPrice =
    typeof pricing.hourlyRate === 'number' &&
    Number.isFinite(pricing.hourlyRate) &&
    Boolean(pricingCurrency) &&
    Boolean(pricingUnit);
  const hasAmount =
    typeof pricing.amount === 'number' && Number.isFinite(pricing.amount);
  const pricingModelLabel =
    pricing.model === 'HOURLY'
      ? 'hourly'
      : pricing.model === 'FIXED'
        ? 'fixed price'
        : null;

  return (
    <article className="provider-result-card" data-testid={`provider-card-${id}`}>
      {/* Provider Photo */}
      <div className="provider-card-photo-wrapper">
        <img
          src={image}
          alt={`${name} service presentation`}
          className="provider-card-photo"
          loading="lazy"
          onError={handleImageError}
        />
      </div>

      {/* Provider Content */}
      <div className="provider-card-content">
        {/* Header: Name & Favorite */}
        <div className="provider-card-top-row">
          <h3 className="provider-card-title">{name}</h3>
          {showFavourite && favouriteTarget && (
            <button
              type="button"
              className={`favorite-btn ${isFavorited ? 'favorite-btn-active' : ''}`}
              onClick={handleFavouriteClick}
              disabled={!favouriteTypeReady}
              title={favouriteTypeReady ? undefined : 'Favorites are temporarily unavailable'}
              aria-label={isFavorited ? `Remove ${name} from favorites` : `Save ${name} to favorites`}
              aria-pressed={isFavorited}
            >
              <svg
                className="heart-icon"
                viewBox="0 0 24 24"
                fill={isFavorited ? '#ef4444' : 'none'}
                stroke={isFavorited ? '#ef4444' : 'currentColor'}
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M20.84 4.61a5.5 5.5 0 0 0-7.78 0L12 5.67l-1.06-1.06a5.5 5.5 0 0 0-7.78 7.78l1.06 1.06L12 21.23l7.78-7.78 1.06-1.06a5.5 5.5 0 0 0 0-7.78z" />
              </svg>
            </button>
          )}
        </div>

        {/* Verification & Rating */}
        <div className="provider-badges-row">
          {isVerified && (
            <span className="verified-badge" title="Verified Provider">
              <svg
                className="verified-icon"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2.5"
                strokeLinecap="round"
                strokeLinejoin="round"
                aria-hidden="true"
              >
                <path d="M22 11.08V12a10 10 0 1 1-5.93-9.14" />
                <polyline points="22 4 12 14.01 9 11.01" />
              </svg>
              <span>Verified</span>
            </span>
          )}

          {typeof rating === 'number' && (
            <span className="rating-summary" aria-label={`Rated ${rating} out of 5 stars`}>
              <span className="rating-star" aria-hidden="true">★</span>
              <span className="rating-score">{rating.toFixed(1)}</span>
              {reviewCount != null && (
                <span className="rating-count">({reviewCount} reviews)</span>
              )}
            </span>
          )}
        </div>

        {/* Description */}
        <p className="provider-card-description">{description}</p>

        {/* Distance & Response Time */}
        {(distanceText || responseTimeText) && (
          <div className="provider-meta-row">
            {distanceText && <span>{distanceText}</span>}
            {distanceText && responseTimeText && <span className="meta-dot">·</span>}
            {responseTimeText && <span>{responseTimeText}</span>}
          </div>
        )}

        {/* Availability Pill */}
        {nextAvailable && (
          <div className="provider-availability-row">
            <svg
              className="calendar-icon"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              strokeWidth="2"
              strokeLinecap="round"
              strokeLinejoin="round"
              aria-hidden="true"
            >
              <rect x="3" y="4" width="18" height="18" rx="2" ry="2" />
              <line x1="16" y1="2" x2="16" y2="6" />
              <line x1="8" y1="2" x2="8" y2="6" />
              <line x1="3" y1="10" x2="21" y2="10" />
            </svg>
            <span>Next available: {nextAvailable}</span>
          </div>
        )}

        {/* Pricing & CTA */}
        <div className="provider-card-footer-row">
          <div className="provider-pricing-block">
            <div className="pricing-primary">
              {hasPrice ? (
                <>
                  From <strong className="pricing-rate">{pricingCurrency}{pricing.hourlyRate}</strong>/{pricingUnit}
                </>
              ) : hasAmount ? (
                <>
                  From <strong className="pricing-rate">{pricing.amount}</strong>
                  {pricingModelLabel ? ` (${pricingModelLabel})` : ''}
                </>
              ) : (
                'Price not provided'
              )}
            </div>
            {pricing.minimumHours && (
              <div className="pricing-secondary">{pricing.minimumHours}-hour minimum</div>
            )}
          </div>

          <Link
            to={`/providers/${encodeURIComponent(profileId)}`}
            className="view-profile-btn"
            aria-label={`View profile for ${name}`}
            onClick={() => onProfileClick?.(item)}
          >
            View profile
          </Link>
        </div>

        {/* Comparison Checkbox */}
        <div className="provider-compare-row">
          <label className="compare-checkbox-label">
            <input
              type="checkbox"
              className="compare-checkbox"
              checked={isSelected}
              onChange={(e) => onToggleComparison?.(item, e.target.checked, e.target)}
            />
            <span>{isSelected ? 'Added to comparison' : 'Add to comparison'}</span>
          </label>
        </div>
      </div>
    </article>
  );
}

export default SearchResultCard;
