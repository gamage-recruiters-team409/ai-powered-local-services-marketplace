// @vitest-environment jsdom
import { act, cleanup, renderHook, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

import { ToastContext } from '../../../shared/components/feedback/ToastContext.js';
import { AuthContext } from '../../auth/context/authContextValue.js';
import {
  addFavourite,
  getFavourites,
  removeFavourite,
} from '../../customer-account/services/favouritesApi.js';
import { useCustomerFavourites } from './useCustomerFavourites.js';

vi.mock('../../customer-account/services/favouritesApi.js', () => ({
  addFavourite: vi.fn(),
  getFavourites: vi.fn(),
  removeFavourite: vi.fn(),
}));

const toast = {
  success: vi.fn(),
  error: vi.fn(),
};

const customerAuth = {
  isAuthenticated: true,
  user: { id: 'customer-1', role: 'CUSTOMER' },
};

const emptyPage = {
  content: [],
  page: 0,
  size: 50,
  totalElements: 0,
  totalPages: 1,
};

function LocationProbe() {
  const location = useLocation();
  return (
    <span data-testid="location">
      {location.pathname}
      {location.state?.from ? `|${location.state.from}` : ''}
    </span>
  );
}

function createWrapper(auth, initialEntry = '/search?q=clean') {
  return function Wrapper({ children }) {
    return (
      <MemoryRouter initialEntries={[initialEntry]}>
        <AuthContext.Provider value={auth}>
          <ToastContext.Provider value={toast}>
            <LocationProbe />
            {children}
          </ToastContext.Provider>
        </AuthContext.Provider>
      </MemoryRouter>
    );
  };
}

beforeEach(() => {
  getFavourites.mockResolvedValue(emptyPage);
  addFavourite.mockResolvedValue({});
  removeFavourite.mockResolvedValue(undefined);
});

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe('useCustomerFavourites', () => {
  it('loads saved provider and listing ids for customers', async () => {
    getFavourites.mockImplementation((type) => Promise.resolve({
      ...emptyPage,
      content: type === 'PROVIDER'
        ? [{ targetId: 'provider-1' }]
        : [{ targetId: 'listing-1' }],
    }));

    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(customerAuth),
    });

    await waitFor(() => expect(result.current.isLoading).toBe(false));

    expect(getFavourites).toHaveBeenCalledWith('PROVIDER', 0, 50);
    expect(getFavourites).toHaveBeenCalledWith('LISTING', 0, 50);
    expect(result.current.isFavourited('PROVIDER', 'provider-1')).toBe(true);
    expect(result.current.isFavourited('LISTING', 'listing-1')).toBe(true);
    expect(result.current.isFavourited('LISTING', 'provider-1')).toBe(false);
  });

  it('sends guests to login with the current location', async () => {
    const guestAuth = { isAuthenticated: false, user: null };
    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(guestAuth),
    });

    expect(result.current.showFavourite).toBe(true);
    await act(async () => {
      await result.current.toggleFavourite('PROVIDER', 'provider-1');
    });

    expect(addFavourite).not.toHaveBeenCalled();
    expect(screen.getByTestId('location').textContent).toBe('/login|/search?q=clean');
  });

  it('optimistically adds a favourite and rolls back with a toast on failure', async () => {
    addFavourite.mockRejectedValueOnce(new Error('Favorites unavailable'));
    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(customerAuth),
    });

    await waitFor(() => expect(result.current.isLoading).toBe(false));

    await act(async () => {
      await result.current.toggleFavourite('LISTING', 'listing-1');
    });

    expect(addFavourite).toHaveBeenCalledWith('LISTING', 'listing-1');
    expect(result.current.isFavourited('LISTING', 'listing-1')).toBe(false);
    expect(toast.error).toHaveBeenCalledWith('Favorites unavailable');
  });

  it('removes an existing favourite', async () => {
    getFavourites.mockImplementation((type) => Promise.resolve({
      ...emptyPage,
      content: type === 'PROVIDER' ? [{ targetId: 'provider-1' }] : [],
    }));

    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(customerAuth),
    });

    await waitFor(() => expect(result.current.isFavourited('PROVIDER', 'provider-1')).toBe(true));

    await act(async () => {
      await result.current.toggleFavourite('PROVIDER', 'provider-1');
    });

    expect(removeFavourite).toHaveBeenCalledWith('PROVIDER', 'provider-1');
    expect(result.current.isFavourited('PROVIDER', 'provider-1')).toBe(false);
  });

  it('does not show or perform favourite actions for non-customer roles', async () => {
    const providerAuth = {
      isAuthenticated: true,
      user: { id: 'provider-1', role: 'PROVIDER' },
    };
    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(providerAuth),
    });

    expect(result.current.showFavourite).toBe(false);
    expect(result.current.isCustomer).toBe(false);
    await expect(result.current.toggleFavourite('PROVIDER', 'provider-1')).resolves.toBe(false);
  });
});
