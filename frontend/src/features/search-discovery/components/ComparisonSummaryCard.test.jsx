// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest';
import { cleanup, render, screen } from '@testing-library/react';

vi.mock('../services/comparisonSummaryApi.js', async (importOriginal) => {
  const actual = await importOriginal();

  return {
    ...actual,
    fetchComparisonSummary: vi.fn(),
  };
});

import { fetchComparisonSummary } from '../services/comparisonSummaryApi.js';
import { ComparisonSummaryCard } from './ComparisonSummaryCard.jsx';

const providers = [
  {
    id: 'prv-001',
    listingId: 'listing-1',
    name: 'Ada Electrical',
    rating: 4.9,
    pricing: { hourlyRate: 35, minimumHours: 2, currency: '$', unit: 'hr' },
  },
  {
    id: 'prv-002',
    listingId: 'listing-2',
    name: 'Bright Spark',
    rating: 4.6,
    pricing: { hourlyRate: 42, minimumHours: 1, currency: '$', unit: 'hr' },
  },
];

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
  vi.unstubAllEnvs();
});

describe('ComparisonSummaryCard', () => {
  it('renders the AI summary when the endpoint succeeds', async () => {
    vi.stubEnv('VITE_SEARCH_FIXTURE_MODE', 'false');
    fetchComparisonSummary.mockResolvedValue({
      summary: 'Ada is the best value for this shortlist.',
      status: 'APPLIED',
      listingIds: ['listing-1', 'listing-2'],
    });

    render(<ComparisonSummaryCard providers={providers} />);

    expect(await screen.findByText('Ada is the best value for this shortlist.')).toBeTruthy();
    expect(screen.getByText('AI comparison')).toBeTruthy();
    expect(fetchComparisonSummary).toHaveBeenCalledWith(
      expect.objectContaining({ listingIds: ['listing-1', 'listing-2'] }),
    );
  });

  it('keeps a deterministic local summary visible when the AI call fails', async () => {
    vi.stubEnv('VITE_SEARCH_FIXTURE_MODE', 'false');
    fetchComparisonSummary.mockRejectedValue(new Error('network'));

    render(<ComparisonSummaryCard providers={providers} />);

    expect(
      await screen.findByText(/AI summary is temporarily unavailable/i),
    ).toBeTruthy();
    expect(screen.getByText(/Ada Electrical has the highest customer rating/i)).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Refresh summary' })).toBeTruthy();
  });

  it('does not call the AI endpoint in fixture mode', () => {
    vi.stubEnv('VITE_SEARCH_FIXTURE_MODE', 'true');

    render(<ComparisonSummaryCard providers={providers} />);

    expect(screen.getByText('Quick comparison')).toBeTruthy();
    expect(screen.getByText(/Comparing Ada Electrical, Bright Spark/i)).toBeTruthy();
    expect(fetchComparisonSummary).not.toHaveBeenCalled();
  });
});
