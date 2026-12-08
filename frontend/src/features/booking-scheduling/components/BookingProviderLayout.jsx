import { Outlet } from 'react-router-dom'

import { useAuth } from '../../auth'
import { useScrollTopOnPathChange } from '../../../shared/hooks/useScrollTopOnPathChange'
import { ProviderLayout } from '../../../shared/layouts/provider'

/** The shared provider layout (WP02) with the signed-in provider's name; the layout itself is not changed. */
export function BookingProviderLayout() {
  const { user, logout } = useAuth()
  useScrollTopOnPathChange()
  return (
    <ProviderLayout user={{ name: user?.fullName || user?.name || 'Provider', email: user?.email || '' }} onLogout={logout}>
      <Outlet />
    </ProviderLayout>
  )
}
