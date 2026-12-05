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

const LOAD_STATUS = {
  IDLE: 'idle',
  LOADING: 'loading',
  READY: 'ready',
  UNAVAILABLE: 'unavailable',
};

const EMPTY_STATUS = {
  PROVIDER: LOAD_STATUS.IDLE,
  LISTING: LOAD_STATUS.IDLE,
};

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

function createEmptyState(userId, generation) {
  return {
    userId,
    generation,
    data: createEmptyFavourites(),
    status: { ...EMPTY_STATUS },
  };
}

function loadingStatus() {
  return {
    PROVIDER: LOAD_STATUS.LOADING,
    LISTING: LOAD_STATUS.LOADING,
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
  const sessionRef = useRef({ userId: null, generation: 0 });
  const [fetchNonce, setFetchNonce] = useState(0);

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

  const [favouritesState, setFavouritesState] = useState(() => createEmptyState(null, 0));

  useEffect(() => {
    const userId = isCustomer ? signedInUser.id : null;
    const generation = sessionRef.current.generation + 1;
    sessionRef.current = { userId, generation };
    pendingKeysRef.current.clear();
    setFavouritesState(createEmptyState(userId, generation));
  }, [isCustomer, signedInUser?.id]);

  useEffect(() => {
    if (!isCustomer) {
      return undefined;
    }

    const session = sessionRef.current;
    const userId = session.userId;
    const generation = session.generation;
    let cancelled = false;

    setFavouritesState((current) => {
      if (current.userId !== userId || current.generation !== generation) return current;
      return {
        ...current,
        data: createEmptyFavourites(),
        status: loadingStatus(),
      };
    });

    FAVOURITE_TYPES.forEach((type) => {
      fetchAllTargetIds(type)
        .then((targetIds) => {
          if (cancelled || sessionRef.current.generation !== generation) return;

          setFavouritesState((current) => {
            if (current.userId !== userId || current.generation !== generation) return current;
            return {
              ...current,
              data: {
                ...current.data,
                [type]: new Set(targetIds),
              },
              status: {
                ...current.status,
                [type]: LOAD_STATUS.READY,
              },
            };
          });
        })
        .catch(() => {
          if (cancelled || sessionRef.current.generation !== generation) return;

          setFavouritesState((current) => {
            if (current.userId !== userId || current.generation !== generation) return current;
            return {
              ...current,
              data: {
                ...current.data,
                [type]: new Set(),
              },
              status: {
                ...current.status,
                [type]: LOAD_STATUS.UNAVAILABLE,
              },
            };
          });
          toast?.error?.(`Could not load ${type.toLowerCase()} favorites. Please retry.`);
        });
    });

    return () => {
      cancelled = true;
    };
  }, [fetchNonce, isCustomer, signedInUser?.id, toast]);

  const sessionMatches = Boolean(
    isCustomer
    && favouritesState.userId === signedInUser?.id
    && favouritesState.generation > 0,
  );
  const favourites = sessionMatches ? favouritesState.data : EMPTY_FAVOURITES;
  const favouriteStatus = useMemo(
    () => (sessionMatches ? favouritesState.status : EMPTY_STATUS),
    [favouritesState.status, sessionMatches],
  );
  const isLoading = Boolean(
    isCustomer
    && (!sessionMatches
      || FAVOURITE_TYPES.some((type) => favouriteStatus[type] === LOAD_STATUS.LOADING)),
  );
  const unavailableTypes = useMemo(
    () => (sessionMatches
      ? FAVOURITE_TYPES.filter((type) => favouriteStatus[type] === LOAD_STATUS.UNAVAILABLE)
      : []),
    [favouriteStatus, sessionMatches],
  );
  const favouritesUnavailable = unavailableTypes.length > 0;

  const isFavouriteTypeAvailable = useCallback(
    (type) => {
      const normalizedType = normalizeType(type);
      if (!normalizedType) return false;
      if (isGuest) return true;
      return favouriteStatus[normalizedType] === LOAD_STATUS.READY;
    },
    [favouriteStatus, isGuest],
  );

  const retryFavourites = useCallback(() => {
    if (isCustomer) setFetchNonce((nonce) => nonce + 1);
  }, [isCustomer]);

  const isFavourited = useCallback(
    (type, targetId) => {
      if (!isCustomer) return false;
      const normalizedType = normalizeType(type);
      const normalizedTargetId = normalizeTargetId(targetId);
      if (!normalizedType || !normalizedTargetId || !isFavouriteTypeAvailable(normalizedType)) return false;
      return favourites[normalizedType].has(normalizedTargetId);
    },
    [favourites, isCustomer, isFavouriteTypeAvailable],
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

      if (!isFavouriteTypeAvailable(normalizedType)) {
        toast?.error?.('Favorites are temporarily unavailable. Please retry.');
        return false;
      }

      const session = sessionRef.current;
      const key = `${session.generation}|${normalizedType}:${normalizedTargetId}`;
      if (pendingKeysRef.current.has(key)) return false;

      const wasFavourited = favourites[normalizedType].has(normalizedTargetId);
      const isCurrentSession = () => sessionRef.current.generation === session.generation
        && sessionRef.current.userId === session.userId;
      const updateCurrentSession = (mutate) => {
        setFavouritesState((current) => {
          if (!isCurrentSession()
            || current.userId !== session.userId
            || current.generation !== session.generation) {
            return current;
          }
          return mutate(current);
        });
      };

      pendingKeysRef.current.add(key);

      updateCurrentSession((current) => {
        const nextData = {
          ...current.data,
          [normalizedType]: new Set(current.data[normalizedType]),
        };
        if (wasFavourited) {
          nextData[normalizedType].delete(normalizedTargetId);
        } else {
          nextData[normalizedType].add(normalizedTargetId);
        }
        return { ...current, data: nextData };
      });

      try {
        if (wasFavourited) {
          await removeFavourite(normalizedType, normalizedTargetId);
        } else {
          await addFavourite(normalizedType, normalizedTargetId);
        }
        if (isCurrentSession()) {
          toast?.success?.(wasFavourited ? 'Removed from favorites' : 'Saved to favorites');
        }
        return true;
      } catch (error) {
        if (isCurrentSession()) {
          updateCurrentSession((current) => {
            const nextData = {
              ...current.data,
              [normalizedType]: new Set(current.data[normalizedType]),
            };
            if (wasFavourited) {
              nextData[normalizedType].add(normalizedTargetId);
            } else {
              nextData[normalizedType].delete(normalizedTargetId);
            }
            return { ...current, data: nextData };
          });
          toast?.error?.(error?.message || 'Could not update favorites');
        }
        return false;
      } finally {
        pendingKeysRef.current.delete(key);
      }
    },
    [
      favourites,
      isCustomer,
      isFavouriteTypeAvailable,
      isLoading,
      location.hash,
      location.pathname,
      location.search,
      navigate,
      signedInUser,
      toast,
    ],
  );

  return useMemo(
    () => ({
      favourites,
      favoriteTypes: FAVOURITE_TYPES,
      isCustomer,
      isGuest,
      isLoading,
      isFavourited,
      isFavouriteTypeAvailable,
      favouritesUnavailable,
      unavailableTypes,
      retryFavourites,
      showFavourite,
      toggleFavourite,
    }),
    [
      favourites,
      favouritesUnavailable,
      isCustomer,
      isFavourited,
      isFavouriteTypeAvailable,
      isGuest,
      isLoading,
      retryFavourites,
      showFavourite,
      toggleFavourite,
      unavailableTypes,
    ],
  );
}

export default useCustomerFavourites;
