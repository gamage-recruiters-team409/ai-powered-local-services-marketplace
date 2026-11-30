// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';

vi.mock('../services/semanticSearchAdapter', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    isFixtureModeEnabled: vi.fn(() => false),
    fetchSemanticSearchResults: vi.fn(),
  };
});

import AiSearchPage from './AiSearchPage.jsx';
import { fetchSemanticSearchResults } from '../services/semanticSearchAdapter.js';

const RESPONSE = {
  isLive: true,
  isFixture: false,
  results: [
    {
      id: 'listing-1',
      listingId: 'listing-1',
      providerId: 'user-1',
      name: 'Ada Plumbing',
      rating: 4.7,
      isVerified: true,
      pricing: { amount: 4200, model: 'HOURLY' },
      supported: { availability: false },
    },
  ],
  totalCount: 1,
  page: 0,
  size: 20,
  pageCount: 1,
  unsupportedFilters: ['distance/radius'],
  interpretation: {
    status: 'FALLBACK',
    normalizedQuery: 'plumber',
    filters: { location: 'Colombo', verified: true, maxPrice: 5000 },
    assumptions: ['Verified providers only.'],
    unsupported: ['distance/radius'],
  },
  ranking: {
    mode: 'rule',
    reasonsById: { 'listing-1': 'Rule score (14)' },
  },
};

describe('AiSearchPage', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  beforeEach(() => {
    fetchSemanticSearchResults.mockResolvedValue(RESPONSE);
  });

  it('shows interpretation and ranking explanations without persisting the query', async () => {
    render(
      <MemoryRouter>
        <AiSearchPage />
      </MemoryRouter>,
    );

    fireEvent.change(screen.getByLabelText('WHAT DO YOU NEED?'), {
      target: { value: 'plumber' },
    });
    fireEvent.change(screen.getByLabelText('WHERE?'), {
      target: { value: 'Colombo' },
    });
    const storageBefore = JSON.stringify(localStorage);

    fireEvent.click(screen.getByRole('button', { name: 'Find matches' }));

    expect(await screen.findByText('AI interpretation')).toBeTruthy();
    expect(screen.getAllByText('Rule-based fallback').length).toBeGreaterThan(0);
    expect(screen.getByText(/Understood as/)).toBeTruthy();
    expect(screen.getByText('Not supported: distance/radius')).toBeTruthy();
    expect(screen.getByText('Why these results')).toBeTruthy();
    expect(screen.getByText('Rule score (14)')).toBeTruthy();
    expect(fetchSemanticSearchResults).toHaveBeenCalledWith({
      query: 'plumber',
      location: 'Colombo',
      page: 0,
      size: 20,
    });
    expect(JSON.stringify(localStorage)).toBe(storageBefore);
  });

  it('does not call the semantic endpoint for an empty query', () => {
    render(
      <MemoryRouter>
        <AiSearchPage />
      </MemoryRouter>,
    );

    expect(screen.getByRole('button', { name: 'Find matches' })).toHaveProperty('disabled', true);
    expect(fetchSemanticSearchResults).not.toHaveBeenCalled();
  });
});
