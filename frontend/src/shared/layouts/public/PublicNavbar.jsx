import { useState, useEffect, useRef, useCallback } from 'react'
import { Link, useLocation } from 'react-router-dom'
import { PUBLIC_BRAND, PUBLIC_CITIES } from './publicBrand'
import styles from './PublicNavbar.module.css'

function getUserDisplayName(user) {
  if (!user) return ''
  return (
    user.fullName?.trim() ||
    user.name?.trim() ||
    user.email?.trim() ||
    'Account'
  )
}

function getUserInitials(name) {
  const parts = String(name || 'U')
    .trim()
    .split(/\s+/)
    .filter(Boolean)
  if (parts.length >= 2) {
    return `${parts[0][0]}${parts[1][0]}`.toUpperCase()
  }
  return (parts[0] || 'U').slice(0, 2).toUpperCase()
}

const ROLE_LABELS = Object.freeze({
  SUPER_ADMIN: 'Super Admin',
  ADMIN: 'Admin',
  SUPPORT_ADMIN: 'Support Admin',
  MODERATOR: 'Moderator',
  FINANCE_ADMIN: 'Finance Admin',
  PROVIDER: 'Provider',
  CUSTOMER: 'Customer',
})

const DRAWER_FOCUSABLE_SELECTOR = [
  'a[href]',
  'button:not([disabled])',
  'input:not([disabled]):not([type="hidden"])',
  'select:not([disabled])',
  'textarea:not([disabled])',
  '[tabindex]:not([tabindex="-1"])',
].join(', ')

function formatRoleLabel(role) {
  if (!role) return null
  return ROLE_LABELS[role] || null
}

export function PublicNavbar({
  selectedCity = 'Colombo',
  onCityChange,
  cities = PUBLIC_CITIES,
  user = null,
  accountMenuItems = [],
  showBecomeProvider = true,
  onLogout,
}) {
  const location = useLocation()
  const [scrolled, setScrolled] = useState(false)
  const [cityMenuOpen, setCityMenuOpen] = useState(false)
  const [accountMenuOpen, setAccountMenuOpen] = useState(false)
  const [mobileMenuOpen, setMobileMenuOpen] = useState(false)
  const [loggingOut, setLoggingOut] = useState(false)
  const cityRef = useRef(null)
  const cityTriggerRef = useRef(null)
  const accountRef = useRef(null)
  const accountTriggerRef = useRef(null)
  const mobileMenuBtnRef = useRef(null)
  const mobileDrawerRef = useRef(null)
  const restoreMobileFocusRef = useRef(false)
  const menuStateRef = useRef({ cityMenuOpen: false, accountMenuOpen: false, mobileMenuOpen: false })

  const closeMobileDrawer = useCallback(({ restoreFocus = false } = {}) => {
    restoreMobileFocusRef.current = Boolean(restoreFocus)
    setMobileMenuOpen(false)
  }, [])

  useEffect(() => {
    menuStateRef.current = { cityMenuOpen, accountMenuOpen, mobileMenuOpen }
  }, [cityMenuOpen, accountMenuOpen, mobileMenuOpen])

  const displayName = getUserDisplayName(user)
  const initials = getUserInitials(displayName)
  const roleLabel = formatRoleLabel(user?.role)
  const menuItems = Array.isArray(accountMenuItems) ? accountMenuItems : []

  useEffect(() => {
    const onScroll = () => {
      setScrolled(window.scrollY > 18)
    }
    onScroll()
    window.addEventListener('scroll', onScroll, { passive: true })
    return () => window.removeEventListener('scroll', onScroll)
  }, [])

  useEffect(() => {
    const handleClickOutside = (event) => {
      if (cityRef.current && !cityRef.current.contains(event.target)) {
        setCityMenuOpen(false)
      }
      if (accountRef.current && !accountRef.current.contains(event.target)) {
        setAccountMenuOpen(false)
      }
    }
    const handleEscape = (event) => {
      if (event.key === 'Escape') {
        const {
          cityMenuOpen: wasCityOpen,
          accountMenuOpen: wasAccountOpen,
          mobileMenuOpen: wasMobileOpen,
        } = menuStateRef.current
        setCityMenuOpen(false)
        setAccountMenuOpen(false)
        if (wasMobileOpen) {
          closeMobileDrawer({ restoreFocus: true })
        } else if (wasAccountOpen) {
          accountTriggerRef.current?.focus()
        } else if (wasCityOpen) {
          cityTriggerRef.current?.focus()
        }
      }
    }
    document.addEventListener('mousedown', handleClickOutside)
    document.addEventListener('keydown', handleEscape)
    return () => {
      document.removeEventListener('mousedown', handleClickOutside)
      document.removeEventListener('keydown', handleEscape)
    }
  }, [closeMobileDrawer])

  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return
    const desktopQuery = window.matchMedia('(min-width: 769px)')
    const closeOnDesktop = (event) => {
      if (event.matches) {
        closeMobileDrawer({ restoreFocus: false })
      }
    }
    if (typeof desktopQuery.addEventListener === 'function') {
      desktopQuery.addEventListener('change', closeOnDesktop)
      return () => desktopQuery.removeEventListener('change', closeOnDesktop)
    }
    desktopQuery.addListener?.(closeOnDesktop)
    return () => desktopQuery.removeListener?.(closeOnDesktop)
  }, [closeMobileDrawer])

  useEffect(() => {
    if (!mobileMenuOpen || typeof document === 'undefined') return
    const triggerEl = mobileMenuBtnRef.current
    const previousOverflow = document.body.style.overflow
    document.body.style.overflow = 'hidden'

    const getFocusable = () => {
      const drawer = mobileDrawerRef.current
      if (!drawer) return []
      return Array.from(drawer.querySelectorAll(DRAWER_FOCUSABLE_SELECTOR)).filter(
        (el) => el instanceof HTMLElement && !el.hasAttribute('disabled') && el.getAttribute('aria-hidden') !== 'true',
      )
    }

    const focusInitial = () => {
      const drawer = mobileDrawerRef.current
      if (!drawer) return
      const focusables = getFocusable()
      if (focusables.length > 0) {
        focusables[0].focus()
      } else {
        drawer.focus()
      }
    }

    const frameId =
      typeof window !== 'undefined' && typeof window.requestAnimationFrame === 'function'
        ? window.requestAnimationFrame(focusInitial)
        : 0
    if (!frameId) {
      focusInitial()
    }

    const handleTrapTab = (event) => {
      if (event.key !== 'Tab') return
      const drawer = mobileDrawerRef.current
      if (!drawer) return
      const focusables = getFocusable()
      if (focusables.length === 0) {
        event.preventDefault()
        drawer.focus()
        return
      }
      const first = focusables[0]
      const last = focusables[focusables.length - 1]
      const active = document.activeElement
      if (event.shiftKey) {
        if (active === first || !drawer.contains(active)) {
          event.preventDefault()
          last.focus()
        }
      } else if (active === last || !drawer.contains(active)) {
        event.preventDefault()
        first.focus()
      }
    }

    document.addEventListener('keydown', handleTrapTab)
    return () => {
      if (frameId && typeof window !== 'undefined' && typeof window.cancelAnimationFrame === 'function') {
        window.cancelAnimationFrame(frameId)
      }
      document.removeEventListener('keydown', handleTrapTab)
      document.body.style.overflow = previousOverflow
      if (restoreMobileFocusRef.current) {
        restoreMobileFocusRef.current = false
        if (triggerEl?.isConnected) {
          triggerEl.focus()
        }
      }
    }
  }, [mobileMenuOpen])

  const handleSelectCity = (cityId) => {
    onCityChange?.(cityId)
    setCityMenuOpen(false)
  }

  const handleLogoutClick = async () => {
    if (loggingOut) return
    setAccountMenuOpen(false)
    closeMobileDrawer({ restoreFocus: false })
    if (typeof onLogout !== 'function') return
    setLoggingOut(true)
    try {
      await onLogout()
    } finally {
      setLoggingOut(false)
    }
  }

  return (
    <header
      className={`${styles.header} ${scrolled ? styles.headerScrolled : ''}`}
      data-scrolled={scrolled ? 'true' : 'false'}
    >
      <div className={styles.inner}>
        {/* Left: Brand + Primary Links */}
        <div className={styles.leftGroup}>
          <Link to="/" className={styles.brandLink} aria-label="F Y X O Home">
            <span className={`${styles.logoMark} ${PUBLIC_BRAND.logoSrc ? styles.logoMarkImage : ''}`} aria-hidden="true">
              {PUBLIC_BRAND.logoSrc ? (
                <img src={PUBLIC_BRAND.logoSrc} alt="" className={styles.logoImage} />
              ) : (
                <svg width="20" height="20" viewBox="0 0 24 24" fill="none">
                  <path
                    d="M14.7 6.3a3.5 3.5 0 0 0-4.9 4.9L6.1 14.9a1.5 1.5 0 0 0 2.1 2.1l3.7-3.7a3.5 3.5 0 0 0 4.9-4.9l-2.1 2.1-1.4-1.4 1.4-2.8z"
                    fill="#ffffff"
                  />
                </svg>
              )}
            </span>
            <span className={styles.wordmark}>
              <span className={styles.wordmarkLocal}>{PUBLIC_BRAND.nameStart}</span>
              <span className={styles.wordmarkServe}>{PUBLIC_BRAND.nameEnd}</span>
            </span>
          </Link>

          <nav className={styles.desktopNav} aria-label="Primary navigation">
            {PUBLIC_BRAND.navLinks.map((item) => {
              const isActive = location.pathname === item.to
              return (
                <Link
                  key={item.to}
                  to={item.to}
                  className={`${styles.navLink} ${isActive ? styles.navLinkActive : ''}`}
                  aria-current={isActive ? 'page' : undefined}
                >
                  {item.label}
                </Link>
              )
            })}
          </nav>
        </div>

        {/* Right: City Dropdown + Provider & Auth Actions */}
        <div className={styles.rightGroup}>
          <div className={styles.cityDropdownWrap} ref={cityRef}>
            <button
              ref={cityTriggerRef}
              type="button"
              className={styles.cityTrigger}
              aria-haspopup="listbox"
              aria-expanded={cityMenuOpen}
              aria-label={`Selected city: ${selectedCity}`}
              onClick={() => {
                setAccountMenuOpen(false)
                setCityMenuOpen((prev) => !prev)
              }}
            >
              <svg
                width="15"
                height="15"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2"
                strokeLinecap="round"
                strokeLinejoin="round"
                className={styles.pinIcon}
                aria-hidden="true"
              >
                <path d="M20 10c0 6-8 12-8 12s-8-6-8-12a8 8 0 0 1 16 0Z" />
                <circle cx="12" cy="10" r="3" />
              </svg>
              <span>{selectedCity}</span>
              <svg
                width="14"
                height="14"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2.2"
                strokeLinecap="round"
                strokeLinejoin="round"
                className={`${styles.chevron} ${cityMenuOpen ? styles.chevronOpen : ''}`}
                aria-hidden="true"
              >
                <path d="m6 9 6 6 6-6" />
              </svg>
            </button>

            {cityMenuOpen && (
              <ul
                className={styles.cityMenu}
                role="listbox"
                aria-label="Select city"
              >
                {cities.map((city) => {
                  const active = city.id === selectedCity
                  return (
                    <li key={city.id} role="presentation">
                      <button
                        type="button"
                        role="option"
                        aria-selected={active}
                        className={`${styles.cityOption} ${active ? styles.cityOptionActive : ''}`}
                        onClick={() => handleSelectCity(city.id)}
                      >
                        <span>{city.label}</span>
                        <span className={styles.cityOptionMeta}>{city.region}</span>
                      </button>
                    </li>
                  )
                })}
              </ul>
            )}
          </div>

          {showBecomeProvider && (
            <Link to="/register?role=provider" className={styles.providerBtn}>
              Become a Provider
            </Link>
          )}

          {user ? (
            <div className={styles.accountDropdownWrap} ref={accountRef}>
              <button
                ref={accountTriggerRef}
                type="button"
                className={styles.accountTrigger}
                aria-haspopup="menu"
                aria-expanded={accountMenuOpen}
                aria-label={`Account menu: ${displayName}`}
                onClick={() => {
                  setCityMenuOpen(false)
                  setAccountMenuOpen((prev) => !prev)
                }}
              >
                <span className={styles.accountAvatar} aria-hidden="true">
                  {initials}
                </span>
                <span className={styles.accountName}>{displayName}</span>
                <svg
                  width="14"
                  height="14"
                  viewBox="0 0 24 24"
                  fill="none"
                  stroke="currentColor"
                  strokeWidth="2.2"
                  strokeLinecap="round"
                  strokeLinejoin="round"
                  className={`${styles.chevron} ${accountMenuOpen ? styles.chevronOpen : ''}`}
                  aria-hidden="true"
                >
                  <path d="m6 9 6 6 6-6" />
                </svg>
              </button>

              {accountMenuOpen && (
                <div
                  className={styles.accountMenu}
                  role="menu"
                  aria-label="Account navigation"
                >
                  <div className={styles.accountMenuHeader}>
                    <span className={styles.accountMenuNameRow}>
                      <strong className={styles.accountMenuName}>{displayName}</strong>
                      {roleLabel && (
                        <span className={styles.accountMenuRole}>{roleLabel}</span>
                      )}
                    </span>
                    {user.email && (
                      <span className={styles.accountMenuEmail}>{user.email}</span>
                    )}
                  </div>

                  {menuItems.length > 0 && (
                    <div className={styles.accountMenuList}>
                      {menuItems.map((item) => (
                        <Link
                          key={item.id || item.to}
                          to={item.to}
                          role="menuitem"
                          className={styles.accountMenuItem}
                          onClick={() => setAccountMenuOpen(false)}
                        >
                          {item.label}
                        </Link>
                      ))}
                    </div>
                  )}

                  {typeof onLogout === 'function' && (
                    <>
                      <div className={styles.accountMenuDivider} role="separator" />
                      <button
                        type="button"
                        role="menuitem"
                        className={styles.accountLogoutBtn}
                        disabled={loggingOut}
                        onClick={handleLogoutClick}
                      >
                        <svg
                          width="15"
                          height="15"
                          viewBox="0 0 24 24"
                          fill="none"
                          stroke="currentColor"
                          strokeWidth="2"
                          strokeLinecap="round"
                          strokeLinejoin="round"
                          aria-hidden="true"
                        >
                          <path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4" />
                          <polyline points="16 17 21 12 16 7" />
                          <line x1="21" y1="12" x2="9" y2="12" />
                        </svg>
                        <span>{loggingOut ? 'Logging out...' : 'Log out'}</span>
                      </button>
                    </>
                  )}
                </div>
              )}
            </div>
          ) : (
            <>
              <Link to="/login" className={styles.loginLink}>
                Log in
              </Link>
              <Link to="/register" className={styles.signupBtn}>
                Sign up
              </Link>
            </>
          )}

          <button
            ref={mobileMenuBtnRef}
            type="button"
            className={styles.mobileMenuBtn}
            aria-label={mobileMenuOpen ? 'Close navigation menu' : 'Open navigation menu'}
            aria-expanded={mobileMenuOpen}
            aria-controls="public-navbar-mobile-drawer"
            onClick={() => {
              if (mobileMenuOpen) {
                closeMobileDrawer({ restoreFocus: true })
              } else {
                setMobileMenuOpen(true)
              }
            }}
          >
            {mobileMenuOpen ? (
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round">
                <path d="M18 6 6 18M6 6l12 12" />
              </svg>
            ) : (
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round">
                <path d="M4 7h16M4 12h16M4 17h16" />
              </svg>
            )}
          </button>
        </div>
      </div>

      {/* Mobile Drawer */}
      {mobileMenuOpen && (
        <>
          <div
            className={styles.mobileBackdrop}
            data-testid="public-navbar-mobile-backdrop"
            aria-hidden="true"
            onClick={() => closeMobileDrawer({ restoreFocus: true })}
          />
          <div
            id="public-navbar-mobile-drawer"
            ref={mobileDrawerRef}
            className={styles.mobileDrawer}
            role="dialog"
            aria-modal="true"
            aria-label="Mobile navigation menu"
            tabIndex={-1}
          >
          <div className={styles.mobileDrawerHeader}>
            <span className={styles.mobileDrawerTitle}>Navigation</span>
            <button
              type="button"
              className={styles.mobileDrawerCloseBtn}
              aria-label="Close mobile navigation menu"
              onClick={() => closeMobileDrawer({ restoreFocus: true })}
            >
              <svg
                width="18"
                height="18"
                viewBox="0 0 24 24"
                fill="none"
                stroke="currentColor"
                strokeWidth="2.2"
                strokeLinecap="round"
                aria-hidden="true"
              >
                <path d="M18 6 6 18M6 6l12 12" />
              </svg>
            </button>
          </div>
          <nav className={styles.mobileNavLinks} aria-label="Mobile navigation">
            {PUBLIC_BRAND.navLinks.map((item) => (
              <Link
                key={item.to}
                to={item.to}
                className={styles.mobileNavLink}
                onClick={() => closeMobileDrawer({ restoreFocus: false })}
              >
                {item.label}
              </Link>
            ))}
          </nav>

          <div className={styles.mobileCitySection}>
            <span className={styles.mobileCityLabel}>Service City</span>
            <div className={styles.mobileCityPills}>
              {cities.map((city) => (
                <button
                  key={city.id}
                  type="button"
                  className={`${styles.mobileCityPill} ${city.id === selectedCity ? styles.mobileCityPillActive : ''}`}
                  onClick={() => {
                    handleSelectCity(city.id)
                    closeMobileDrawer({ restoreFocus: true })
                  }}
                >
                  {city.label}
                </button>
              ))}
            </div>
          </div>

          <div className={styles.mobileActions}>
            {showBecomeProvider && (
              <Link
                to="/register?role=provider"
                className={styles.mobileProviderBtn}
                onClick={() => closeMobileDrawer({ restoreFocus: false })}
              >
                Become a Provider
              </Link>
            )}

            {user ? (
              <div className={styles.mobileAccountSection}>
                <div className={styles.mobileAccountCard}>
                  <span className={styles.accountAvatar} aria-hidden="true">
                    {initials}
                  </span>
                  <div className={styles.mobileAccountMeta}>
                    <span className={styles.accountMenuNameRow}>
                      <strong className={styles.accountMenuName}>{displayName}</strong>
                      {roleLabel && (
                        <span className={styles.accountMenuRole}>{roleLabel}</span>
                      )}
                    </span>
                    {user.email && (
                      <span className={styles.accountMenuEmail}>{user.email}</span>
                    )}
                  </div>
                </div>

                {menuItems.length > 0 && (
                  <nav className={styles.mobileAccountLinks} aria-label="Account links">
                    {menuItems.map((item) => (
                      <Link
                        key={item.id || item.to}
                        to={item.to}
                        className={styles.mobileAccountLink}
                        onClick={() => closeMobileDrawer({ restoreFocus: false })}
                      >
                        {item.label}
                      </Link>
                    ))}
                  </nav>
                )}

                {typeof onLogout === 'function' && (
                  <button
                    type="button"
                    className={styles.mobileLogoutBtn}
                    disabled={loggingOut}
                    onClick={handleLogoutClick}
                  >
                    {loggingOut ? 'Logging out...' : 'Log out'}
                  </button>
                )}
              </div>
            ) : (
              <div className={styles.mobileAuthRow}>
                <Link
                  to="/login"
                  className={styles.mobileLoginBtn}
                  onClick={() => closeMobileDrawer({ restoreFocus: false })}
                >
                  Log in
                </Link>
                <Link
                  to="/register"
                  className={styles.mobileSignupBtn}
                  onClick={() => closeMobileDrawer({ restoreFocus: false })}
                >
                  Sign up
                </Link>
              </div>
            )}
          </div>
          </div>
        </>
      )}
    </header>
  )
}
