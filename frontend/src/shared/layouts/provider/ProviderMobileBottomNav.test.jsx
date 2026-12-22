// @vitest-environment jsdom

import {
  cleanup,
  render,
  screen,
  within,
} from '@testing-library/react'
import {
  MemoryRouter,
} from 'react-router-dom'
import {
  afterEach,
  describe,
  expect,
  it,
} from 'vitest'

import {
  ProviderMobileBottomNav,
} from './ProviderMobileBottomNav'
import { PROVIDER_BOTTOM_NAV_ITEMS } from './providerNavConfig'

afterEach(() => {
  cleanup()
})

function renderNavigation(
  messageCount = 0,
) {
  return render(
    <MemoryRouter
      initialEntries={['/provider/profile']}
    >
      <ProviderMobileBottomNav
        items={PROVIDER_BOTTOM_NAV_ITEMS}
        messageCount={messageCount}
      />
    </MemoryRouter>,
  )
}

describe(
  'ProviderMobileBottomNav',
  () => {
    it(
      'renders the provider mobile navigation items',
      () => {
        renderNavigation()

        expect(
          screen.queryByRole(
            'link',
            { name: 'Dashboard' },
          ),
        ).toBeNull()

        const links = screen.getAllByRole('link')
        expect(links.map((link) => link.getAttribute('href'))).toEqual([
          '/provider/listings',
          '/provider/bookings',
          '/provider/messages',
          '/provider/profile',
        ])

        expect(
          screen.getByRole(
            'link',
            { name: 'Listings' },
          ),
        ).toBeTruthy()

        expect(
          screen.getByRole(
            'link',
            { name: 'Bookings' },
          ),
        ).toBeTruthy()

        expect(
          screen.getByRole(
            'link',
            { name: 'Messages' },
          ),
        ).toBeTruthy()

        const account = screen.getByRole(
          'link',
          { name: 'Account' },
        )
        expect(account.getAttribute('aria-current')).toBe('page')
      },
    )

    it(
      'does not display a message badge when the count is zero',
      () => {
        renderNavigation(0)

        const messages =
          screen.getByRole(
            'link',
            { name: 'Messages' },
          )

        expect(
          within(messages)
            .queryByText('0'),
        ).toBeNull()
      },
    )

    it(
      'displays the supplied unread message count',
      () => {
        renderNavigation(4)

        const messages =
          screen.getByRole(
            'link',
            { name: 'Messages' },
          )

        expect(
          within(messages)
            .getByText('4'),
        ).toBeTruthy()
      },
    )

    it(
      'caps large unread counts at 99+',
      () => {
        renderNavigation(120)

        const messages =
          screen.getByRole(
            'link',
            { name: 'Messages' },
          )

        expect(
          within(messages)
            .getByText('99+'),
        ).toBeTruthy()
      },
    )
  },
)