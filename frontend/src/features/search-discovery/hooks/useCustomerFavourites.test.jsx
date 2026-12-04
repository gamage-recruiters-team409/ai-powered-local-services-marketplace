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

function deferred() {
  let resolve;
  let reject;
  const promise = new Promise((resolvePromise, rejectPromise) => {
    resolve = resolvePromise;
    reject = rejectPromise;
  });
  return { promise, resolve, reject };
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

  it('preserves successfully loaded favourites when the other type fails', async () => {
    getFavourites.mockImplementation((type) => type === 'PROVIDER'
      ? Promise.resolve({ ...emptyPage, content: [{ targetId: 'provider-1' }] })
      : Promise.reject(new Error('Listings unavailable')));

    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(customerAuth),
    });

    await waitFor(() => expect(result.current.isLoading).toBe(false));

    expect(result.current.isFavourited('PROVIDER', 'provider-1')).toBe(true);
    expect(result.current.isFavouriteTypeAvailable('PROVIDER')).toBe(true);
    expect(result.current.isFavouriteTypeAvailable('LISTING')).toBe(false);
    expect(result.current.unavailableTypes).toEqual(['LISTING']);

    await act(async () => {
      await result.current.toggleFavourite('LISTING', 'listing-1');
    });

    expect(addFavourite).not.toHaveBeenCalled();
    expect(toast.error).toHaveBeenCalledWith('Favorites are temporarily unavailable. Please retry.');
  });

  it('keeps a complete retrieval failure unavailable until retry succeeds', async () => {
    getFavourites.mockRejectedValue(new Error('Favorites down'));

    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(customerAuth),
    });

    await waitFor(() => expect(result.current.isLoading).toBe(false));

    expect(result.current.unavailableTypes).toEqual(['PROVIDER', 'LISTING']);
    expect(result.current.favouritesUnavailable).toBe(true);
    expect(result.current.isFavouriteTypeAvailable('PROVIDER')).toBe(false);

    getFavourites.mockImplementation((type) => Promise.resolve({
      ...emptyPage,
      content: [{ targetId: type === 'PROVIDER' ? 'provider-recovered' : 'listing-recovered' }],
    }));

    await act(async () => {
      result.current.retryFavourites();
    });

    await waitFor(() => expect(result.current.isFavouriteTypeAvailable('PROVIDER')).toBe(true));
    expect(result.current.isFavourited('PROVIDER', 'provider-recovered')).toBe(true);
    expect(result.current.isFavourited('LISTING', 'listing-recovered')).toBe(true);
  });

  it('recovers from a failed later favourites pagination request', async () => {
    getFavourites.mockImplementation((type, page) => {
      if (type === 'PROVIDER' && page === 0) {
        return Promise.resolve({
          ...emptyPage,
          content: [{ targetId: 'provider-1' }],
          totalPages: 2,
        });
      }
      if (type === 'PROVIDER' && page === 1) {
        return Promise.reject(new Error('Second page unavailable'));
      }
      return Promise.resolve(emptyPage);
    });

    const { result } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(customerAuth),
    });

    await waitFor(() => expect(result.current.isLoading).toBe(false));
    expect(result.current.isFavouriteTypeAvailable('PROVIDER')).toBe(false);

    getFavourites.mockImplementation((type, page) => {
      if (type === 'PROVIDER' && page === 0) {
        return Promise.resolve({
          ...emptyPage,
          content: [{ targetId: 'provider-1' }],
          totalPages: 2,
        });
      }
      if (type === 'PROVIDER' && page === 1) {
        return Promise.resolve({
          ...emptyPage,
          content: [{ targetId: 'provider-2' }],
          totalPages: 2,
        });
      }
      return Promise.resolve(emptyPage);
    });

    await act(async () => {
      result.current.retryFavourites();
    });

    await waitFor(() => expect(result.current.isFavouriteTypeAvailable('PROVIDER')).toBe(true));
    expect(result.current.isFavourited('PROVIDER', 'provider-1')).toBe(true);
    expect(result.current.isFavourited('PROVIDER', 'provider-2')).toBe(true);
  });

  it('ignores stale successful mutations after an account switch', async () => {
    const auth = { ...customerAuth, user: { id: 'customer-1', role: 'CUSTOMER' } };
    const firstMutation = deferred();
    const secondMutation = deferred();
    addFavourite
      .mockImplementationOnce(() => firstMutation.promise)
      .mockImplementationOnce(() => secondMutation.promise);
    getFavourites.mockImplementation((type) => Promise.resolve({
      ...emptyPage,
      content: type === 'PROVIDER' ? [{ targetId: 'provider-a' }] : [],
    }));

    const { result, rerender } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(auth),
    });

    await waitFor(() => expect(result.current.isFavourited('PROVIDER', 'provider-a')).toBe(true));

    let firstToggle;
    await act(async () => {
      firstToggle = result.current.toggleFavourite('PROVIDER', 'shared-provider');
    });
    expect(result.current.isFavourited('PROVIDER', 'shared-provider')).toBe(true);

    getFavourites.mockResolvedValue(emptyPage);
    await act(async () => {
      auth.user = { id: 'customer-2', role: 'CUSTOMER' };
      rerender();
    });

    await waitFor(() => expect(result.current.isFavourited('PROVIDER', 'shared-provider')).toBe(false));

    let secondToggle;
    await act(async () => {
      secondToggle = result.current.toggleFavourite('PROVIDER', 'shared-provider');
    });

    await act(async () => {
      firstMutation.resolve({});
      secondMutation.resolve({});
      await Promise.all([firstToggle, secondToggle]);
    });

    expect(addFavourite).toHaveBeenCalledTimes(2);
    expect(result.current.isFavourited('PROVIDER', 'shared-provider')).toBe(true);
    expect(toast.success).toHaveBeenCalledTimes(1);
  });

  it('does not roll back a failed mutation after an account switch', async () => {
    const auth = { ...customerAuth, user: { id: 'customer-1', role: 'CUSTOMER' } };
    const staleMutation = deferred();
    addFavourite.mockImplementation(() => staleMutation.promise);
    getFavourites.mockImplementation((type) => Promise.resolve({
      ...emptyPage,
      content: type === 'PROVIDER' ? [{ targetId: 'provider-a' }] : [],
    }));

    const { result, rerender } = renderHook(() => useCustomerFavourites(), {
      wrapper: createWrapper(auth),
    });

    await waitFor(() => expect(result.current.isFavourited('PROVIDER', 'provider-a')).toBe(true));

    let togglePromise;
    await act(async () => {
      togglePromise = result.current.toggleFavourite('PROVIDER', 'stale-provider');
    });

    expect(result.current.isFavourited('PROVIDER', 'stale-provider')).toBe(true);

    getFavourites.mockResolvedValue(emptyPage);
    await act(async () => {
      auth.user = { id: 'customer-2', role: 'CUSTOMER' };
      rerender();
    });

    await waitFor(() => expect(result.current.isFavourited('PROVIDER', 'stale-provider')).toBe(false));

    await act(async () => {
      staleMutation.reject(new Error('Stale request failed'));
      await togglePromise;
    });

    expect(result.current.isFavourited('PROVIDER', 'stale-provider')).toBe(false);
    expect(toast.error).not.toHaveBeenCalledWith('Stale request failed');
  });
});
