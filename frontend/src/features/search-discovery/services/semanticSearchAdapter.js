import apiClient from '../../../shared/services/apiClient';
import {
  filterFixtureResults,
  isFixtureModeEnabled,
  mapProviderSearchResult,
} from './searchAdapter.js';

export { isFixtureModeEnabled };

export const DEFAULT_SEMANTIC_PAGE = 0;
export const DEFAULT_SEMANTIC_SIZE = 20;
// Backend semantic AI extraction defaults to 20s and falls back to deterministic
// search on timeout/failure; keep the client timeout above that budget.
const SEMANTIC_REQUEST_TIMEOUT_MS = 30000;

function asObject(value) {
  return value && typeof value === 'object' && !Array.isArray(value) ? value : {};
}

function asString(value, fallback = '') {
  return typeof value === 'string' ? value : fallback;
}

function asStringArray(value) {
  return Array.isArray(value)
    ? value.filter((entry) => typeof entry === 'string' && entry.trim()).map((entry) => entry.trim())
    : [];
}

function asCount(value, fallback) {
  const parsed = Number(value);
  return Number.isInteger(parsed) && parsed >= 0 ? parsed : fallback;
}

export function getSemanticListingId(item) {
  const source = asObject(item);
  const listingId = source.listingId ?? source.id;
  return typeof listingId === 'string' && listingId.trim() ? listingId : null;
}

function mapInterpretation(value) {
  const source = asObject(value);
  const filters = asObject(source.filters);

  return {
    status: asString(source.status, 'FALLBACK'),
    normalizedQuery: asString(source.normalizedQuery),
    filters: {
      category: typeof filters.category === 'string' ? filters.category : null,
      location: typeof filters.location === 'string' ? filters.location : null,
      maxPrice: Number.isFinite(Number(filters.maxPrice)) && filters.maxPrice != null
        ? Number(filters.maxPrice)
        : null,
      verified: Boolean(filters.verified),
      minRating: Number.isFinite(Number(filters.minRating)) && filters.minRating != null
        ? Number(filters.minRating)
        : null,
      date: typeof filters.date === 'string' ? filters.date : null,
    },
    assumptions: asStringArray(source.assumptions),
    unsupported: asStringArray(source.unsupported),
  };
}

function mapRanking(value) {
  const source = asObject(value);
  const reasons = asObject(source.reasonsById);
  const reasonsById = {};

  Object.entries(reasons).forEach(([listingId, reason]) => {
    if (typeof reason === 'string' && reason.trim()) {
      reasonsById[listingId] = reason;
    }
  });

  return {
    mode: asString(source.mode, 'rule'),
    reasonsById,
  };
}

function fixtureRanking(results) {
  const reasonsById = {};
  results.forEach((item) => {
    const listingId = getSemanticListingId(item);
    if (!listingId) return;
    const rating = typeof item.rating === 'number' ? `rating ${item.rating}` : 'rating not provided';
    const verification = item.isVerified ? 'verified' : 'verification not confirmed';
    reasonsById[listingId] = `Rule score; ${verification}; ${rating}; availability not provided`;
  });
  return { mode: 'rule', reasonsById };
}

async function fetchFixtureSemanticResults({ query, location, page, size }) {
  await new Promise((resolve) => setTimeout(resolve, 200));
  const matched = filterFixtureResults({ query, location, sortBy: 'recommended' });
  const start = page * size;
  const results = matched.slice(start, start + size);
  const ranking = fixtureRanking(results);

  return {
    isLive: false,
    isFixture: true,
    results,
    totalCount: matched.length,
    page,
    size,
    pageCount: Math.ceil(matched.length / size),
    unsupportedFilters: ['distance/radius', 'availability date'],
    interpretation: {
      status: 'APPLIED',
      normalizedQuery: query,
      filters: {
        category: null,
        location: location || null,
        maxPrice: null,
        verified: true,
        minRating: null,
        date: null,
      },
      assumptions: ['Fixture results are for demonstration only.'],
      unsupported: ['distance/radius', 'availability date'],
    },
    ranking,
  };
}

export function recordAiMatchClick({ query = '', location = '', providerId = '' } = {}) {
  const trimmedQuery = String(query ?? '').trim();
  if (!trimmedQuery || isFixtureModeEnabled()) return;

  apiClient
    .post(
      '/search/ai-match-click',
      {
        query: trimmedQuery,
        location: String(location ?? '').trim() || null,
        providerId: String(providerId ?? '').trim() || null,
      },
      { timeout: 5000 },
    )
    .catch(() => {});
}

export async function fetchSemanticSearchResults({
  query = '',
  location = '',
  page = DEFAULT_SEMANTIC_PAGE,
  size = DEFAULT_SEMANTIC_SIZE,
} = {}) {
  const trimmedQuery = query.trim();
  const trimmedLocation = location.trim();
  const normalizedPage = asCount(page, DEFAULT_SEMANTIC_PAGE);
  const normalizedSize = asCount(size, DEFAULT_SEMANTIC_SIZE) || DEFAULT_SEMANTIC_SIZE;

  if (isFixtureModeEnabled()) {
    return fetchFixtureSemanticResults({
      query: trimmedQuery,
      location: trimmedLocation,
      page: normalizedPage,
      size: normalizedSize,
    });
  }

  const response = await apiClient.post(
    '/search/semantic',
    {
      query: trimmedQuery,
      location: trimmedLocation || null,
      page: normalizedPage,
      size: normalizedSize,
    },
    { timeout: SEMANTIC_REQUEST_TIMEOUT_MS },
  );

  const data = response?.data;
  if (!data || !Array.isArray(data.results)) {
    throw new Error('AI search service returned an unexpected response.');
  }

  const interpretation = mapInterpretation(data.interpretation);
  const ranking = mapRanking(data.ranking);
  const totalCount = asCount(data.totalCount, data.results.length);
  const responsePage = asCount(data.page, normalizedPage);
  const responseSize = asCount(data.size, normalizedSize) || normalizedSize;

  return {
    isLive: true,
    isFixture: false,
    results: data.results.map(mapProviderSearchResult),
    totalCount,
    page: responsePage,
    size: responseSize,
    pageCount: Math.ceil(totalCount / responseSize),
    unsupportedFilters: interpretation.unsupported,
    interpretation,
    ranking,
  };
}
