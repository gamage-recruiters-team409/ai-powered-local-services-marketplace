// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../../shared/services/apiClient', () => ({
  default: { post: vi.fn() },
}));

import apiClient from '../../../shared/services/apiClient';
import {
  buildLocalComparisonSummary,
  fetchComparisonSummary,
} from './comparisonSummaryApi.js';

const providers = [
  {
    id: 'prv-001',
    name: 'Ada Electrical',
    rating: 4.9,
    pricing: { hourlyRate: 35, minimumHours: 2, currency: '$', unit: 'hr' },
  },
  {
    id: 'prv-002',
    name: 'Bright Spark',
    rating: 4.6,
    pricing: { hourlyRate: 42, minimumHours: 1, currency: '$', unit: 'hr' },
  },
];

afterEach(() => {
  vi.clearAllMocks();
  vi.unstubAllEnvs();
});

describe('buildLocalComparisonSummary', () => {
  it('summarizes rating and lowest price without inventing missing data', () => {
    const summary = buildLocalComparisonSummary(providers);

    expect(summary).toContain('Comparing Ada Electrical, Bright Spark.');
    expect(summary).toContain('Ada Electrical has the highest customer rating at 4.9/5.');
    expect(summary).toContain(
      'Ada Electrical has the lowest listed starting price (From $35/hr · 2-hour minimum).',
    );
  });

  it('explicitly reports missing ratings and prices', () => {
    const summary = buildLocalComparisonSummary([
      { id: 'a', name: 'One' },
      { id: 'b', name: 'Two' },
    ]);

    expect(summary).toContain('Customer ratings are not provided for every provider.');
    expect(summary).toContain('Starting prices are not provided for every provider.');
  });
});

describe('fetchComparisonSummary', () => {
  beforeEach(() => {
    vi.stubEnv('VITE_SEARCH_FIXTURE_MODE', 'false');
  });

  it('uses a local summary when listing ids are unavailable', async () => {
    const result = await fetchComparisonSummary({ providers });

    expect(result.status).toBe('FIXTURE');
    expect(result.summary).toContain('Bright Spark');
    expect(apiClient.post).not.toHaveBeenCalled();
  });

  it('calls the public comparison endpoint with unique trimmed ids', async () => {
    apiClient.post.mockResolvedValue({
      data: {
        summary: 'Ada is the stronger fit.',
        status: 'APPLIED',
        listingIds: ['listing-1', 'listing-2'],
      },
    });

    const result = await fetchComparisonSummary({
      listingIds: [' listing-1 ', 'listing-2', 'listing-1'],
      providers,
    });

    expect(apiClient.post).toHaveBeenCalledWith(
      '/search/comparison-summary',
      { listingIds: ['listing-1', 'listing-2'] },
      expect.objectContaining({ timeout: 15000 }),
    );
    expect(result.summary).toBe('Ada is the stronger fit.');
    expect(result.status).toBe('APPLIED');
  });

  it('rejects an empty AI summary response', async () => {
    apiClient.post.mockResolvedValue({ data: { summary: '   ' } });

    await expect(
      fetchComparisonSummary({
        listingIds: ['listing-1', 'listing-2'],
        providers,
      }),
    ).rejects.toThrow('unexpected response');
  });
});
