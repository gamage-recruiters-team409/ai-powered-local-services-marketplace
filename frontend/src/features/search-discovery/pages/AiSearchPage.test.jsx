// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter, Route, Routes } from 'react-router-dom';

vi.mock('../services/semanticSearchAdapter', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    isFixtureModeEnabled: vi.fn(() => false),
    fetchSemanticSearchResults: vi.fn(),
    recordAiMatchClick: vi.fn(),
  };
});

vi.mock('../../../shared/services/aiKeyApi', () => ({
  getAiKeyStatus: vi.fn(),
  saveAiKey: vi.fn(),
  removeAiKey: vi.fn(),
}));

vi.mock('../../customer-account/services/favouritesApi.js', () => ({
  addFavourite: vi.fn(),
  getFavourites: vi.fn(),
  removeFavourite: vi.fn(),
}));

import AiSearchPage from './AiSearchPage.jsx';
import { fetchSemanticSearchResults, recordAiMatchClick } from '../services/semanticSearchAdapter.js';
import { getAiKeyStatus } from '../../../shared/services/aiKeyApi';
import { addFavourite, getFavourites } from '../../customer-account/services/favouritesApi.js';
import { AuthContext } from '../../auth/context/authContextValue';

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

const signedInAuth = {
  isAuthenticated: true,
  user: { id: 'user-1', role: 'CUSTOMER', name: 'Test Customer' },
  mustChangePassword: false,
  logout: vi.fn(),
};

function renderPage(auth = signedInAuth) {
  return render(
    <MemoryRouter>
      <AuthContext.Provider value={auth}>
        <AiSearchPage />
      </AuthContext.Provider>
    </MemoryRouter>,
  );
}

describe('AiSearchPage', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  beforeEach(() => {
    fetchSemanticSearchResults.mockResolvedValue(RESPONSE);
    getAiKeyStatus.mockResolvedValue({
      configured: true,
      hint: '****abcd',
      updatedAt: '2026-01-01T00:00:00.000Z',
    });
    getFavourites.mockResolvedValue({
      content: [],
      page: 0,
      size: 50,
      totalElements: 0,
      totalPages: 1,
    });
    addFavourite.mockResolvedValue({});
  });

  it('shows interpretation and ranking explanations without persisting the query', async () => {
    renderPage();

    fireEvent.change(await screen.findByLabelText('WHAT DO YOU NEED?'), {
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

  it('saves AI listing results as listing favourites', async () => {
    renderPage();

    fireEvent.change(await screen.findByLabelText('WHAT DO YOU NEED?'), {
      target: { value: 'plumber' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Find matches' }));

    const heart = await screen.findByRole('button', {
      name: /save ada plumbing to favorites/i,
    });
    fireEvent.click(heart);

    await waitFor(() => {
      expect(addFavourite).toHaveBeenCalledWith('LISTING', 'listing-1');
    });
  });

  it('records an AI match click when an AI result profile is opened', async () => {
    renderPage();

    fireEvent.change(await screen.findByLabelText('WHAT DO YOU NEED?'), {
      target: { value: 'plumber' },
    });
    fireEvent.change(screen.getByLabelText('WHERE?'), {
      target: { value: 'Colombo' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Find matches' }));

    const profileLink = await screen.findByRole('link', { name: /view profile for ada plumbing/i });
    fireEvent.click(profileLink);

    expect(recordAiMatchClick).toHaveBeenCalledWith({
      query: 'plumber',
      location: 'Colombo',
      providerId: 'user-1',
    });
  });

  it('does not call the semantic endpoint for an empty query', async () => {
    renderPage();

    const submit = await screen.findByRole('button', { name: 'Find matches' });
    expect(submit).toHaveProperty('disabled', true);
    expect(fetchSemanticSearchResults).not.toHaveBeenCalled();
  });

  it('asks signed-out visitors to sign in before using AI search', async () => {
    renderPage({ ...signedInAuth, isAuthenticated: false, user: null });

    expect(
      await screen.findByRole('heading', { name: /sign in to connect your gemini api key/i }),
    ).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeTruthy();
    expect(screen.queryByLabelText('WHAT DO YOU NEED?')).toBeNull();
  });

  it('sends signed-out visitors from AI search to login', async () => {
    render(
      <MemoryRouter initialEntries={['/ai-search']}>
        <AuthContext.Provider value={{ ...signedInAuth, isAuthenticated: false, user: null }}>
          <Routes>
            <Route path="/ai-search" element={<AiSearchPage />} />
            <Route path="/login" element={<div>Login page</div>} />
          </Routes>
        </AuthContext.Provider>
      </MemoryRouter>,
    );

    fireEvent.click(await screen.findByRole('link', { name: 'Sign in' }));

    expect(await screen.findByText('Login page')).toBeTruthy();
    expect(addFavourite).not.toHaveBeenCalled();
  });

  it('prompts for a Gemini key when the signed-in user has not saved one', async () => {
    getAiKeyStatus.mockResolvedValue({ configured: false, hint: null, updatedAt: null });

    renderPage();

    expect(await screen.findByPlaceholderText(/AIza/)).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Save key' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Find matches' })).toBeNull();
  });
});
