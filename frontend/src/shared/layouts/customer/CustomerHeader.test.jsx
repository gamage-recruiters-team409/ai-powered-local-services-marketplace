// @vitest-environment jsdom

import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { afterEach, describe, expect, it, vi } from 'vitest'

import { CustomerHeader } from './CustomerHeader'
import { CUSTOMER_BRAND } from './customerBrand'
import { CUSTOMER_HEADER_LINKS, CUSTOMER_PROFILE_MENU_ITEMS } from './customerNavConfig'

const user = { name: 'Nimal Perera', email: 'nimal@example.com' }

afterEach(() => {
  cleanup()
})

function renderHeader(props = {}) {
  return render(
    <MemoryRouter initialEntries={['/']}>
      <CustomerHeader
        brand={CUSTOMER_BRAND}
        user={user}
        links={CUSTOMER_HEADER_LINKS}
        profileMenuItems={CUSTOMER_PROFILE_MENU_ITEMS}
        onLogout={vi.fn()}
        {...props}
      />
    </MemoryRouter>,
  )
}

describe('CustomerHeader profile menu', () => {
  it('shows the short name and initials on the profile button', () => {
    renderHeader()

    const button = screen.getByRole('button', { name: 'Account menu for Nimal Perera' })
    expect(within(button).getByText('Nimal P.')).toBeTruthy()
    expect(within(button).getByText('NP')).toBeTruthy()
    expect(button.getAttribute('aria-expanded')).toBe('false')
  })

  it('opens the menu with identity, config items and Log out', () => {
    renderHeader()

    fireEvent.click(screen.getByRole('button', { name: 'Account menu for Nimal Perera' }))

    const menu = screen.getByRole('menu', { name: 'Customer account' })
    expect(within(menu).getByText('nimal@example.com')).toBeTruthy()

    const items = within(menu).getAllByRole('menuitem').map((item) => item.textContent)
    expect(items).toEqual(['My Bookings', 'Settings', 'Log out'])
  })

  it('calls onLogout and closes the menu', () => {
    const onLogout = vi.fn()
    renderHeader({ onLogout })

    fireEvent.click(screen.getByRole('button', { name: 'Account menu for Nimal Perera' }))
    fireEvent.click(screen.getByRole('menuitem', { name: 'Log out' }))

    expect(onLogout).toHaveBeenCalledTimes(1)
    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('closes on Escape and returns focus to the profile button', () => {
    renderHeader()

    const button = screen.getByRole('button', { name: 'Account menu for Nimal Perera' })
    fireEvent.click(button)
    fireEvent.keyDown(document, { key: 'Escape' })

    expect(screen.queryByRole('menu')).toBeNull()
    expect(document.activeElement).toBe(button)
  })

  it('closes when clicking outside', () => {
    renderHeader()

    fireEvent.click(screen.getByRole('button', { name: 'Account menu for Nimal Perera' }))
    fireEvent.pointerDown(document.body)

    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('moves focus between menu items with the arrow keys', () => {
    renderHeader()

    fireEvent.click(screen.getByRole('button', { name: 'Account menu for Nimal Perera' }))
    const menu = screen.getByRole('menu')
    const items = within(menu).getAllByRole('menuitem')

    expect(document.activeElement).toBe(items[0])
    fireEvent.keyDown(menu, { key: 'ArrowDown' })
    expect(document.activeElement).toBe(items[1])
    fireEvent.keyDown(menu, { key: 'ArrowUp' })
    fireEvent.keyDown(menu, { key: 'ArrowUp' })
    expect(document.activeElement).toBe(items[items.length - 1])
  })

  it('closes when keyboard focus moves outside the menu', () => {
    render(
      <MemoryRouter initialEntries={['/']}>
        <CustomerHeader
          brand={CUSTOMER_BRAND}
          user={user}
          links={CUSTOMER_HEADER_LINKS}
          profileMenuItems={CUSTOMER_PROFILE_MENU_ITEMS}
          onLogout={vi.fn()}
        />
        <button type="button">Outside</button>
      </MemoryRouter>,
    )

    fireEvent.click(screen.getByRole('button', { name: 'Account menu for Nimal Perera' }))
    const menu = screen.getByRole('menu')
    const lastItem = within(menu).getAllByRole('menuitem').at(-1)

    fireEvent.blur(lastItem, { relatedTarget: screen.getByRole('button', { name: 'Outside' }) })

    expect(screen.queryByRole('menu')).toBeNull()
  })

  it('stays open while focus moves between its own items', () => {
    renderHeader()

    fireEvent.click(screen.getByRole('button', { name: 'Account menu for Nimal Perera' }))
    const items = within(screen.getByRole('menu')).getAllByRole('menuitem')

    fireEvent.blur(items[0], { relatedTarget: items[1] })

    expect(screen.getByRole('menu')).toBeTruthy()
  })

  it('renders avatar image on profile button and inside menu when avatarUrl is provided', () => {
    const userWithAvatar = { ...user, avatarUrl: 'https://cdn.example.com/nimal.jpg' }
    const { container } = renderHeader({ user: userWithAvatar })

    const button = screen.getByRole('button', { name: 'Account menu for Nimal Perera' })
    const buttonImg = button.querySelector('img')
    expect(buttonImg).toBeTruthy()
    expect(buttonImg.getAttribute('src')).toBe('https://cdn.example.com/nimal.jpg')

    fireEvent.click(button)
    const menu = screen.getByRole('menu', { name: 'Customer account' })
    const menuImg = menu.querySelector('img')
    expect(menuImg).toBeTruthy()
    expect(menuImg.getAttribute('src')).toBe('https://cdn.example.com/nimal.jpg')

    const allImgs = container.querySelectorAll('img')
    expect(allImgs.length).toBe(3)
    expect(allImgs[0].getAttribute('src')).toBe('/logo.png')
    expect(allImgs[1].getAttribute('src')).toBe('https://cdn.example.com/nimal.jpg')
    expect(allImgs[2].getAttribute('src')).toBe('https://cdn.example.com/nimal.jpg')
  })

  it('falls back to initials when avatar image fails to load', () => {
    const userWithAvatar = { ...user, avatarUrl: 'https://broken.example.com/nimal.jpg' }
    renderHeader({ user: userWithAvatar })

    const button = screen.getByRole('button', { name: 'Account menu for Nimal Perera' })
    const buttonImg = button.querySelector('img')
    expect(buttonImg).toBeTruthy()
    fireEvent.error(buttonImg)

    expect(within(button).getByText('NP')).toBeTruthy()
    expect(button.querySelector('img')).toBeNull()
  })
})
