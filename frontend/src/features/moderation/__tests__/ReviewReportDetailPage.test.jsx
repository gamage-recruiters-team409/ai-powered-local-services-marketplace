// @vitest-environment jsdom

import { screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ReviewReportDetailPage from '../pages/ReviewReportDetailPage'
import { decideCase, getCase } from '../services/moderationService'
import { apiError, caseDetail, renderModeration } from '../testing/renderModeration'

vi.mock('../services/moderationService', () => ({
  getCase: vi.fn(),
  decideCase: vi.fn(),
  isRequestCancelled: () => false,
}))

const ROUTE = '/admin/moderator/moderation/reported-content/:id'
const PATH = '/admin/moderator/moderation/reported-content/case-1'

beforeEach(() => {
  getCase.mockReset().mockResolvedValue(caseDetail())
  decideCase.mockReset().mockResolvedValue(caseDetail({ status: 'HIDDEN', decisionBy: 'mod-1', decisionAt: '2026-03-24T13:00:00Z', decisionNote: 'Confirmed' }))
})

afterEach(() => vi.restoreAllMocks())

function renderDetail(opts = {}) {
  return renderModeration(ReviewReportDetailPage, { routePath: ROUTE, path: PATH, ...opts })
}

describe('Review report detail', () => {
  it('renders the AI assistance panel and report details', async () => {
    renderDetail()
    expect(await screen.findByText('0.88')).toBeTruthy()
    expect(screen.getByText(/High Risk Flagged/)).toBeTruthy()
    expect(screen.getByText(/CONTACT_SHARING/)).toBeTruthy()
    expect(screen.getByText('94%')).toBeTruthy()
    expect(screen.getByText('Matched')).toBeTruthy()
    expect(screen.getByText(/Phone number shared to take the deal off-platform/)).toBeTruthy()
    expect(screen.getByText(/None \(first upheld incident/i)).toBeTruthy()
  })

  it('highlights the flagged phone number in the reported content', async () => {
    renderDetail()
    await screen.findByText('0.88')
    const marks = document.querySelectorAll('mark')
    expect(marks.length).toBeGreaterThan(0)
  })

  it('hides content with a required note and refreshes', async () => {
    renderDetail()
    await screen.findByText('0.88')
    await userEvent.click(screen.getByRole('button', { name: /Hide content/ }))
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByRole('textbox'), 'Confirmed off-platform solicitation.')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Hide content' }))
    await waitFor(() =>
      expect(decideCase).toHaveBeenCalledWith('case-1', expect.objectContaining({ action: 'HIDE', note: 'Confirmed off-platform solicitation.' })),
    )
    await waitFor(() => expect(getCase.mock.calls.length).toBeGreaterThan(1)) // refreshed
  })

  it('rejects a report with a note', async () => {
    decideCase.mockResolvedValue(caseDetail({ status: 'REJECTED', decisionBy: 'mod-1', decisionAt: '2026-03-24T13:00:00Z' }))
    renderDetail()
    await screen.findByText('0.88')
    await userEvent.click(screen.getByRole('button', { name: /Reject report/ }))
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByRole('textbox'), 'Reviewed; within policy.')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject report' }))
    await waitFor(() =>
      expect(decideCase).toHaveBeenCalledWith('case-1', expect.objectContaining({ action: 'REJECT', note: 'Reviewed; within policy.' })),
    )
  })

  it('shows the server error when a decision conflicts (already decided)', async () => {
    decideCase.mockRejectedValue(apiError(409, 'MODERATION_CASE_NOT_PENDING'))
    renderDetail()
    await screen.findByText('0.88')
    await userEvent.click(screen.getByRole('button', { name: /Reject report/ }))
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByRole('textbox'), 'Attempted decision.')
    await userEvent.click(within(dialog).getByRole('button', { name: 'Reject report' }))
    expect(await within(dialog).findByText(/already been decided/i)).toBeTruthy()
  })

  it('is read-only for SUPER_ADMIN (no Hide or Reject buttons)', async () => {
    renderDetail({ area: 'SUPER_ADMIN', canEdit: false })
    await screen.findByText('0.88')
    expect(screen.queryByRole('button', { name: /Hide content/ })).toBeNull()
    expect(screen.queryByRole('button', { name: /Reject report/ })).toBeNull()
    expect(screen.getByText(/read-only access/i)).toBeTruthy()
  })

  it('F7: clears stale case, closes open modal, and ignores delayed responses when navigating to another case', async () => {
    let resolveCaseB
    const caseBPromise = new Promise((resolve) => {
      resolveCaseB = resolve
    })

    let resolveCaseADelayed
    const caseADelayedPromise = new Promise((resolve) => {
      resolveCaseADelayed = resolve
    })

    getCase
      .mockResolvedValueOnce(caseDetail({ id: 'case-1', aiScore: 0.88 }))
      .mockReturnValueOnce(caseBPromise)
      .mockReturnValueOnce(caseADelayedPromise)

    const rendered = renderDetail()
    const router = rendered.router ?? rendered
    expect(await screen.findByText('0.88')).toBeTruthy()

    // Open decision modal on case-1
    await userEvent.click(screen.getByRole('button', { name: /Reject report/ }))
    expect(screen.getByRole('dialog')).toBeTruthy()

    // Navigate to case-B while modal is open
    await router.navigate('/admin/moderator/moderation/reported-content/case-B')

    // While case-B is pending: modal must be closed, stale 0.88 & decision buttons must NOT be exposed
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    expect(screen.queryByText('0.88')).toBeNull()
    expect(screen.queryByRole('button', { name: /Hide content/ })).toBeNull()

    // Delayed response from superseded request resolves — must be ignored
    resolveCaseADelayed(caseDetail({ id: 'case-1', aiScore: 0.88 }))
    await Promise.resolve()
    expect(screen.queryByText('0.88')).toBeNull()

    // Case-B resolves
    resolveCaseB(caseDetail({ id: 'case-B' }))
    expect(await screen.findByText(/case-B/)).toBeTruthy()
  })
})
