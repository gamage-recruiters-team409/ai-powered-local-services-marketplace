// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('axios', () => ({
  default: { post: vi.fn() },
}));

import axios from 'axios';
import {
  DEFAULT_SEMANTIC_SIZE,
  fetchSemanticSearchResults,
  getSemanticListingId,
} from './semanticSearchAdapter.js';

afterEach(() => {
  vi.unstubAllEnvs();
  vi.clearAllMocks();
});

describe('fetchSemanticSearchResults', () => {
  beforeEach(() => {
    vi.stubEnv('VITE_SEARCH_FIXTURE_MODE', 'false');
  });

  it('maps the public semantic response without credentials or persistence', async () => {
    const storageBefore = JSON.stringify(localStorage);
    axios.post.mockResolvedValue({
      data: {
        results: [
          {
            listingId: 'listing-1',
            providerId: 'user-1',
            name: 'Ada Plumbing',
            verified: true,
            rating: 4.7,
            pricing: { amount: 4200, model: 'HOURLY' },
            supported: { distance: false, availability: false },
          },
        ],
        page: 0,
        size: 20,
        totalCount: 1,
        interpretation: {
          status: 'FALLBACK_RATE_LIMITED',
          normalizedQuery: 'plumber',
          filters: {
            location: 'Colombo',
            maxPrice: '5000',
            verified: true,
          },
          assumptions: ['Verified providers only.'],
          unsupported: ['distance/radius', 'availability date'],
        },
        ranking: {
          mode: 'rule',
          reasonsById: { 'listing-1': 'Rule score (14)' },
        },
      },
    });

    const result = await fetchSemanticSearchResults({
      query: 'plumber',
      location: 'Colombo',
      page: 0,
      size: DEFAULT_SEMANTIC_SIZE,
    });

    expect(axios.post).toHaveBeenCalledWith(
      'http://localhost:8080/api/v1/search/semantic',
      { query: 'plumber', location: 'Colombo', page: 0, size: 20 },
      expect.objectContaining({ timeout: expect.any(Number) }),
    );
    expect(getSemanticListingId(result.results[0])).toBe('listing-1');
    expect(result.results[0].isVerified).toBe(true);
    expect(result.interpretation.status).toBe('FALLBACK_RATE_LIMITED');
    expect(result.interpretation.filters.maxPrice).toBe(5000);
    expect(result.ranking.reasonsById['listing-1']).toBe('Rule score (14)');
    expect(result.unsupportedFilters).toEqual(['distance/radius', 'availability date']);
    expect(JSON.stringify(localStorage)).toBe(storageBefore);
  });

  it('throws on an unexpected response instead of silently using fixtures', async () => {
    axios.post.mockResolvedValue({ data: { message: 'unexpected' } });

    await expect(fetchSemanticSearchResults({ query: 'plumber' })).rejects.toThrow(
      'AI search service returned an unexpected response.',
    );
    expect(axios.post).toHaveBeenCalledTimes(1);
  });
});

describe('fixture mode semantic search', () => {
  it('returns clearly labelled demo results with rule reasons', async () => {
    vi.stubEnv('VITE_SEARCH_FIXTURE_MODE', 'true');

    const result = await fetchSemanticSearchResults({
      query: 'Home cleaning',
      location: 'Austin, TX 78701',
      page: 0,
      size: 20,
    });

    expect(axios.post).not.toHaveBeenCalled();
    expect(result.isFixture).toBe(true);
    expect(result.isLive).toBe(false);
    expect(result.results.length).toBeGreaterThan(0);
    expect(result.interpretation.status).toBe('APPLIED');
    expect(result.unsupportedFilters).toContain('distance/radius');
    expect(Object.values(result.ranking.reasonsById)[0]).toContain('availability not provided');
  });
});
