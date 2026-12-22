// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'

const auth = vi.hoisted(() => ({ current: null }))

vi.mock('../../auth/hooks/useAuth', () => ({
  useAuth: () => auth.current,
  default: () => auth.current,
}))

import CustomerShell from '../components/CustomerShell'
import { completionRoutes } from '../routes/completionRoutes'

// Screen tests on slower PCs need more than the 5 s default.
vi.setConfig({ testTimeout: 20000 })

afterEach(() => cleanup())

beforeEach(() => {
  auth.current = {
    user: { id: 'u-1', name: 'Nimal Perera', email: 'nimal@example.com', role: 'CUSTOMER' },
    isAuthenticated: true,
    logout: vi.fn().mockResolvedValue(undefined),
  }
})

function renderAt(path, routes) {
  const router = createMemoryRouter(
    [...routes, { path: '/login', element: <p>Login page</p> }],
    { initialEntries: [path] },
  )
  render(<RouterProvider router={router} />)
  return router
}

describe('CustomerShell (Customer Common Layout for WP08 pages)', () => {
  it('renders the page inside the customer layout with the account sidebar and the signed-in user', () => {
    renderAt('/page', [{ path: '/page', element: <CustomerShell><p>Page content</p></CustomerShell> }])

    expect(screen.getByText('Page content')).toBeTruthy()
    const main = screen.getByRole('main')
    expect(within(main).getByText('Page content')).toBeTruthy()
    expect(screen.getAllByRole('link', { name: /My Reviews/i }).length).toBeGreaterThan(0)
    expect(screen.getAllByText('Nimal Perera').length).toBeGreaterThan(0)
  })

  it('shows the customer completion preview inside the customer layout', async () => {
    renderAt('/dev/customer/completion-preview', completionRoutes)

    expect(await screen.findByRole('heading', { name: 'Booking details (preview)' })).toBeTruthy()
    expect(screen.getAllByRole('link', { name: /My Bookings/i }).length).toBeGreaterThan(0)
    // Customer view only: no Provider/Customer switch
    expect(screen.queryByRole('group', { name: 'View' })).toBeNull()
    expect(screen.getByRole('group', { name: 'Preview state' })).toBeTruthy()
  })

  it('logs out and goes to the login page', async () => {
    const user = userEvent.setup()
    renderAt('/page', [{ path: '/page', element: <CustomerShell><p>Page content</p></CustomerShell> }])

    await user.click(screen.getAllByRole('button', { name: /log ?out/i })[0])

    expect(auth.current.logout).toHaveBeenCalledTimes(1)
    expect(await screen.findByText('Login page')).toBeTruthy()
  })
})
