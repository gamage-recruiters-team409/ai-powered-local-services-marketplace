// @vitest-environment jsdom

import { screen, waitFor, fireEvent } from '@testing-library/react'
import { describe, expect, it, vi, beforeEach } from 'vitest'
import FinancialDashboardPage from './FinancialDashboardPage'
import { renderFinancePage } from '../testing/renderFinanceAdmin'
import * as financeApi from '../services/financeApi'

vi.mock('../services/financeApi')

describe('FinancialDashboardPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders placeholders for unavailable metrics without fake numbers', async () => {
    financeApi.getFinanceDashboard.mockResolvedValueOnce({
      paymentsToday: { available: false, source: 'WP07' },
      commissionEarnedMonth: { available: false, source: 'WP07' },
      pendingRefunds: { available: false, source: 'WP07' },
      pendingPayouts: {
        available: true,
        value: { pendingCount: 14, processingCount: 2 },
      },
      paymentsPerDay: { available: false, source: 'WP07' },
      paymentStatusDistribution: { available: false, source: 'WP07' },
      recentTransactions: { available: false, source: 'WP07' },
    })

    renderFinancePage(FinancialDashboardPage)

    expect(await screen.findByRole('heading', { name: /Financial Command Center/ })).toBeTruthy()
    expect(screen.getAllByText('Connects once finance data is available').length).toBeGreaterThanOrEqual(4)
    expect(screen.getByText('14')).toBeTruthy()
    expect(screen.getByText('2 processing')).toBeTruthy()
  })

  it('renders bar chart and donut chart when data is available', async () => {
    financeApi.getFinanceDashboard.mockResolvedValueOnce({
      paymentsToday: { available: true, value: 482000 },
      commissionEarnedMonth: { available: true, value: 1240000 },
      pendingRefunds: { available: true, value: 6 },
      pendingPayouts: { available: true, value: { pendingCount: 14 } },
      paymentsPerDay: {
        available: true,
        value: [
          { date: '2026-11-20', volume: 150000 },
          { date: '2026-11-21', volume: 200000 },
        ],
      },
      paymentStatusDistribution: {
        available: true,
        value: { PAID: 100, PENDING: 20, REFUNDED: 5, FAILED: 2 },
      },
      recentTransactions: {
        available: true,
        value: [
          {
            transactionId: 'TXN-9021',
            bookingRef: 'BK-4102',
            customerDisplay: 'Samantha Fernando',
            amount: 45000,
            status: 'Paid',
            date: 'Today, 11:42 AM',
          },
        ],
      },
    })

    renderFinancePage(FinancialDashboardPage)

    expect(await screen.findByText('TXN-9021')).toBeTruthy()
    expect(screen.getByText('BK-4102')).toBeTruthy()
    expect(screen.getByText('Samantha Fernando')).toBeTruthy()
    expect(screen.getByText('127')).toBeTruthy() // Total Txns in donut
  })

  it('updates URL search params when toggling time window', async () => {
    financeApi.getFinanceDashboard.mockResolvedValue({
      paymentsToday: { available: false },
      commissionEarnedMonth: { available: false },
      pendingRefunds: { available: false },
      pendingPayouts: { available: false },
      paymentsPerDay: { available: false },
      paymentStatusDistribution: { available: false },
      recentTransactions: { available: false },
    })

    const router = renderFinancePage(FinancialDashboardPage)

    await screen.findByRole('heading', { name: /Financial Command Center/ })

    const thirtyBtn = screen.getByText('30 Days')
    fireEvent.click(thirtyBtn)

    await waitFor(() => {
      expect(router.state.location.search).toContain('window=30')
    })
  })

  it('supports SUPER_ADMIN read-only access', async () => {
    financeApi.getFinanceDashboard.mockResolvedValueOnce({
      paymentsToday: { available: false },
      commissionEarnedMonth: { available: false },
      pendingRefunds: { available: false },
      pendingPayouts: { available: false },
      paymentsPerDay: { available: false },
      paymentStatusDistribution: { available: false },
      recentTransactions: { available: false },
    })

    renderFinancePage(FinancialDashboardPage, { canEdit: false, area: 'SUPER_ADMIN' })
    expect(await screen.findByRole('heading', { name: /Financial Command Center/ })).toBeTruthy()
  })
})
