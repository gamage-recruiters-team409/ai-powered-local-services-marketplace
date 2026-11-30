// @vitest-environment jsdom

import { fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import AdminDashboardPage from '../pages/AdminDashboardPage'
import { getAdminDashboard } from '../services/adminConsoleApi'
import { mockAdminDashboardData, renderAdminConsolePage } from '../testing/renderAdminConsole'

vi.mock('../services/adminConsoleApi', () => ({
  getAdminDashboard: vi.fn(),
  isRequestCancelled: () => false,
}))

beforeEach(() => {
  getAdminDashboard.mockReset().mockResolvedValue(mockAdminDashboardData())
})

afterEach(() => vi.restoreAllMocks())

describe('AdminDashboardPage', () => {
  it('renders dashboard with active nav header and real metric values', async () => {
    renderAdminConsolePage(AdminDashboardPage)

    // Heading
    expect(await screen.findByRole('heading', { name: /Dashboard/ })).toBeTruthy()

    // Real values: 18 open disputes, 3 appeals waiting, 7 overdue bookings
    expect(await screen.findByText('18')).toBeTruthy()
    expect(screen.getAllByText('3').length).toBeGreaterThanOrEqual(1)
    expect(screen.getAllByText('7').length).toBeGreaterThanOrEqual(1)

    // Unavailable reported content shows placeholder
    expect(screen.getByText(/Not available yet/)).toBeTruthy()
  })

  it('renders line chart with velocity points and donut chart with reason counts', async () => {
    renderAdminConsolePage(AdminDashboardPage)

    // Velocity Line Chart
    expect(await screen.findByText(/Disputes raised vs resolved/)).toBeTruthy()
    expect(screen.getByText(/\+14% resolution velocity/)).toBeTruthy()
    expect(screen.getByText(/18.4 hrs/)).toBeTruthy()

    // Disputes by reason Donut Chart
    expect(screen.getByText(/Disputes by reason/)).toBeTruthy()
    expect(screen.getByText('142')).toBeTruthy() // totalCases
    expect(screen.getAllByText('No-show').length).toBeGreaterThanOrEqual(1)
    expect(screen.getAllByText('Poor quality').length).toBeGreaterThanOrEqual(1)
  })

  it('renders recent disputes table and needs attention queue links with registered routes', async () => {
    renderAdminConsolePage(AdminDashboardPage)

    // Recent disputes table - F8: navigates to registered detail route
    const disputeLink = await screen.findByText('#DSP-1042')
    expect(disputeLink).toBeTruthy()
    expect(disputeLink.closest('a')?.getAttribute('href')).toBe('/admin/disputes/dsp-1042')
    expect(screen.getByText('Sarah Jenkins')).toBeTruthy()
    expect(screen.getByText('CleanPro Ltd')).toBeTruthy()

    // Needs attention queue - F8: routes aligned with registered operational routes
    expect(screen.getByText('Needs attention')).toBeTruthy()
    const overdueLink = screen.getByRole('link', { name: /Overdue bookings/ })
    expect(overdueLink.getAttribute('href')).toBe('/admin/overdue-bookings')

    const lateLink = screen.getByRole('link', { name: /Late cases/ })
    expect(lateLink.getAttribute('href')).toBe('/admin/late-cases')

    const repeatLink = screen.getByRole('link', { name: /Repeat cancellations/ })
    expect(repeatLink.getAttribute('href')).toBe('/admin/repeat-cancellations')

    expect(screen.getByText('Automated Dispatch')).toBeTruthy()
  })

  it('refetches when range filter changes without manual page reload', async () => {
    renderAdminConsolePage(AdminDashboardPage)

    const select = await screen.findByLabelText(/Filter range/)
    fireEvent.change(select, { target: { value: '7d' } })

    expect(getAdminDashboard).toHaveBeenCalledWith('7d', expect.any(AbortSignal))
  })

  it('renders gracefully in read-only mode for SUPER_ADMIN', async () => {
    renderAdminConsolePage(AdminDashboardPage, { canEdit: false, area: 'SUPER_ADMIN' })
    expect(await screen.findByRole('heading', { name: /Dashboard/ })).toBeTruthy()
    expect(screen.getByText('18')).toBeTruthy()
  })
})
