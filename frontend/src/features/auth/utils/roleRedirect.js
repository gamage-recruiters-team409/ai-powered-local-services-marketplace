import { ADMIN_ROLES, ROLES } from '../constants/roles';

export const DEFAULT_CUSTOMER_HOME = '/';
export const DEFAULT_ADMIN_HOME = '/admin';
export const DEFAULT_PROVIDER_HOME = '/provider/profile';

/**
 * Returns the default home landing path for a given role.
 *
 * - Admin roles (ADMIN, SUPER_ADMIN, SUPPORT_ADMIN, MODERATOR, FINANCE_ADMIN) land on /admin
 * - PROVIDER lands on /provider/profile (the primary existing provider area landing route)
 * - CUSTOMER and unrecognized / guest roles land on /
 *
 * @param {string} role
 * @returns {string}
 */
export function getRoleHomePath(role) {
  if (role && ADMIN_ROLES.includes(role)) {
    return DEFAULT_ADMIN_HOME;
  }
  if (role === ROLES.PROVIDER) {
    return DEFAULT_PROVIDER_HOME;
  }
  return DEFAULT_CUSTOMER_HOME;
}

/**
 * Resolves the destination path after login.
 *
 * If the user was trying to access a specific protected page (stateFrom):
 * - Auth/guest-only pages are excluded (/login, /register, etc.)
 * - Cross-role guard: a PROVIDER cannot be redirected to /customer/* or /admin/*
 * - Cross-role guard: a CUSTOMER cannot be redirected to /provider/* or /admin/*
 *
 * Otherwise, falls back to the user's role landing path.
 *
 * @param {{ role?: string }} user
 * @param {string} stateFrom
 * @returns {string}
 */
export function resolvePostLoginRedirect(user, stateFrom) {
  if (stateFrom && typeof stateFrom === 'string' && stateFrom.startsWith('/')) {
    // Prevent redirecting back to guest-only auth pages
    const guestOnlyPrefixes = [
      '/login',
      '/register',
      '/forgot-password',
      '/reset-password',
      '/verify-email',
      '/check-email',
    ];
    const isGuestPage = guestOnlyPrefixes.some((prefix) => stateFrom.startsWith(prefix));
    if (!isGuestPage) {
      const role = user?.role;
      // Prevent cross-role redirect: PROVIDER must not be sent to /customer or /admin
      if (role === ROLES.PROVIDER && (stateFrom.startsWith('/customer') || stateFrom.startsWith('/admin'))) {
        return getRoleHomePath(role);
      }
      // Prevent CUSTOMER from being sent to /provider or /admin
      if (role === ROLES.CUSTOMER && (stateFrom.startsWith('/provider') || stateFrom.startsWith('/admin'))) {
        return getRoleHomePath(role);
      }
      return stateFrom;
    }
  }

  return getRoleHomePath(user?.role);
}
