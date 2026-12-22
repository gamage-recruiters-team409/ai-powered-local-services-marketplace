import { useCallback } from 'react'
import { useNavigate } from 'react-router-dom'

import { useAuth } from '../../auth'
import { CustomerLayout } from '../../../shared/layouts/customer'

/**
 * WP08 customer pages inside the shared Customer Common Layout (Disura, unchanged):
 * header, account sidebar (MY ACTIVITY / MY ACCOUNT), mobile bottom nav and footer.
 * Same user mapping as routes/customer/CustomerLayoutRoute; used where the page is not
 * registered under CustomerGuards (the dev-only completion preview).
 */
export default function CustomerShell({ showAccountNav = true, children }) {
  const { user, logout } = useAuth()
  const navigate = useNavigate()

  const handleLogout = useCallback(async () => {
    await logout()
    navigate('/login', { replace: true })
  }, [logout, navigate])

  return (
    <CustomerLayout
      user={
        user
          ? { name: user.name ?? '', email: user.email ?? '', avatarUrl: user.profileImageUrl ?? null }
          : undefined
      }
      showAccountNav={showAccountNav}
      onLogout={handleLogout}
    >
      {children}
    </CustomerLayout>
  )
}
