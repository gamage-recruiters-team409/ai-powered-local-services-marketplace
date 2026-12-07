// @vitest-environment jsdom
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'

import { ToastProvider } from '../../../shared/components/feedback'
import { AreaAccessContext } from '../../disputes-admin/access/accessContexts'
import ModerationDetailPage from '../pages/admin/ModerationDetailPage'
import ModerationQueuePage from '../pages/admin/ModerationQueuePage'

// These screen tests open dialogs and type text; slower PCs need more than the 5 s default.
vi.setConfig({ testTimeout: 20000 })

// jsdom does not implement <dialog>.showModal()/close(); the shared Modal needs them.
beforeAll(() => {
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', '') }
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open') }
  }
})

afterEach(() => cleanup())

const BASE = '/admin/moderator/moderation/reviews'

const held = {
  id: 'r1', bookingId: 'bk-1', providerId: 'p-1', providerName: "Maya's Home Care", customerId: 'c-1',
  customerName: 'Amaya R', rating: 5, comment: 'Great! Call 077 123 4567', status: 'AWAITING_MODERATION',
  moderationFlags: ['CONTACT_DETAILS'], openReportCount: 0, edited: false, providerReply: null,
  removalReason: null, createdAt: '2026-11-18T04:00:00Z', moderationRevision: 3,
  source: 'RULE_CHECK', aiRiskScore: 0.91, aiRiskCategory: 'CONTACT_SHARING',
}
const reported = {
  ...held, id: 'r2', customerName: 'Nimali F', rating: 1, comment: 'Bad service', status: 'PUBLISHED',
  moderationFlags: [], openReportCount: 2, moderationRevision: 5, source: 'USER_REPORT', aiRiskScore: null,
}
const replyHeld = {
  ...reported, id: 'r4', openReportCount: 0, moderationRevision: 9, source: 'REPLY_CHECK',
  providerReply: { text: 'Thanks! Call me on 071 555 1234', repliedAt: '2026-11-18T06:00:00Z', awaitingModeration: true, flags: ['CONTACT_DETAILS'] },
}
const removed = {
  ...held, id: 'r3', status: 'REMOVED', removalReason: 'Contains contact details', moderationRevision: 7,
}

function fakeApi(overrides = {}) {
  return {
    getQueue: vi.fn().mockResolvedValue({ content: [held, reported], page: 0, size: 10, totalElements: 2, totalPages: 1 }),
    getQueueCounts: vi.fn().mockResolvedValue({ pending: 8, removed: 5, resolved: 42 }),
    getReview: vi.fn().mockImplementation(async (id) => ({
      review: { r1: held, r2: reported, r3: removed, r4: replyHeld }[id],
      openReports: id === 'r2' ? [{ id: 'rp1', reviewId: 'r2', reporterRole: 'PROVIDER', reason: 'OFFENSIVE', details: 'Rude', status: 'OPEN', createdAt: '2026-11-18T05:00:00Z' }] : [],
      history: [],
    })),
    publishReview: vi.fn().mockResolvedValue({ ...held, status: 'PUBLISHED', moderationRevision: 4 }),
    removeReview: vi.fn().mockResolvedValue({ ...held, status: 'REMOVED', moderationRevision: 6 }),
    restoreReview: vi.fn().mockResolvedValue({ ...removed, status: 'PUBLISHED', moderationRevision: 8 }),
    undoDecision: vi.fn().mockResolvedValue({ ...held }),
    approveReply: vi.fn().mockResolvedValue({ ...replyHeld, providerReply: { ...replyHeld.providerReply, awaitingModeration: false } }),
    hideReply: vi.fn().mockResolvedValue({ ...replyHeld, providerReply: null }),
    ...overrides,
  }
}

function renderAt(path, api, { canEdit = true } = {}) {
  const access = { area: 'MODERATOR', mode: canEdit ? 'edit' : 'view', canEdit, isViewOnly: !canEdit }
  const router = createMemoryRouter(
    [
      { path: BASE, element: <ModerationQueuePage api={api} /> },
      { path: `${BASE}/:reviewId`, element: <ModerationDetailPage api={api} /> },
    ].map((route) => ({
      ...route,
      element: (
        <AreaAccessContext.Provider value={access}>
          <ToastProvider>{route.element}</ToastProvider>
        </AreaAccessContext.Provider>
      ),
    })),
    { initialEntries: [path] },
  )
  render(<RouterProvider router={router} />)
  return router
}

describe('S14 Review moderation queue', () => {
  it('shows the Pending tab with counts, source chips and AI scores, and switches tabs', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    renderAt(BASE, api)

    expect(await screen.findByText('“Great! Call 077 123 4567”')).toBeTruthy()
    expect(screen.getByText('RULE_CHECK')).toBeTruthy()
    expect(screen.getByText('USER_REPORT')).toBeTruthy()
    expect(screen.getByText('0.91')).toBeTruthy()
    expect(screen.getByText('Showing 1–2 of 2')).toBeTruthy()
    expect(api.getQueue).toHaveBeenCalledWith({ tab: 'PENDING', source: 'ALL', rating: '', from: undefined, q: '', page: 0, size: 10 })
    expect(await screen.findByRole('tab', { name: /Pending\s*8/ })).toBeTruthy()
    expect(screen.getByRole('tab', { name: /Resolved\s*42/ })).toBeTruthy()

    await user.click(screen.getByRole('tab', { name: /Removed/ }))
    await waitFor(() => expect(api.getQueue).toHaveBeenLastCalledWith(expect.objectContaining({ tab: 'REMOVED', page: 0 })))
  })

  it('filters by source, rating and date and searches after typing stops', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    renderAt(BASE, api)
    await screen.findByText('“Great! Call 077 123 4567”')

    await user.selectOptions(screen.getByLabelText('Source'), 'AI_SCORE')
    await waitFor(() => expect(api.getQueue).toHaveBeenLastCalledWith(expect.objectContaining({ source: 'AI_SCORE' })))
    await user.selectOptions(screen.getByLabelText('Rating'), '2')
    await waitFor(() => expect(api.getQueue).toHaveBeenLastCalledWith(expect.objectContaining({ source: 'AI_SCORE', rating: '2' })))
    await user.selectOptions(screen.getByLabelText('Date'), '7')
    await waitFor(() => expect(api.getQueue.mock.lastCall[0].from).toMatch(/^\d{4}-\d{2}-\d{2}T/))
    await waitFor(() => expect(api.getQueueCounts).toHaveBeenLastCalledWith(expect.objectContaining({ source: 'AI_SCORE', rating: '2' })))

    await user.type(screen.getByPlaceholderText('Search reviews or providers'), 'bright')
    await waitFor(() => expect(api.getQueue).toHaveBeenLastCalledWith(expect.objectContaining({ q: 'bright', page: 0 })), { timeout: 3000 })
  })

  it('shows "All caught up!" when nothing is waiting', async () => {
    renderAt(BASE, fakeApi({ getQueue: vi.fn().mockResolvedValue({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 }) }))
    expect(await screen.findByText('All caught up!')).toBeTruthy()
  })
})

describe('S15/S16 Review moderation detail', () => {
  it('highlights the contact number, shows the rule check and the AI assist card', async () => {
    renderAt(`${BASE}/r1`, fakeApi())

    const mark = await screen.findByText('077 123 4567')
    expect(mark.tagName).toBe('MARK')
    expect(screen.getByText(/phone number or e-mail address found/)).toBeTruthy()
    expect(screen.getByText('AI suggestion – advisory')).toBeTruthy()
    expect(screen.getAllByText('0.91').length).toBeGreaterThan(0)
    expect(screen.getByText(/Likely contains contact details/)).toBeTruthy()
    expect(screen.getByRole('meter', { name: 'AI risk score' })).toBeTruthy()
  })

  it('requires a reason before publishing, sends it with the revision, and offers Undo in the toast', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    const router = renderAt(`${BASE}/r1`, api)

    await user.click(await screen.findByRole('button', { name: 'Publish' }))
    const dialog = await screen.findByRole('dialog', { name: /Publish this review/ })
    await user.click(within(dialog).getByRole('button', { name: 'Publish review' }))
    expect(within(dialog).getByText('Please choose a reason')).toBeTruthy()
    expect(api.publishReview).not.toHaveBeenCalled()

    await user.selectOptions(within(dialog).getByLabelText(/Reason/), 'NO_POLICY_VIOLATION')
    await user.type(within(dialog).getByLabelText(/Details/), 'Office number')
    await user.click(within(dialog).getByRole('button', { name: 'Publish review' }))

    await waitFor(() => expect(api.publishReview).toHaveBeenCalledWith('r1', { reasonCode: 'NO_POLICY_VIOLATION', note: 'Office number', revision: 3 }))
    await waitFor(() => expect(router.state.location.pathname).toBe(BASE))
    expect(await screen.findByText('Review published')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: 'Undo' }))
    await waitFor(() => expect(api.undoDecision).toHaveBeenCalledWith('r1', { revision: 4 }))
    expect(await screen.findByText('Decision undone')).toBeTruthy()
  })

  it('restores a removed review with its revision', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    renderAt(`${BASE}/r3`, api)

    await user.click(await screen.findByRole('button', { name: /Restore/ }))
    const dialog = await screen.findByRole('dialog', { name: /Restore this review/ })
    await user.click(within(dialog).getByRole('button', { name: 'Restore review' }))
    await waitFor(() => expect(api.restoreReview).toHaveBeenCalledWith('r3', { note: '', revision: 7 }))
    expect(await screen.findByText('Review restored')).toBeTruthy()
  })

  it('requires a reason before removing, then sends it with the revision', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    renderAt(`${BASE}/r2`, api)

    expect(await screen.findByText('Offensive')).toBeTruthy()
    await user.click(screen.getByRole('button', { name: /Remove/ }))
    const dialog = await screen.findByRole('dialog', { name: /Remove this review/ })
    await user.click(within(dialog).getByRole('button', { name: 'Remove review' }))
    expect(within(dialog).getByText('Please choose a reason')).toBeTruthy()
    expect(api.removeReview).not.toHaveBeenCalled()

    await user.selectOptions(within(dialog).getByLabelText(/Reason/), 'OFFENSIVE')
    await user.click(within(dialog).getByRole('button', { name: 'Remove review' }))
    await waitFor(() => expect(api.removeReview).toHaveBeenCalledWith('r2', { reasonCode: 'OFFENSIVE', note: '', revision: 5 }))
    expect(await screen.findByText('Review removed')).toBeTruthy()
  })

  it('offers "Keep review" for a reported published review', async () => {
    renderAt(`${BASE}/r2`, fakeApi())
    expect(await screen.findByRole('button', { name: 'Keep review' })).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Publish' })).toBeNull()
  })

  it('reloads the review and explains when another moderator decided first (409)', async () => {
    const conflict = Object.assign(new Error('conflict'), {
      response: { status: 409, data: { error: 'REVIEW_UPDATE_CONFLICT', message: 'changed' } },
    })
    const api = fakeApi({ publishReview: vi.fn().mockRejectedValue(conflict) })
    const user = userEvent.setup()
    renderAt(`${BASE}/r1`, api)

    await user.click(await screen.findByRole('button', { name: 'Publish' }))
    const dialog = await screen.findByRole('dialog', { name: /Publish this review/ })
    await user.selectOptions(within(dialog).getByLabelText(/Reason/), 'NO_POLICY_VIOLATION')
    await user.click(within(dialog).getByRole('button', { name: 'Publish review' }))

    expect(await screen.findByText(/changed by another moderator/)).toBeTruthy()
    await waitFor(() => expect(api.getReview).toHaveBeenCalledTimes(2))
  })

  it('Super Admin (view only) sees the review without decision buttons', async () => {
    renderAt(`${BASE}/r1`, fakeApi(), { canEdit: false })
    expect(await screen.findByText('077 123 4567')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Publish' })).toBeNull()
    expect(screen.queryByRole('button', { name: /Remove/ })).toBeNull()
    expect(screen.getByText(/View only/)).toBeTruthy()
  })
})

describe('S15 – provider reply held by the automatic checks', () => {
  it('shows the held reply with its check and approves it with the revision', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    renderAt(`${BASE}/r4`, api)

    expect(await screen.findByText('Awaiting moderation')).toBeTruthy()
    expect(screen.getByText('071 555 1234').tagName).toBe('MARK')
    expect(screen.getByText(/phone number or e-mail address found in the reply/)).toBeTruthy()

    await user.click(screen.getByRole('button', { name: 'Approve reply' }))
    const dialog = await screen.findByRole('dialog', { name: /Approve this reply/ })
    await user.click(within(dialog).getByRole('button', { name: 'Approve reply' }))

    await waitFor(() => expect(api.approveReply).toHaveBeenCalledWith('r4', { note: '', revision: 9 }))
    expect(await screen.findByText('Reply approved')).toBeTruthy()
  })

  it('hides a held reply with a reason', async () => {
    const api = fakeApi()
    const user = userEvent.setup()
    renderAt(`${BASE}/r4`, api)

    await user.click(await screen.findByRole('button', { name: 'Hide reply' }))
    const dialog = await screen.findByRole('dialog', { name: /Hide this reply/ })
    await user.selectOptions(within(dialog).getByLabelText(/Reason/), 'CONTACT_DETAILS')
    await user.click(within(dialog).getByRole('button', { name: 'Hide reply' }))

    await waitFor(() => expect(api.hideReply).toHaveBeenCalledWith('r4', { reasonCode: 'CONTACT_DETAILS', note: '', revision: 9 }))
    expect(await screen.findByText('Reply hidden')).toBeTruthy()
  })
})
