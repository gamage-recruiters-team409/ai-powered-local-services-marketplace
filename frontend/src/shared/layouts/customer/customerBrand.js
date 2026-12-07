export const CUSTOMER_BRAND = Object.freeze({
  name: 'LocalServe',
  nameStart: 'Local',
  nameEnd: 'Serve',
  logoSrc: null,
  footerBrand: 'LocalServe',
  footerText: `© ${new Date().getFullYear()} LocalServe · Sri Lanka`,
  // Only pages that exist today (About / Help Centre / Terms / Privacy pages are not built yet).
  footerLinks: [
    { label: 'Home', href: '/' },
    { label: 'Categories', href: '/categories' },
    { label: 'Find services', href: '/search' },
    { label: 'My Bookings', href: '/customer/bookings' },
  ],
})
