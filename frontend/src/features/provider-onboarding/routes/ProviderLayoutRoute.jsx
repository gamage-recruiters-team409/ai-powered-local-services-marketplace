import { useAuth } from '../../auth'
import { NotificationBell } from '../../messaging-notifications/components/NotificationBell'
import { ProviderMessagesAction } from '../../messaging-notifications/components/ProviderMessagesAction'
import { useUnreadCounts } from '../../messaging-notifications/hooks/useUnreadCounts'
import { ProviderLayout } from '../../../shared/layouts/provider'

export default function ProviderLayoutRoute() {
  const { user, logout } = useAuth()
  const { messageCount } = useUnreadCounts()

  return (
    <ProviderLayout
      user={{
        name: user?.fullName || user?.name || 'Provider',
        email: user?.email || '',
      }}
      messageCount={messageCount}
      messagesAction={<ProviderMessagesAction />}
      notificationsAction={<NotificationBell role="PROVIDER" />}
      onLogout={logout}
    />
  )
}
