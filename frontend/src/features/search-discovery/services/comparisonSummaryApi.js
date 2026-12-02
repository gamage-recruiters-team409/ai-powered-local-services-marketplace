import apiClient from '../../../shared/services/apiClient';
import { isFixtureModeEnabled } from './searchAdapter.js';
import { formatPrice, formatRating } from '../utils/providerComparison.js';

export const COMPARISON_SUMMARY_TIMEOUT_MS = 15000;

function uniqueListingIds(listingIds = [], providers = []) {
  const ids = new Set();

  listingIds.forEach((listingId) => {
    if (typeof listingId === 'string' && listingId.trim()) {
      ids.add(listingId.trim());
    }
  });

  if (ids.size === 0) {
    providers.forEach((provider) => {
      if (typeof provider?.listingId === 'string' && provider.listingId.trim()) {
        ids.add(provider.listingId.trim());
      }
    });
  }

  return [...ids];
}

function priceValue(provider) {
  const hourlyRate = provider?.pricing?.hourlyRate;
  if (typeof hourlyRate === 'number' && Number.isFinite(hourlyRate)) {
    return hourlyRate;
  }
  const amount = provider?.pricing?.amount;
  if (typeof amount === 'number' && Number.isFinite(amount)) {
    return amount;
  }
  return null;
}

export function buildLocalComparisonSummary(providers = []) {
  const named = providers.filter((provider) => provider?.name);
  if (named.length === 0) {
    return 'Compare the providers above on price, rating, availability, and coverage before choosing.';
  }

  const names = named.map((provider) => provider.name).join(', ');
  const rated = named
    .filter((provider) => typeof provider.rating === 'number')
    .sort((left, right) => right.rating - left.rating);
  const priced = named
    .map((provider) => ({ provider, value: priceValue(provider) }))
    .filter((entry) => entry.value != null)
    .sort((left, right) => left.value - right.value);

  const parts = [`Comparing ${names}.`];

  if (rated.length > 0) {
    parts.push(
      `${rated[0].name} has the highest customer rating at ${formatRating(rated[0].rating)}.`,
    );
  } else {
    parts.push('Customer ratings are not provided for every provider.');
  }

  if (priced.length > 0) {
    const label = formatPrice(priced[0].provider.pricing);
    parts.push(
      label === 'Not provided'
        ? `${priced[0].provider.name} has the lowest listed starting price.`
        : `${priced[0].provider.name} has the lowest listed starting price (${label}).`,
    );
  } else {
    parts.push('Starting prices are not provided for every provider.');
  }

  parts.push('Compare response times, availability, and cancellation terms before choosing.');
  return parts.join(' ');
}

export async function fetchComparisonSummary({
  listingIds = [],
  providers = [],
  signal,
} = {}) {
  const ids = uniqueListingIds(listingIds, providers);

  if (isFixtureModeEnabled() || ids.length < 2) {
    return {
      summary: buildLocalComparisonSummary(providers),
      status: 'FIXTURE',
      listingIds: ids,
    };
  }

  const response = await apiClient.post(
    '/search/comparison-summary',
    { listingIds: ids },
    { signal, timeout: COMPARISON_SUMMARY_TIMEOUT_MS },
  );

  const data = response?.data;
  if (!data || typeof data.summary !== 'string' || !data.summary.trim()) {
    throw new Error('AI comparison service returned an unexpected response.');
  }

  return {
    summary: data.summary.trim(),
    status: typeof data.status === 'string' ? data.status : 'FALLBACK',
    listingIds: Array.isArray(data.listingIds) ? data.listingIds : ids,
  };
}
