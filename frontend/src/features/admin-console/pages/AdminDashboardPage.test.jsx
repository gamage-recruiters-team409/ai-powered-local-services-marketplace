// @vitest-environment jsdom

import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { ToastProvider } from '../../../shared/components/feedback'
import { AreaAccessContext } from '../../disputes-admin/access/accessContexts'
import { ADMIN_AREAS, ADMIN_BASE_PATH, ADMIN_ROLES } from '../../disputes-admin/config/adminAreas'
import { getAreaEntries } from '../../disputes-admin/config/navModel'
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
    expect(disputeLink.closest('a')?.getAttribute('href')).toBe('/admin/admin/disputes/dsp-1042')
    expect(screen.getByText('Sarah Jenkins')).toBeTruthy()
    expect(screen.getByText('CleanPro Ltd')).toBeTruthy()

    // Needs attention queue - F8: routes aligned with registered operational routes
    expect(screen.getByText('Needs attention')).toBeTruthy()
    const overdueLink = screen.getByRole('link', { name: /Overdue bookings/ })
    expect(overdueLink.getAttribute('href')).toBe('/admin/admin/overdue-bookings')

    const lateLink = screen.getByRole('link', { name: /Late cases/ })
    expect(lateLink.getAttribute('href')).toBe('/admin/admin/late-cases')

    const repeatLink = screen.getByRole('link', { name: /Repeat cancellations/ })
    expect(repeatLink.getAttribute('href')).toBe('/admin/admin/repeat-cancellations')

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

  it('F8: navigates via actual ADMIN_NAV_ENTRIES router for operational shortcuts and recent disputes', async () => {
    const adminEntries = getAreaEntries(ADMIN_ROLES.ADMIN)
    const buildRouter = (canEdit = true, area = ADMIN_ROLES.ADMIN) => {
      const access = { area, mode: canEdit ? 'edit' : 'view', canEdit, isViewOnly: !canEdit }
      return createMemoryRouter(
        [
          {
            path: ADMIN_BASE_PATH,
            children: [
              {
                path: ADMIN_AREAS[ADMIN_ROLES.ADMIN].slug,
                children: adminEntries.map((entry) =>
                  entry.path === ''
                    ? {
                        index: true,
                        element: (
                          <AreaAccessContext.Provider value={access}>
                            <ToastProvider>
                              <AdminDashboardPage />
                            </ToastProvider>
                          </AreaAccessContext.Provider>
                        ),
                      }
                    : {
                        path: entry.nested ? `${entry.path}/*` : entry.path,
                        element: <div data-testid={`route-${entry.id}`}>{entry.label}</div>,
                      },
                ),
              },
            ],
          },
        ],
        { initialEntries: [`${ADMIN_BASE_PATH}/${ADMIN_AREAS[ADMIN_ROLES.ADMIN].slug}`] },
      )
    }

    // 1. Overdue bookings shortcut
    const r1 = buildRouter(true, ADMIN_ROLES.ADMIN)
    const u1 = render(<RouterProvider router={r1} />)
    fireEvent.click(await screen.findByRole('link', { name: /Overdue bookings/ }))
    await waitFor(() => expect(r1.state.location.pathname).toBe('/admin/admin/overdue-bookings'))
    expect(await screen.findByTestId('route-admin.overdue-bookings')).toBeTruthy()
    u1.unmount()

    // 2. Late cases shortcut
    const r2 = buildRouter(true, ADMIN_ROLES.ADMIN)
    const u2 = render(<RouterProvider router={r2} />)
    fireEvent.click(await screen.findByRole('link', { name: /Late cases/ }))
    await waitFor(() => expect(r2.state.location.pathname).toBe('/admin/admin/late-cases'))
    expect(await screen.findByTestId('route-admin.late-cases')).toBeTruthy()
    u2.unmount()

    // 3. Repeat cancellations shortcut
    const r3 = buildRouter(true, ADMIN_ROLES.ADMIN)
    const u3 = render(<RouterProvider router={r3} />)
    fireEvent.click(await screen.findByRole('link', { name: /Repeat cancellations/ }))
    await waitFor(() => expect(r3.state.location.pathname).toBe('/admin/admin/repeat-cancellations'))
    expect(await screen.findByTestId('route-admin.repeat-cancellations')).toBeTruthy()
    u3.unmount()

    // 4. Recent dispute navigation & SUPER_ADMIN read-only navigation
    const r4 = buildRouter(false, ADMIN_ROLES.SUPER_ADMIN)
    const u4 = render(<RouterProvider router={r4} />)
    fireEvent.click(await screen.findByText('#DSP-1042'))
    await waitFor(() => expect(r4.state.location.pathname).toBe('/admin/admin/disputes/dsp-1042'))
    expect(await screen.findByTestId('route-admin.disputes')).toBeTruthy()
    u4.unmount()
  })
})
