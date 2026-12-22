import { useCallback, useContext, useMemo } from 'react'
import { useNavigate } from 'react-router-dom'

import { ProviderLayout } from '../../../shared/layouts/provider'
import tokenStore from '../../../shared/services/tokenStore'
import {
  AuthContext,
  RequireAuth,
  RequirePasswordChanged,
  RequireRole,
  ROLES,
} from '../../auth'

const LOGIN_PATH = '/login'
const PROVIDER_ONLY = [ROLES.PROVIDER]

const FALLBACK_PROVIDER_USER = {
  name: 'Service Provider',
  email: 'provider@marketplace.local',
}

/**
 * Wraps WP03 Provider Listing screens inside the shared WP02 ProviderLayout,
 * binding the authenticated provider identity and logout from WP01 AuthContext.
 * ToastProvider is supplied globally at the root in App.jsx.
 */
export function ProviderListingShell({ children }) {
  const navigate = useNavigate()
  const auth = useContext(AuthContext)

  const providerUser = useMemo(() => {
    const currentUser = auth?.user
    if (!currentUser) {
      return FALLBACK_PROVIDER_USER
    }
    const displayName =
      currentUser.fullName?.trim() ||
      currentUser.name?.trim() ||
      (currentUser.email ? currentUser.email.split('@')[0] : '') ||
      FALLBACK_PROVIDER_USER.name
    return {
      name: displayName,
      email: currentUser.email || FALLBACK_PROVIDER_USER.email,
    }
  }, [auth?.user])

  const handleLogout = useCallback(async () => {
    try {
      if (typeof auth?.logout === 'function') {
        await auth.logout()
      } else {
        tokenStore.clear()
      }
    } finally {
      try {
        if (typeof window !== 'undefined' && window.sessionStorage) {
          const keysToRemove = []
          for (let idx = 0; idx < window.sessionStorage.length; idx += 1) {
            const key = window.sessionStorage.key(idx)
            if (
              key &&
              (key === 'wp03.providerListings.v1' || key.startsWith('wp03.wizardDraft.new.v1'))
            ) {
              keysToRemove.push(key)
            }
          }
          keysToRemove.forEach((key) => window.sessionStorage.removeItem(key))
        }
      } catch {
        // Ignore sessionStorage cleanup issues on logout
      }
      navigate(LOGIN_PATH, { replace: true })
    }
  }, [auth, navigate])

  return (
    <ProviderLayout user={providerUser} onLogout={handleLogout}>
      {children}
    </ProviderLayout>
  )
}

/**
 * Guard order agreed with WP01:
 * RequireAuth -> RequirePasswordChanged -> RequireRole(PROVIDER).
 */
export function ProviderListingGuard({ children }) {
  return (
    <RequireAuth>
      <RequirePasswordChanged>
        <RequireRole roles={PROVIDER_ONLY}>
          <ProviderListingShell>{children}</ProviderListingShell>
        </RequireRole>
      </RequirePasswordChanged>
    </RequireAuth>
  )
}
