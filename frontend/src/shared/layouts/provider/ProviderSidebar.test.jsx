// @vitest-environment jsdom

import { createRef } from 'react'
import {
  cleanup,
  render,
} from '@testing-library/react'
import {
  MemoryRouter,
} from 'react-router-dom'
import {
  afterEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'

import {
  ProviderSidebar,
} from './ProviderSidebar'
import { PROVIDER_NAV_SECTIONS } from './providerNavConfig'

const user = {
  name: 'Nimal Perera',
  email: 'nimal@example.com',
}

function renderSidebar({
  mobile = false,
  open = false,
  collapsed = false,
} = {}) {
  return render(
    <MemoryRouter
      initialEntries={['/provider/profile']}
    >
      <ProviderSidebar
        id="provider-sidebar"
        mobile={mobile}
        open={open}
        collapsed={collapsed}
        user={user}
        sections={PROVIDER_NAV_SECTIONS}
        drawerRef={createRef()}
        onNavigate={vi.fn()}
        onLogout={vi.fn()}
      />
    </MemoryRouter>,
  )
}

afterEach(() => {
  cleanup()
})

describe('ProviderSidebar', () => {
  it('renders the real navigation without the unsupported Dashboard link', () => {
    const { container } = renderSidebar()

    const links = [...container.querySelectorAll('nav a')]
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/provider/profile',
      '/provider/verification',
      '/provider/listings',
      '/provider/bookings',
      '/provider/disputes',
      '/provider/availability',
      '/provider/messages',
      '/provider/earnings',
      '/provider/reviews',
    ])
    expect(links.some((link) => link.textContent.trim() === 'Dashboard')).toBe(false)
    expect(links[0].getAttribute('aria-current')).toBe('page')
  })

  it(
    'removes collapsed desktop navigation from the tab order',
    () => {
      const { container } =
        renderSidebar({
          mobile: false,
          collapsed: true,
        })

      const sidebar =
        container.querySelector(
          'aside',
        )

      const profile =
        container.querySelector(
          'a[href="/provider/profile"]',
        )

      const logout =
        container.querySelector(
          'button',
        )

      expect(
        sidebar.hasAttribute(
          'inert',
        ),
      ).toBe(true)

      expect(
        sidebar.getAttribute(
          'aria-hidden',
        ),
      ).toBe('true')

      expect(
        profile.tabIndex,
      ).toBe(-1)

      expect(
        logout.tabIndex,
      ).toBe(-1)
    },
  )

  it(
    'restores desktop navigation accessibility after expansion',
    () => {
      const { container } =
        renderSidebar({
          mobile: false,
          collapsed: false,
        })

      const sidebar =
        container.querySelector(
          'aside',
        )

      const profile =
        container.querySelector(
          'a[href="/provider/profile"]',
        )

      const logout =
        container.querySelector(
          'button',
        )

      expect(
        sidebar.hasAttribute(
          'inert',
        ),
      ).toBe(false)

      expect(
        profile.tabIndex,
      ).toBe(0)

      expect(
        logout.tabIndex,
      ).toBe(0)
    },
  )

  it(
    'exposes an opened mobile drawer as an interactive modal dialog',
    () => {
      const { container } =
        renderSidebar({
          mobile: true,
          open: true,
        })

      const sidebar =
        container.querySelector(
          'aside',
        )

      expect(
        sidebar.getAttribute(
          'role',
        ),
      ).toBe('dialog')

      expect(
        sidebar.getAttribute(
          'aria-modal',
        ),
      ).toBe('true')

      expect(
        sidebar.hasAttribute(
          'inert',
        ),
      ).toBe(false)
    },
  )
})