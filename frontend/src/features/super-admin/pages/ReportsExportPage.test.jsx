// @vitest-environment jsdom

import { fireEvent, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ReportsExportPage from './ReportsExportPage'
import { getReport, exportReportCsv } from '../services/superAdminService'
import { bookingReport, disputeReport, renderSuperAdminPage } from '../testing/renderSuperAdmin'

vi.mock('../services/superAdminService', () => ({
  getReport: vi.fn(),
  exportReportCsv: vi.fn(),
  isRequestCancelled: () => false,
}))

vi.mock('../../support-operations/utils/download', () => ({
  downloadBlob: vi.fn(),
}))

beforeEach(() => {
  getReport.mockReset().mockResolvedValue(bookingReport())
  exportReportCsv.mockReset().mockResolvedValue({ blob: new Blob(['test']), filename: 'test.csv' })
})

afterEach(() => vi.restoreAllMocks())

describe('Reports & Export', () => {
  it('renders report page with bookings data table by default', async () => {
    renderSuperAdminPage(ReportsExportPage)
    expect(await screen.findByRole('heading', { name: /Reports/ })).toBeTruthy()
    await waitFor(() => {
      expect(screen.getByText('2026-03-28')).toBeTruthy()
    })
  })

  it('renders column headers for disputes report when selected', async () => {
    getReport.mockResolvedValue(disputeReport())
    renderSuperAdminPage(ReportsExportPage, { path: '/?type=disputes' })
    await screen.findByText('2026-11-20')
    expect(screen.getByText('Opened')).toBeTruthy()
    expect(screen.getByText('Resolved')).toBeTruthy()
    expect(screen.getByText('Full Refund')).toBeTruthy()
  })

  it('shows unavailable placeholder when bookings report is unsourced', async () => {
    getReport.mockResolvedValue({
      available: false,
      type: 'bookings',
      reason: 'Not available yet — needs WP05 booking module',
    })
    renderSuperAdminPage(ReportsExportPage, { path: '/?type=bookings' })
    expect(await screen.findByText(/Not available yet — needs WP05 booking module/)).toBeTruthy()
  })

  it('renders a bar chart (not line or area chart) for daily trend', async () => {
    renderSuperAdminPage(ReportsExportPage)
    await screen.findByText('2026-03-28')
    expect(screen.getByRole('img', { name: /Daily trend bar chart/i })).toBeTruthy()
    expect(document.querySelector('svg polyline, svg path[fill^="url"]')).toBeNull()
  })

  it('re-fetches on report type change without a refresh click', async () => {
    renderSuperAdminPage(ReportsExportPage)
    await screen.findByText('2026-03-28')

    const select = screen.getByLabelText('Report')
    fireEvent.change(select, { target: { value: 'disputes' } })

    await waitFor(() => {
      expect(getReport).toHaveBeenCalledWith(
        'disputes',
        expect.anything(),
        expect.anything(),
      )
    })
  })

  it('shows totals row when present', async () => {
    renderSuperAdminPage(ReportsExportPage)
    await screen.findByText('2026-03-28')
    expect(screen.getByText('Totals:')).toBeTruthy()
  })

  it('handles report load error', async () => {
    getReport.mockRejectedValue(new Error('Server error'))
    renderSuperAdminPage(ReportsExportPage)
    expect(await screen.findByText(/could not be loaded/i)).toBeTruthy()
  })

  it('renders report type selector with 4 options (Bookings, Disputes, Transactions, Payouts)', async () => {
    renderSuperAdminPage(ReportsExportPage)
    await screen.findByText('2026-03-28')
    const select = screen.getByLabelText('Report')
    expect(select).toBeTruthy()
    const options = Array.from(select.querySelectorAll('option')).map((o) => o.textContent)
    expect(options).toEqual(['Bookings', 'Disputes', 'Transactions', 'Payouts'])
  })

  it('renders transactions report columns and totals when selected', async () => {
    getReport.mockResolvedValue({
      available: true,
      type: 'transactions',
      rows: [
        { date: '2026-12-05', transactions: 4, paid: 3, refunded: 1, grossAmount: 25000, commission: 3750, refundedAmount: 5000 },
      ],
      totals: { totalTransactions: 4, totalPaid: 3, totalRefunded: 1, totalGrossAmount: 25000, totalCommission: 3750, totalRefundedAmount: 5000 },
      totalElements: 1,
      totalPages: 1,
      page: 0,
      size: 20,
    })
    renderSuperAdminPage(ReportsExportPage, { path: '/?type=transactions' })
    await screen.findByText('2026-12-05')
    expect(screen.getByText('Transactions per day')).toBeTruthy()
    expect(screen.getByText('Gross Volume')).toBeTruthy()
    expect(screen.getAllByText('LKR 25,000').length).toBeGreaterThanOrEqual(1)
  })

  it('renders payouts report columns and totals when selected', async () => {
    getReport.mockResolvedValue({
      available: true,
      type: 'payouts',
      rows: [
        { date: '2026-12-05', payouts: 2, paid: 1, pending: 1, failed: 0, totalAmount: 18000, paidAmount: 10000 },
      ],
      totals: { totalPayouts: 2, totalPaid: 1, totalPending: 1, totalFailed: 0, totalAmount: 18000, totalPaidAmount: 10000 },
      totalElements: 1,
      totalPages: 1,
      page: 0,
      size: 20,
    })
    renderSuperAdminPage(ReportsExportPage, { path: '/?type=payouts' })
    await screen.findByText('2026-12-05')
    expect(screen.getByText('Payouts per day')).toBeTruthy()
    expect(screen.getByText('Paid Amount')).toBeTruthy()
    expect(screen.getAllByText('LKR 18,000').length).toBeGreaterThanOrEqual(1)
  })
})
