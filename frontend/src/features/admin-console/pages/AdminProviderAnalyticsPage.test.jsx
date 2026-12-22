// @vitest-environment jsdom

import { fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import AdminProviderAnalyticsPage from '../pages/AdminProviderAnalyticsPage'
import { exportProviderAnalyticsCsv, getProviderAnalytics } from '../services/adminConsoleApi'
import { mockProviderAnalyticsData, renderAdminConsolePage } from '../testing/renderAdminConsole'

vi.mock('../services/adminConsoleApi', () => ({
  getProviderAnalytics: vi.fn(),
  exportProviderAnalyticsCsv: vi.fn(),
  isRequestCancelled: () => false,
}))

beforeEach(() => {
  getProviderAnalytics.mockReset().mockResolvedValue(mockProviderAnalyticsData())
  exportProviderAnalyticsCsv.mockReset().mockResolvedValue({ data: 'col1,col2\nval1,val2' })
})

afterEach(() => vi.restoreAllMocks())

describe('AdminProviderAnalyticsPage', () => {
  it('renders stat cards showing unavailable placeholders for external WPs', async () => {
    renderAdminConsolePage(AdminProviderAnalyticsPage)

    expect(await screen.findByRole('heading', { name: /Provider analytics/ })).toBeTruthy()

    // 4 Stat Cards are unavailable -> placeholders render
    const placeholders = await screen.findAllByTestId('unavailable-placeholder')
    expect(placeholders.length).toBeGreaterThanOrEqual(4)

    // Check specific dependency tags
    expect(screen.getAllByText('WP05').length).toBeGreaterThan(0)
    expect(screen.getAllByText('WP08').length).toBeGreaterThan(0)
  })

  it('renders provider directory table with real dispute metrics from own module', async () => {
    renderAdminConsolePage(AdminProviderAnalyticsPage)

    // CoolAir Experts row
    expect(await screen.findByText('CoolAir Experts')).toBeTruthy()
    expect(screen.getByText('QuickPipe Plumbers')).toBeTruthy()

    // Real dispute metrics from our DisputeRepository
    expect(screen.getByText(/1 dispute/)).toBeTruthy()
    expect(screen.getByText(/2 disputes/)).toBeTruthy()
  })

  it('filters directory by category dropdown', async () => {
    renderAdminConsolePage(AdminProviderAnalyticsPage)

    const select = await screen.findByLabelText(/Filter by category/)
    fireEvent.change(select, { target: { value: 'Plumbing' } })

    expect(getProviderAnalytics).toHaveBeenCalledWith(
      expect.objectContaining({ category: 'Plumbing' }),
      expect.any(AbortSignal),
    )
  })

  it('triggers CSV export call on Export Report click', async () => {
    renderAdminConsolePage(AdminProviderAnalyticsPage)

    const exportBtn = await screen.findByRole('button', { name: /Export Report/ })
    fireEvent.click(exportBtn)

    expect(exportProviderAnalyticsCsv).toHaveBeenCalled()
  })

  it('defaults to 30d without date range or completion period dropdowns', async () => {
    renderAdminConsolePage(AdminProviderAnalyticsPage)

    expect(await screen.findByRole('heading', { name: /Provider analytics/ })).toBeTruthy()
    expect(screen.queryByLabelText('Date range')).toBeNull()
    expect(screen.queryByLabelText('Completion rate period')).toBeNull()
    expect(getProviderAnalytics).toHaveBeenCalledWith(
      expect.objectContaining({ range: '30d' }),
      expect.any(AbortSignal),
    )
  })
})
