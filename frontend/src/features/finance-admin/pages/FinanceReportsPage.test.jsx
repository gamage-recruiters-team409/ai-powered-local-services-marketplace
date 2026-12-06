// @vitest-environment jsdom

import { screen, waitFor, fireEvent } from '@testing-library/react'
import { describe, expect, it, vi, beforeEach } from 'vitest'
import FinanceReportsPage from './FinanceReportsPage'
import { renderFinancePage } from '../testing/renderFinanceAdmin'
import * as financeApi from '../services/financeApi'

vi.mock('../services/financeApi')

describe('FinanceReportsPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders report cards and loads default transaction report with unavailable placeholder', async () => {
    financeApi.getFinanceReport.mockResolvedValueOnce({
      reportType: 'transaction',
      available: false,
      source: 'WP07 Payment Gateway Reporting',
      headerMetrics: {},
      rows: [],
      totalRows: 0,
    })

    renderFinancePage(FinanceReportsPage)

    expect(await screen.findByRole('heading', { name: /^Reports/ })).toBeTruthy()
    expect(screen.getByText('Report Source Unavailable')).toBeTruthy()
    expect(screen.getByText(/Connects once finance data is available/)).toBeTruthy()
  })

  it('renders payout report with real rows and headers', async () => {
    financeApi.getFinanceReport.mockResolvedValueOnce({
      reportType: 'payout',
      available: true,
      source: 'WP07 AdminPayoutQueryService',
      headerMetrics: {
        grossGmv: { available: false },
        commission: { available: false },
        refundRate: { available: false },
      },
      rows: [
        {
          id: 'pay-001',
          providerId: 'prov-1',
          amount: '15000.00',
          currency: 'LKR',
          status: 'PENDING',
        },
      ],
      totalRows: 1,
    })

    renderFinancePage(FinanceReportsPage, { path: '/?type=payout' })

    expect(await screen.findByText('pay-001')).toBeTruthy()
    expect(screen.getByText('prov-1')).toBeTruthy()
    expect(screen.getByText('15000.00')).toBeTruthy()
  })

  it('switches report type and updates URL search params', async () => {
    financeApi.getFinanceReport.mockResolvedValue({
      reportType: 'payout',
      available: false,
      source: 'test',
      rows: [],
    })

    const router = renderFinancePage(FinanceReportsPage)

    await screen.findByRole('heading', { name: /^Reports/ })

    const payoutCard = screen.getByText('Disbursements')
    fireEvent.click(payoutCard)

    await waitFor(() => {
      expect(router.state.location.search).toContain('type=payout')
    })
  })

  it('renders only From Date and To Date filters without Service Category', async () => {
    financeApi.getFinanceReport.mockResolvedValue({
      reportType: 'payout',
      available: false,
      source: 'test',
      rows: [],
    })

    renderFinancePage(FinanceReportsPage, { path: '/?type=payout' })

    expect(await screen.findByText('From Date')).toBeTruthy()
    expect(screen.getByText('To Date')).toBeTruthy()
    expect(screen.queryByText(/^Service Category/i)).toBeNull()
    expect(screen.queryByRole('combobox')).toBeNull()
  })
})
