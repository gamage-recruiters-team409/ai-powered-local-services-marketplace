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

const mockSearchReport = {
  type: 'search-and-ai',
  available: true,
  source: 'WP04 Search and AI Module',
  totals: {
    totalSearches: 120,
    zeroResultCount: 12,
    zeroResultRatePct: 10.0,
    aiMatchClicks: 6,
    aiMatchConversionPct: 50.0,
  },
  rows: [
    {
      queryTerm: 'plumber',
      searchCount: 20,
      zeroResultCount: 2,
      topMatchedCategory: 'cat-plumbing',
      aiRecommendationShown: 10,
      aiMatchClickCount: 3,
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

  it('shows unavailable placeholder and hides export actions when selecting an external WP dossier', async () => {
    getAdminReport.mockResolvedValue(mockUnavailableReport)
    renderAdminConsolePage(AdminReportsPage, { path: '/?type=category-performance' })

    expect(await screen.findByText(/is not available yet/)).toBeTruthy()
    // F9: Unavailable reports do not present misleading export actions
    expect(screen.queryByRole('button', { name: /Export CSV/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /Print \/ Save PDF/ })).toBeNull()
  })

  it('renders Search and AI totals and query-level rows from the backend contract', async () => {
    getAdminReport.mockResolvedValue(mockSearchReport)
    renderAdminConsolePage(AdminReportsPage, { path: '/?type=search-and-ai' })

    expect(await screen.findByText('120')).toBeTruthy()
    expect(screen.getByText('plumber')).toBeTruthy()
    expect(screen.getByText('cat-plumbing')).toBeTruthy()
    expect(getAdminReport).toHaveBeenCalledWith(
      'search-and-ai',
      expect.objectContaining({ page: 0, size: 20 }),
      expect.any(AbortSignal),
    )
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

  it('F9: opens print dialog when clicking Print / Save PDF', async () => {
    const printSpy = vi.spyOn(window, 'print').mockImplementation(() => { })
    renderAdminConsolePage(AdminReportsPage)

    const printBtn = await screen.findByRole('button', { name: /Print \/ Save PDF/ })
    fireEvent.click(printBtn)

    expect(await screen.findByText(/Opening browser print dialog/)).toBeTruthy()
    printSpy.mockRestore()
  })

  it('F9: renders pagination controls and navigates pages when report exceeds page size', async () => {
    const multiPageReport = {
      ...mockDisputeReport,
      totalElements: 45,
      totalPages: 3,
      page: 0,
    }
    getAdminReport.mockResolvedValue(multiPageReport)

    renderAdminConsolePage(AdminReportsPage)

    expect(await screen.findByText(/Showing 1 to 20 of 45 records/)).toBeTruthy()
    const nextBtn = screen.getByRole('button', { name: /Next/ })
    expect(nextBtn).toBeTruthy()
    fireEvent.click(nextBtn)

    expect(getAdminReport).toHaveBeenCalledWith(
      'dispute',
      expect.objectContaining({ page: 1 }),
      expect.any(AbortSignal),
    )
  })

  it('R1/F9: clears stale report data, hides exports while loading, and ignores delayed responses from previous selections', async () => {
    let resolveSecond
    const secondPromise = new Promise((resolve) => {
      resolveSecond = resolve
    })

    let resolveFirstDelayed
    const firstDelayedPromise = new Promise((resolve) => {
      resolveFirstDelayed = resolve
    })

    // 1. Initial load resolves immediately with Dispute report
    // 2. Focus refresh starts a delayed request for Dispute report
    // 3. Switching to Category performance starts a pending request
    getAdminReport
      .mockResolvedValueOnce(mockDisputeReport)
      .mockReturnValueOnce(firstDelayedPromise)
      .mockReturnValueOnce(secondPromise)

    renderAdminConsolePage(AdminReportsPage)
    expect(await screen.findByText('DSP-1001')).toBeTruthy()

    // Trigger window focus refresh (delayed)
    fireEvent(window, new Event('focus'))

    // Switch dossier to Category performance before focus refresh resolves
    fireEvent.click(screen.getByText('Category performance'))

    // While pending: stale DSP-1001 and export buttons must NOT be rendered
    expect(screen.queryByText('DSP-1001')).toBeNull()
    expect(screen.queryByRole('button', { name: /Export CSV/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /Print \/ Save PDF/ })).toBeNull()
    expect(screen.getByLabelText(/Loading report/)).toBeTruthy()

    // Delayed response from previous selection resolves — must be ignored
    resolveFirstDelayed(mockDisputeReport)
    await Promise.resolve()
    expect(screen.queryByText('DSP-1001')).toBeNull()

    // Active selection resolves
    resolveSecond(mockUnavailableReport)
    expect(await screen.findByText(/is not available yet/)).toBeTruthy()
  })
})
