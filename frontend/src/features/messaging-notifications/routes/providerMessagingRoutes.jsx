import {
  RequireAuth,
  RequirePasswordChanged,
  RequireRole,
  ROLES,
} from '../../auth';
import { ProviderMessagingLayoutRoute } from '../components/ProviderMessagingLayoutRoute';
import ConversationPage from '../pages/ConversationPage';
import ConversationsPage from '../pages/ConversationsPage';
import NotificationsPage from '../pages/NotificationsPage';

const PROVIDER_ONLY = [ROLES.PROVIDER];

export const PROVIDER_MESSAGING_ROUTES = [
  { path: '/provider/messages', element: <ConversationsPage role="PROVIDER" /> },
  {
    path: '/provider/messages/conversations/:conversationId',
    element: <ConversationPage role="PROVIDER" mode="conversation" />,
  },
  { path: '/provider/messages/:bookingId', element: <ConversationPage role="PROVIDER" /> },
  { path: '/provider/notifications', element: <NotificationsPage role="PROVIDER" /> },
];

export const providerMessagingRoutes = {
  element: (
    <RequireAuth>
      <RequirePasswordChanged>
        <RequireRole roles={PROVIDER_ONLY}>
          <ProviderMessagingLayoutRoute />
        </RequireRole>
      </RequirePasswordChanged>
    </RequireAuth>
  ),
  children: PROVIDER_MESSAGING_ROUTES,
};
