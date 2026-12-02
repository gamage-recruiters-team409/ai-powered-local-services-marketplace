import { ROLES } from '../../../features/auth/constants/roles'

// Matches all 5 backend Role.java / disputes-admin ADMIN_ROLES values
export const ALL_ADMIN_ROLES = new Set([
  'SUPER_ADMIN',
  'ADMIN',
  'SUPPORT_ADMIN',
  'MODERATOR',
  'FINANCE_ADMIN',
])

export function resolveAccountNavigation(user, mustChangePassword) {
  if (!user) {
    return { items: [], showBecomeProvider: true }
  }
  if (mustChangePassword || user.mustChangePassword) {
    return {
      items: [{ id: 'change-password', label: 'Change Password', to: '/change-password' }],
      showBecomeProvider: false,
    }
  }
  if (user.role && ALL_ADMIN_ROLES.has(user.role)) {
    return {
      items: [{ id: 'admin-dashboard', label: 'Admin Dashboard', to: '/admin' }],
      showBecomeProvider: false,
    }
  }
  if (user.role === ROLES.PROVIDER) {
    return {
      items: [
        { id: 'provider-profile', label: 'Provider Profile', to: '/provider/profile' },
        { id: 'provider-verification', label: 'Verification', to: '/provider/verification' },
        { id: 'provider-earnings', label: 'Earnings & Payouts', to: '/provider/earnings' },
        { id: 'provider-disputes', label: 'My Disputes', to: '/provider/disputes' },
      ],
      showBecomeProvider: false,
    }
  }
  if (user.role === ROLES.CUSTOMER) {
    return {
      items: [
        { id: 'profile', label: 'Profile', to: '/customer/account/profile' },
        { id: 'addresses', label: 'Saved Addresses', to: '/customer/account/addresses' },
        { id: 'favorites', label: 'Favorites', to: '/customer/account/favorites' },
        { id: 'payments', label: 'Payments', to: '/customer/account/payments' },
        { id: 'settings', label: 'Settings', to: '/customer/account/settings' },
      ],
      showBecomeProvider: false,
    }
  }
  return { items: [], showBecomeProvider: false }
}
