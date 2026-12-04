import { useCallback, useContext, useEffect, useMemo, useRef, useState } from 'react';
import { useLocation, useNavigate } from 'react-router-dom';

import { ToastContext } from '../../../shared/components/feedback/ToastContext.js';
import { AuthContext } from '../../auth/context/authContextValue.js';
import {
  addFavourite,
  getFavourites,
  removeFavourite,
} from '../../customer-account/services/favouritesApi.js';

const FAVOURITE_TYPES = ['PROVIDER', 'LISTING'];
const FAVOURITES_PAGE_SIZE = 50;

const EMPTY_FAVOURITES = {
  PROVIDER: new Set(),
  LISTING: new Set(),
};

function createEmptyFavourites() {
  return {
    PROVIDER: new Set(),
    LISTING: new Set(),
  };
}

function normalizeType(type) {
  const normalized = typeof type === 'string' ? type.toUpperCase() : '';
  return FAVOURITE_TYPES.includes(normalized) ? normalized : null;
}

function normalizeTargetId(targetId) {
  if (typeof targetId !== 'string') return null;
  const trimmed = targetId.trim();
  return trimmed || null;
}

async function fetchAllTargetIds(type) {
  const targetIds = [];
  let page = 0;
  let totalPages;

  do {
    const data = await getFavourites(type, page, FAVOURITES_PAGE_SIZE);
    const content = Array.isArray(data?.content) ? data.content : [];

    content.forEach((favourite) => {
      const targetId = normalizeTargetId(favourite?.targetId);
      if (targetId) targetIds.push(targetId);
    });

    totalPages = Number.isFinite(data?.totalPages) ? Math.max(0, data.totalPages) : 0;
    page += 1;
  } while (page < totalPages);

  return targetIds;
}

/**
 * Shared favourites state for customer-facing search and provider profiles.
 *
 * Guests can see hearts, but clicking one sends them to login and back.
 * Signed-in non-customer roles do not see the hearts.
 */
export function useCustomerFavourites() {
  const auth = useContext(AuthContext);
  const toast = useContext(ToastContext);
  const navigate = useNavigate();
  const location = useLocation();
  const pendingKeysRef = useRef(new Set());

  const authLoading = Boolean(auth?.isLoading || auth?.status === 'loading');
  const signedInUser = auth?.isAuthenticated && auth?.user ? auth.user : null;
  const role = typeof signedInUser?.role === 'string'
    ? signedInUser.role.toUpperCase()
    : '';
  const isCustomer = Boolean(
    signedInUser && (role === 'CUSTOMER' || auth?.hasRole?.('CUSTOMER')),
  );
  const isGuest = !authLoading && !signedInUser;
  const showFavourite = isCustomer || isGuest;

  const [favouritesState, setFavouritesState] = useState(() => ({
    userId: null,
    data: createEmptyFavourites(),
  }));
  const favouritesReady = Boolean(
    isCustomer && favouritesState.userId === signedInUser?.id,
  );
  const favourites = favouritesReady ? favouritesState.data : EMPTY_FAVOURITES;
  const isLoading = Boolean(isCustomer && !favouritesReady);

  useEffect(() => {
    if (!isCustomer) {
      return undefined;
    }

    let cancelled = false;

    Promise.allSettled(FAVOURITE_TYPES.map((type) => fetchAllTargetIds(type)))
      .then((results) => {
        if (cancelled) return;

        const next = createEmptyFavourites();
        results.forEach((result, index) => {
          if (result.status === 'fulfilled') {
            next[FAVOURITE_TYPES[index]] = new Set(result.value);
          }
        });

        setFavouritesState({ userId: signedInUser.id, data: next });
      });

    return () => {
      cancelled = true;
    };
  }, [isCustomer, signedInUser?.id]);

  const isFavourited = useCallback(
    (type, targetId) => {
      if (!isCustomer) return false;
      const normalizedType = normalizeType(type);
      const normalizedTargetId = normalizeTargetId(targetId);
      if (!normalizedType || !normalizedTargetId) return false;
      return favourites[normalizedType].has(normalizedTargetId);
    },
    [favourites, isCustomer],
  );

  const toggleFavourite = useCallback(
    async (type, targetId) => {
      const normalizedType = normalizeType(type);
      const normalizedTargetId = normalizeTargetId(targetId);

      if (!normalizedType || !normalizedTargetId) return false;

      if (!signedInUser) {
        navigate('/login', {
          state: { from: `${location.pathname}${location.search}${location.hash}` },
        });
        return false;
      }

      if (!isCustomer || isLoading) return false;

      const key = `${normalizedType}:${normalizedTargetId}`;
      if (pendingKeysRef.current.has(key)) return false;

      const wasFavourited = favourites[normalizedType].has(normalizedTargetId);
      pendingKeysRef.current.add(key);

      setFavouritesState((current) => {
        const currentData = current.userId === signedInUser.id
          ? current.data
          : EMPTY_FAVOURITES;
        const nextData = {
          ...currentData,
          [normalizedType]: new Set(currentData[normalizedType]),
        };
        if (wasFavourited) {
          nextData[normalizedType].delete(normalizedTargetId);
        } else {
          nextData[normalizedType].add(normalizedTargetId);
        }
        return { userId: signedInUser.id, data: nextData };
      });

      try {
        if (wasFavourited) {
          await removeFavourite(normalizedType, normalizedTargetId);
          toast?.success?.('Removed from favorites');
        } else {
          await addFavourite(normalizedType, normalizedTargetId);
          toast?.success?.('Saved to favorites');
        }
        return true;
      } catch (error) {
        setFavouritesState((current) => {
          const currentData = current.userId === signedInUser.id
            ? current.data
            : EMPTY_FAVOURITES;
          const nextData = {
            ...currentData,
            [normalizedType]: new Set(currentData[normalizedType]),
          };
          if (wasFavourited) {
            nextData[normalizedType].add(normalizedTargetId);
          } else {
            nextData[normalizedType].delete(normalizedTargetId);
          }
          return { userId: signedInUser.id, data: nextData };
        });
        toast?.error?.(error?.message || 'Could not update favorites');
        return false;
      } finally {
        pendingKeysRef.current.delete(key);
      }
    },
    [favourites, isCustomer, isLoading, location.hash, location.pathname, location.search, navigate, signedInUser, toast],
  );

  return useMemo(
    () => ({
      favourites,
      favoriteTypes: FAVOURITE_TYPES,
      isCustomer,
      isGuest,
      isLoading,
      isFavourited,
      showFavourite,
      toggleFavourite,
    }),
    [favourites, isCustomer, isGuest, isFavourited, isLoading, showFavourite, toggleFavourite],
  );
}

export default useCustomerFavourites;
