import { CustomerPage } from '../../../shared/layouts/customer/CustomerPage';
import { ProviderPage } from '../../../shared/layouts/provider';

/**
 * Wraps WP06 messaging/notification screens in the appropriate role layout page header.
 */
export function MessagingPageShell({ role = 'CUSTOMER', title, showBack = true, children }) {
  if (role === 'PROVIDER') {
    return (
      <ProviderPage title={title} showBack={showBack} plain>
        {children}
      </ProviderPage>
    );
  }

  return (
    <CustomerPage title={title} showBack={showBack}>
      {children}
    </CustomerPage>
  );
}

export default MessagingPageShell;
