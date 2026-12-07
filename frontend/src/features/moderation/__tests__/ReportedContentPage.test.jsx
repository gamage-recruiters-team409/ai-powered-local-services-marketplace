// @vitest-environment jsdom

import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ReportedContentPage from '../pages/ReportedContentPage'
import { exportCsv, getInsights, getQueue, getStatusCount } from '../services/moderationService'
import { caseRow, excerptUnavailable, queuePage, renderModeration } from '../testing/renderModeration'

vi.mock('../services/moderationService', () => ({
  getQueue: vi.fn(),
  getStatusCount: vi.fn(),
  getInsights: vi.fn(),
  exportCsv: vi.fn(),
  isRequestCancelled: () => false,
}))

const COUNTS = { PENDING: 14, HIDDEN: 8, REJECTED: 32 }

/** Real-shaped insights payload for a tab: a by-reason breakdown + a 14-day zero-filled trend. */
const insightsFor = (status) => ({
  status,
  total: COUNTS[status] ?? 0,
  byReason: [
    { reason: 'HARASSMENT', count: 3 },
    { reason: 'SPAM', count: 1 },
  ],
  perDay: Array.from({ length: 14 }, (_, i) => ({ day: `2026-11-${String(i + 1).padStart(2, '0')}`, count: i % 3 })),
})

beforeEach(() => {
  getQueue.mockReset().mockResolvedValue(queuePage([caseRow()], { totalElements: 14 }))
  getStatusCount.mockReset().mockImplementation((status) => Promise.resolve(COUNTS[status] ?? 0))
  getInsights.mockReset().mockImplementation(({ status }) => Promise.resolve(insightsFor(status)))
  exportCsv.mockReset().mockResolvedValue({ blob: new Blob(['x']), filename: 'moderation-cases.csv', truncated: false })
})

afterEach(() => vi.restoreAllMocks())

const BASE = '/admin/moderator/moderation/reported-content'

describe('Reported content tabs', () => {
  it('defaults to the Pending tab with AI score and Review columns', async () => {
    renderModeration(ReportedContentPage, { path: BASE })
    expect(await screen.findByRole('columnheader', { name: 'AI score' })).toBeTruthy()
    expect(screen.getByRole('columnheader', { name: 'Status' })).toBeTruthy()
    expect(screen.getByRole('link', { name: /Review/ })).toBeTruthy()
    expect(getQueue).toHaveBeenCalledWith(expect.objectContaining({ status: 'PENDING' }), expect.anything())
  })

  it('shows real pill counts for all three tabs', async () => {
    renderModeration(ReportedContentPage, { path: BASE })
    const tablist = await screen.findByRole('tablist')
    await waitFor(() => expect(within(tablist).getByText('14')).toBeTruthy())
    expect(within(tablist).getByText('8')).toBeTruthy()
    expect(within(tablist).getByText('32')).toBeTruthy()
  })

  it('switches to Hidden with the same structure but different columns, instantly refetching', async () => {
    getQueue.mockResolvedValue(
      queuePage([caseRow({ status: 'HIDDEN', decisionBy: 'mod-xyz', decisionAt: '2026-03-24T12:00:00Z' })], {
        totalElements: 8,
      }),
    )
    const router = renderModeration(ReportedContentPage, { path: BASE })
    await screen.findByRole('tablist')
    const callsBefore = getQueue.mock.calls.length

    await userEvent.click(screen.getByRole('tab', { name: /Hidden/ }))

    await waitFor(() => expect(getQueue.mock.calls.length).toBeGreaterThan(callsBefore))
    expect(getQueue).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'HIDDEN' }), expect.anything())
    expect(await screen.findByRole('columnheader', { name: 'Hidden by' })).toBeTruthy()
    expect(screen.getByRole('columnheader', { name: 'Hidden on' })).toBeTruthy()
    expect(screen.queryByRole('columnheader', { name: 'AI score' })).toBeNull()
    expect(router.state.location.search).toContain('status=HIDDEN')
  })

  it('puts the type filter in the URL and refetches', async () => {
    const router = renderModeration(ReportedContentPage, { path: BASE })
    await screen.findByRole('tablist')
    const typeSelect = screen.getByLabelText('Content type')
    await userEvent.selectOptions(typeSelect, 'REVIEW')
    await waitFor(() => expect(router.state.location.search).toContain('type=REVIEW'))
    await waitFor(() =>
      expect(getQueue).toHaveBeenLastCalledWith(expect.objectContaining({ type: 'REVIEW' }), expect.anything()),
    )
  })

  it('renders "Content unavailable" for rows whose owning module is not wired (no fake text)', async () => {
    getQueue.mockResolvedValue(
      queuePage([caseRow({ content: excerptUnavailable('PROVIDER_PROFILE'), contentType: 'PROVIDER_PROFILE' })]),
    )
    renderModeration(ReportedContentPage, { path: BASE })
    expect(await screen.findByText('Content unavailable')).toBeTruthy()
  })

  it('renders real per-tab insight charts for Pending (reports by reason + per day)', async () => {
    renderModeration(ReportedContentPage, { path: BASE })
    // Chart card headings for the Pending tab.
    expect(await screen.findByRole('heading', { name: 'Reports by reason' })).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'Reports per day' })).toBeTruthy()
    // Insights fetched for the active status with the same filter shape as the queue.
    await waitFor(() =>
      expect(getInsights).toHaveBeenCalledWith(expect.objectContaining({ status: 'PENDING' }), expect.anything()),
    )
    // The donut shows the real by-reason labels from the payload (visible legend + the screen-reader table).
    expect((await screen.findAllByText('Harassment')).length).toBeGreaterThan(0)
  })

  it('refetches the insight charts for the active tab and relabels them (Hidden)', async () => {
    renderModeration(ReportedContentPage, { path: BASE })
    await screen.findByRole('tablist')
    const before = getInsights.mock.calls.length

    await userEvent.click(screen.getByRole('tab', { name: /Hidden/ }))

    await waitFor(() => expect(getInsights.mock.calls.length).toBeGreaterThan(before))
    expect(getInsights).toHaveBeenLastCalledWith(expect.objectContaining({ status: 'HIDDEN' }), expect.anything())
    expect(await screen.findByRole('heading', { name: 'Hidden by reason' })).toBeTruthy()
    expect(screen.getByRole('heading', { name: 'Hidden per day' })).toBeTruthy()
  })

  it('keeps the advisory banner', async () => {
    renderModeration(ReportedContentPage, { path: BASE })
    expect(await screen.findByText(/A Moderator makes the final decision/)).toBeTruthy()
  })

  it('F8: classifies scores and labels filters using the backend thresholds, not hardcoded defaults', async () => {
    // Non-default policy: flag lowered to 0.50, high-risk raised to 0.90.
    getQueue.mockResolvedValue(
      queuePage([caseRow({ aiScore: 0.55 })], { totalElements: 1, thresholds: { flag: 0.5, highRisk: 0.9 } }),
    )
    renderModeration(ReportedContentPage, { path: BASE })

    // 0.55 is below the default 0.60 flag but above the configured 0.50 flag -> must render as flagged (warning tone).
    const chip = await screen.findByText('0.55')
    expect(chip.className).toMatch(/warning|danger/)

    // The score filter labels reflect the configured thresholds.
    expect(screen.getByRole('option', { name: /Flagged \(≥ 0.50\)/ })).toBeTruthy()
    expect(screen.getByRole('option', { name: /High risk \(≥ 0.90\)/ })).toBeTruthy()
  })

  it('exports a CSV log', async () => {
    renderModeration(ReportedContentPage, { path: BASE })
    await screen.findByRole('tablist')
    await userEvent.click(screen.getByRole('button', { name: /Export Log/ }))
    await waitFor(() => expect(exportCsv).toHaveBeenCalledWith(expect.objectContaining({ status: 'PENDING' })))
  })
})
