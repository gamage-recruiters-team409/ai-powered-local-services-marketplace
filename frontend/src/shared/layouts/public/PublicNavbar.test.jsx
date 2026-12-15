// @vitest-environment jsdom
import { describe, it, expect, vi } from 'vitest'
import { act, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'
import { PublicNavbar } from './PublicNavbar'

function renderNavbar(props = {}) {
  return render(
    <MemoryRouter initialEntries={['/']}>
      <PublicNavbar {...props} />
    </MemoryRouter>
  )
}

describe('PublicNavbar (guest & auth-aware navigation)', () => {
  it('renders guest actions (Become a Provider, Log in, Sign up) when unauthenticated', () => {
    renderNavbar()

    expect(screen.getByRole('link', { name: 'Become a Provider' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Log in' })).toBeTruthy()
    expect(screen.getByRole('link', { name: 'Sign up' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: /Account menu:/i })).toBeNull()
  })

  it('renders user account dropdown with role links and working Log out when authenticated', async () => {
    const user = userEvent.setup()
    const onLogout = vi.fn().mockResolvedValue(undefined)

    renderNavbar({
      user: {
        name: 'Nimal Perera',
        email: 'nimal@localserve.lk',
        role: 'CUSTOMER',
      },
      accountMenuItems: [
        { id: 'profile', label: 'Profile', to: '/customer/account/profile' },
        { id: 'favorites', label: 'Favorites', to: '/customer/account/favorites' },
      ],
      showBecomeProvider: false,
      onLogout,
    })

    expect(screen.queryByRole('link', { name: 'Log in' })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Sign up' })).toBeNull()
    expect(screen.queryByRole('link', { name: 'Become a Provider' })).toBeNull()

    const accountBtn = screen.getByRole('button', { name: 'Account menu: Nimal Perera' })
    expect(accountBtn.getAttribute('aria-expanded')).toBe('false')
    expect(within(accountBtn).getByText('NP')).toBeTruthy()

    await user.click(accountBtn)
    expect(accountBtn.getAttribute('aria-expanded')).toBe('true')

    const menu = screen.getByRole('menu', { name: 'Account navigation' })
    expect(within(menu).getByText('nimal@localserve.lk')).toBeTruthy()
    expect(within(menu).getByText('Customer')).toBeTruthy()
    expect(
      within(menu).getByRole('menuitem', { name: 'Profile' }).getAttribute('href')
    ).toBe('/customer/account/profile')
    expect(
      within(menu).getByRole('menuitem', { name: 'Favorites' }).getAttribute('href')
    ).toBe('/customer/account/favorites')

    await user.click(within(menu).getByRole('menuitem', { name: 'Log out' }))
    expect(onLogout).toHaveBeenCalledTimes(1)
    expect(screen.queryByRole('menu', { name: 'Account navigation' })).toBeNull()
  })

  it('closes the account dropdown on Escape and keeps city & account menus mutually exclusive', async () => {
    const user = userEvent.setup()
    renderNavbar({
      user: { fullName: 'Kamal Silva', email: 'kamal@localserve.lk', role: 'PROVIDER' },
      accountMenuItems: [{ id: 'provider-profile', label: 'Provider Profile', to: '/provider/profile' }],
      showBecomeProvider: false,
      onLogout: vi.fn(),
    })

    expect(screen.queryByRole('link', { name: 'Become a Provider' })).toBeNull()

    await user.click(screen.getByRole('button', { name: 'Account menu: Kamal Silva' }))
    expect(screen.getByRole('menu', { name: 'Account navigation' })).toBeTruthy()

    // Opening City menu closes Account menu
    await user.click(screen.getByRole('button', { name: /Selected city: Colombo/i }))
    expect(screen.queryByRole('menu', { name: 'Account navigation' })).toBeNull()
    expect(screen.getByRole('listbox', { name: 'Select city' })).toBeTruthy()

    // Opening Account menu closes City menu, and Escape closes Account menu
    await user.click(screen.getByRole('button', { name: 'Account menu: Kamal Silva' }))
    expect(screen.queryByRole('listbox', { name: 'Select city' })).toBeNull()
    expect(screen.getByRole('menu', { name: 'Account navigation' })).toBeTruthy()

    await user.keyboard('{Escape}')
    expect(screen.queryByRole('menu', { name: 'Account navigation' })).toBeNull()
  })

  it('renders mobile drawer account card, role links, and Log out when authenticated', async () => {
    const user = userEvent.setup()
    const onLogout = vi.fn().mockResolvedValue(undefined)

    renderNavbar({
      user: { name: 'Admin User', email: 'admin@localserve.lk', role: 'ADMIN' },
      accountMenuItems: [{ id: 'admin-dashboard', label: 'Admin Dashboard', to: '/admin' }],
      showBecomeProvider: false,
      onLogout,
    })

    await user.click(screen.getByRole('button', { name: 'Open navigation menu' }))

    expect(screen.queryByRole('link', { name: 'Become a Provider' })).toBeNull()
    expect(screen.getByText('admin@localserve.lk')).toBeTruthy()
    expect(
      screen.getByRole('link', { name: 'Admin Dashboard' }).getAttribute('href')
    ).toBe('/admin')

    await user.click(screen.getByRole('button', { name: 'Log out' }))
    expect(onLogout).toHaveBeenCalledTimes(1)
  })

  it.each([
    ['SUPER_ADMIN', 'Super Admin'],
    ['SUPPORT_ADMIN', 'Support Admin'],
    ['MODERATOR', 'Moderator'],
    ['FINANCE_ADMIN', 'Finance Admin'],
  ])('displays accurate badge label for backend admin role %s', async (role, expectedLabel) => {
    const user = userEvent.setup()
    renderNavbar({
      user: { name: 'Ops User', email: 'ops@localserve.lk', role },
      accountMenuItems: [{ id: 'admin-dashboard', label: 'Admin Dashboard', to: '/admin' }],
      showBecomeProvider: false,
      onLogout: vi.fn(),
    })

    await user.click(screen.getByRole('button', { name: 'Account menu: Ops User' }))
    const menu = screen.getByRole('menu', { name: 'Account navigation' })
    expect(within(menu).getByText(expectedLabel)).toBeTruthy()
  })

  it('closes mobile drawer on backdrop click, locks/restores body scroll, and auto-closes on desktop resize (WP03-DEF-002)', async () => {
    const user = userEvent.setup()
    let changeHandler = null
    const originalMatchMedia = window.matchMedia
    window.matchMedia = vi.fn().mockImplementation((query) => ({
      matches: false,
      media: query,
      addEventListener: (_event, cb) => {
        changeHandler = cb
      },
      removeEventListener: vi.fn(),
    }))

    try {
      renderNavbar()

      await user.click(screen.getByRole('button', { name: 'Open navigation menu' }))
      expect(screen.getByTestId('public-navbar-mobile-backdrop')).toBeTruthy()
      expect(document.body.style.overflow).toBe('hidden')

      // Clicking dimmed backdrop closes drawer & restores body scroll
      await user.click(screen.getByTestId('public-navbar-mobile-backdrop'))
      expect(screen.queryByTestId('public-navbar-mobile-backdrop')).toBeNull()
      expect(document.body.style.overflow).toBe('')

      // Re-open drawer, then simulate desktop viewport transition (768px -> 1440px)
      await user.click(screen.getByRole('button', { name: 'Open navigation menu' }))
      expect(screen.getByTestId('public-navbar-mobile-backdrop')).toBeTruthy()

      act(() => {
        changeHandler?.({ matches: true })
      })

      expect(screen.queryByTestId('public-navbar-mobile-backdrop')).toBeNull()
      expect(document.body.style.overflow).toBe('')
    } finally {
      window.matchMedia = originalMatchMedia
    }
  })

  it('traps keyboard focus inside mobile drawer dialog, restores focus consistently via internal close control, backdrop, city select and Escape, and uses valid city listbox ARIA (WP03-DEF-010 / PR #112 F2)', async () => {
    const user = userEvent.setup()
    const onCityChange = vi.fn()
    renderNavbar({ onCityChange })

    // City dropdown renders role="option" directly on buttons and restores focus on Escape
    const cityTrigger = screen.getByRole('button', { name: /Selected city: Colombo/i })
    await user.click(cityTrigger)
    const options = screen.getAllByRole('option')
    expect(options.length).toBeGreaterThan(0)
    expect(options[0].tagName).toBe('BUTTON')

    await user.keyboard('{Escape}')
    expect(screen.queryByRole('listbox')).toBeNull()
    expect(document.activeElement).toBe(cityTrigger)

    // 1. Open mobile drawer -> verify modal dialog, internal close button & Tab/Shift+Tab trap
    const menuTrigger = screen.getByRole('button', { name: 'Open navigation menu' })
    await user.click(menuTrigger)

    const drawer = screen.getByRole('dialog', { name: 'Mobile navigation menu' })
    expect(drawer.getAttribute('aria-modal')).toBe('true')
    const internalCloseBtn = within(drawer).getByRole('button', {
      name: 'Close mobile navigation menu',
    })
    expect(internalCloseBtn).toBeTruthy()

    const focusables = drawer.querySelectorAll('a[href], button:not([disabled])')
    expect(focusables.length).toBeGreaterThan(1)
    const firstEl = focusables[0]
    const lastEl = focusables[focusables.length - 1]

    await waitFor(() => {
      expect(document.activeElement).toBe(firstEl)
    })

    await user.keyboard('{Shift>}{Tab}{/Shift}')
    expect(document.activeElement).toBe(lastEl)

    await user.keyboard('{Tab}')
    expect(document.activeElement).toBe(firstEl)

    // 2. Dismiss via internal close button inside the dialog -> restores focus to menuTrigger
    await user.click(internalCloseBtn)
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation menu' })).toBeNull()
    expect(document.activeElement).toBe(menuTrigger)

    // 3. Dismiss via dimmed backdrop click -> restores focus to menuTrigger
    await user.click(menuTrigger)
    expect(screen.getByRole('dialog', { name: 'Mobile navigation menu' })).toBeTruthy()
    await user.click(screen.getByTestId('public-navbar-mobile-backdrop'))
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation menu' })).toBeNull()
    expect(document.activeElement).toBe(menuTrigger)

    // 4. Dismiss via Escape key -> restores focus to menuTrigger
    await user.click(menuTrigger)
    expect(screen.getByRole('dialog', { name: 'Mobile navigation menu' })).toBeTruthy()
    await user.keyboard('{Escape}')
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation menu' })).toBeNull()
    expect(document.activeElement).toBe(menuTrigger)

    // 5. Selecting a Service City pill inside drawer (non-navigation dismiss) -> restores focus to menuTrigger
    await user.click(menuTrigger)
    const openDrawer = screen.getByRole('dialog', { name: 'Mobile navigation menu' })
    await user.click(within(openDrawer).getByRole('button', { name: 'Kandy' }))
    expect(onCityChange).toHaveBeenCalledWith('Kandy')
    expect(screen.queryByRole('dialog', { name: 'Mobile navigation menu' })).toBeNull()
    expect(document.activeElement).toBe(menuTrigger)
  })
})
