import { ADMIN_ROLES, ROLES } from '../constants/roles';

export const DEFAULT_CUSTOMER_HOME = '/';
export const DEFAULT_ADMIN_HOME = '/admin';
export const DEFAULT_PROVIDER_HOME = '/provider/profile';

const DUMMY_ORIGIN = 'http://app.local';
const MAX_REDIRECT_LENGTH = 2048;

const GUEST_ONLY_PREFIXES = [
  '/login',
  '/register',
  '/forgot-password',
  '/reset-password',
  '/verify-email',
  '/check-email',
];

const SCHEME_PREFIX_REGEX = /^[a-zA-Z][a-zA-Z\d+\-.]*:/;

function hasControlChar(str) {
  for (let i = 0; i < str.length; i += 1) {
    const code = str.charCodeAt(i);
    if (code <= 0x1f || code === 0x7f) {
      return true;
    }
  }
  return false;
}

function extractCandidate(stateFrom) {
  if (typeof stateFrom === 'string') {
    return stateFrom;
  }
  if (stateFrom && typeof stateFrom === 'object' && typeof stateFrom.pathname === 'string') {
    const search = typeof stateFrom.search === 'string' ? stateFrom.search : '';
    const hash = typeof stateFrom.hash === 'string' ? stateFrom.hash : '';
    return `${stateFrom.pathname}${search}${hash}`;
  }
  return null;
}

function matchesPrefix(path, prefix) {
  return path === prefix || path.startsWith(`${prefix}/`);
}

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
 * Normalises and validates stateFrom as a strict internal relative path:
 * - Supports string or location-like object ({ pathname, search, hash })
 * - Rejects external URLs, schemes, protocol-relative paths, backslashes,
 *   control chars/whitespace in path, encoded/unencoded dot traversal, and overlong inputs
 * - Auth/guest-only pages are excluded (/login, /register, etc.) on segment boundaries
 * - Cross-role guard: a PROVIDER cannot be redirected to /customer or /admin
 * - Cross-role guard: a CUSTOMER cannot be redirected to /provider or /admin
 *
 * Otherwise, falls back to the user's role landing path.
 *
 * @param {{ role?: string }} user
 * @param {string | { pathname?: string, search?: string, hash?: string }} stateFrom
 * @returns {string}
 */
export function resolvePostLoginRedirect(user, stateFrom) {
  const fallback = getRoleHomePath(user?.role);
  const candidate = extractCandidate(stateFrom);

  if (!candidate || candidate.length > MAX_REDIRECT_LENGTH) {
    return fallback;
  }

  if (!candidate.startsWith('/') || candidate.startsWith('//')) {
    return fallback;
  }

  if (candidate.includes('\\') || hasControlChar(candidate) || SCHEME_PREFIX_REGEX.test(candidate)) {
    return fallback;
  }

  const pathEnd = candidate.search(/[?#]/);
  const rawPath = pathEnd === -1 ? candidate : candidate.slice(0, pathEnd);
  if (/\s/.test(rawPath)) {
    return fallback;
  }

  let parsed;
  try {
    parsed = new URL(candidate, DUMMY_ORIGIN);
  } catch {
    return fallback;
  }

  if (parsed.origin !== DUMMY_ORIGIN || !parsed.pathname.startsWith('/') || parsed.pathname.startsWith('//')) {
    return fallback;
  }

  let decodedPathname;
  try {
    decodedPathname = decodeURIComponent(parsed.pathname);
  } catch {
    return fallback;
  }

  if (decodedPathname.includes('..') || decodedPathname.includes('\\')) {
    return fallback;
  }

  const normalizedForCheck = decodedPathname.toLowerCase().replace(/\/+$/, '') || '/';

  if (GUEST_ONLY_PREFIXES.some((prefix) => matchesPrefix(normalizedForCheck, prefix))) {
    return fallback;
  }

  const role = user?.role;
  if (
    role === ROLES.PROVIDER &&
    (matchesPrefix(normalizedForCheck, '/customer') || matchesPrefix(normalizedForCheck, '/admin'))
  ) {
    return fallback;
  }

  if (
    role === ROLES.CUSTOMER &&
    (matchesPrefix(normalizedForCheck, '/provider') || matchesPrefix(normalizedForCheck, '/admin'))
  ) {
    return fallback;
  }

  return `${parsed.pathname}${parsed.search}${parsed.hash}`;
}
