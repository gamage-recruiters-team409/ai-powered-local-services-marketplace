export const CUSTOMER_BRAND = Object.freeze({
  name: 'F Y X O',
  nameStart: 'F Y X O',
  nameEnd: '',
  logoSrc: '/logo.png',
  footerBrand: 'F Y X O',
  footerText: `© ${new Date().getFullYear()} F Y X O · Sri Lanka`,
  // Only pages that exist today (About / Help Centre / Terms / Privacy pages are not built yet).
  footerLinks: [
    { label: 'Home', href: '/' },
    { label: 'Categories', href: '/categories' },
    { label: 'Find services', href: '/search' },
    { label: 'My Bookings', href: '/customer/bookings' },
  ],
})
