import { useCallback, useContext } from 'react'
import { useNavigate } from 'react-router-dom'

import { ProviderLayout } from '../../../shared/layouts/provider'
import { AuthContext } from '../../auth/context/authContextValue'
import { endSession, LOGIN_PATH } from '../../disputes-admin/services/authBridge'

/** The shared ProviderLayout (unchanged) around a dispute page, with the existing logout behaviour. */
export function ProviderDisputeShell({ children }) {
  const navigate = useNavigate()
  const authContext = useContext(AuthContext)

  const logout = useCallback(async () => {
    try {
      if (authContext?.logout) {
        await authContext.logout()
      }
    } catch {
      // ignore
    } finally {
      endSession()
      navigate(LOGIN_PATH, { replace: true })
    }
  }, [authContext, navigate])

  return <ProviderLayout onLogout={logout}>{children}</ProviderLayout>
}
