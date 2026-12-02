// @vitest-environment jsdom

import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ReportedContentPage from '../pages/ReportedContentPage'
import { exportCsv, getQueue, getStatusCount } from '../services/moderationService'
import { caseRow, excerptUnavailable, queuePage, renderModeration } from '../testing/renderModeration'

vi.mock('../services/moderationService', () => ({
  getQueue: vi.fn(),
  getStatusCount: vi.fn(),
  exportCsv: vi.fn(),
  isRequestCancelled: () => false,
}))

const COUNTS = { PENDING: 14, HIDDEN: 8, REJECTED: 32 }

beforeEach(() => {
  getQueue.mockReset().mockResolvedValue(queuePage([caseRow()], { totalElements: 14 }))
  getStatusCount.mockReset().mockImplementation((status) => Promise.resolve(COUNTS[status] ?? 0))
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
