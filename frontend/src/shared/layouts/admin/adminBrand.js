/**
 * Brand settings for the admin layout. Names, logo and footer may change:
 * update them here only.
 *
 * logoSrc: image URL for a custom logo; null uses the default wrench icon.
 */
export const ADMIN_BRAND = Object.freeze({
  name: 'F Y X O',
  // Ending of the name shown in the primary colour. Empty = one colour.
  nameHighlight: '',
  portalLabel: 'Admin portal',
  logoSrc: '/logo.png',
  footerText: `© ${new Date().getFullYear()} F Y X O`,
  footerLinks: [
    { label: 'Help', href: '/help' },
    { label: 'Terms', href: '/terms' },
  ],
})
