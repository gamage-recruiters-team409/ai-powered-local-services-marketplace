// @vitest-environment jsdom

import { fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import AdminReportsPage from '../pages/AdminReportsPage'
import { getAdminReport } from '../services/adminConsoleApi'
import { renderAdminConsolePage } from '../testing/renderAdminConsole'

vi.mock('../services/adminConsoleApi', () => ({
  getAdminReport: vi.fn(),
  isRequestCancelled: () => false,
}))

const mockDisputeReport = {
  type: 'dispute',
  available: true,
  source: 'DisputeRepository & DisputeAppealRepository',
  summary: {
    totalDisputes: 42,
    resolvedDisputes: 38,
    appealsFiled: 6,
    avgResolutionHours: 19.2,
  },
  rows: [
    {
      caseId: 'DSP-1001',
      reason: 'No-show',
      status: 'RESOLVED',
      customer: 'Sarah Jenkins',
      provider: 'CleanPro Ltd',
      raisedAt: '2026-03-20T10:00:00Z',
    },
  ],
  totalElements: 1,
  totalPages: 1,
}

const mockUnavailableReport = {
  type: 'category-performance',
  available: false,
  source: 'WP03 / WP07',
  reason: 'WP03 and WP07 aggregates required',
  summary: {},
  rows: [],
}

beforeEach(() => {
  getAdminReport.mockReset().mockResolvedValue(mockDisputeReport)
})

afterEach(() => vi.restoreAllMocks())

describe('AdminReportsPage', () => {
  it('renders report dossier selector with 5 types and displays Dispute report by default', async () => {
    renderAdminConsolePage(AdminReportsPage)

    expect(await screen.findByRole('heading', { name: /Reports/ })).toBeTruthy()

    // 5 Dossiers
    expect(screen.getByText('Category performance')).toBeTruthy()
    expect(screen.getByText('Provider performance')).toBeTruthy()
    expect(screen.getByText('Dispute')).toBeTruthy()
    expect(screen.getByText('Moderation')).toBeTruthy()
    expect(screen.getByText('Search and AI')).toBeTruthy()

    // Default dispute report summary metrics
    expect(await screen.findByText('42')).toBeTruthy()
    expect(screen.getByText('38')).toBeTruthy()
    expect(screen.getByText('DSP-1001')).toBeTruthy()
  })

  it('shows unavailable placeholder when selecting an external WP dossier', async () => {
    getAdminReport.mockResolvedValueOnce(mockUnavailableReport)
    renderAdminConsolePage(AdminReportsPage)

    const categoryCard = await screen.findByText('Category performance')
    fireEvent.click(categoryCard)

    expect(await screen.findByText(/is not available yet/)).toBeTruthy()
  })

  it('triggers CSV export and handles 503 error for unavailable sources cleanly', async () => {
    getAdminReport
      .mockResolvedValueOnce(mockDisputeReport)
      .mockRejectedValueOnce({ response: { status: 503, data: { message: 'REPORT_SOURCE_UNAVAILABLE' } } })

    renderAdminConsolePage(AdminReportsPage)

    const csvBtn = await screen.findByRole('button', { name: /Export CSV/ })
    fireEvent.click(csvBtn)

    expect(await screen.findByText(/Report source is not available yet/)).toBeTruthy()
  })

  it('notifies user about browser print view when Export PDF receives 501', async () => {
    getAdminReport
      .mockResolvedValueOnce(mockDisputeReport)
      .mockRejectedValueOnce({ response: { status: 501, data: { message: 'PDF_REPORT_PRINT_VIEW_ONLY' } } })

    renderAdminConsolePage(AdminReportsPage)

    const pdfBtn = await screen.findByRole('button', { name: /Export PDF/ })
    fireEvent.click(pdfBtn)

    expect(await screen.findByText(/Please use browser print view/)).toBeTruthy()
  })
})
