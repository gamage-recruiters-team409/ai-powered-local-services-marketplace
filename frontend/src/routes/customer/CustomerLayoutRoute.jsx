import { useCallback } from 'react'

import { useAuth } from '../../features/auth'
import { NotificationBell } from '../../features/messaging-notifications/components/NotificationBell'
import { useUnreadCounts } from '../../features/messaging-notifications/hooks/useUnreadCounts'
import { CustomerHeaderIconLink } from '../../shared/layouts/customer/CustomerHeaderIconLink'
import { CustomerLayout } from '../../shared/layouts/customer'

function CustomerMessagesAction() {
  const { messageCount } = useUnreadCounts()

  return (
    <CustomerHeaderIconLink
      to="/customer/messages"
      icon="messages"
      label="Messages"
      count={messageCount}
    />
  )
}

/**
 * Connects the Customer Common Layout to the signed-in user:
 * name and email for the header and sidebar, and logout.
 * After logout the guards send the user to the login page.
 */
export function CustomerLayoutRoute({ showAccountNav = false }) {
  const { user, logout } = useAuth()

  const handleLogout = useCallback(() => {
    logout()
  }, [logout])

  return (
    <CustomerLayout
      user={{
        name: user?.name ?? '',
        email: user?.email ?? '',
        avatarUrl: user?.profileImageUrl ?? null,
      }}
      showAccountNav={showAccountNav}
      messagesAction={<CustomerMessagesAction />}
      notificationsAction={<NotificationBell />}
      onLogout={handleLogout}
    />
  )
}
