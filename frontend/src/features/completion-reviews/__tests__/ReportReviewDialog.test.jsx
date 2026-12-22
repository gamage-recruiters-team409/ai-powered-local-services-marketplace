// @vitest-environment jsdom
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'

import ReportReviewDialog from '../components/ReportReviewDialog'
import ProviderReviewsPage from '../pages/ProviderReviewsPage'
import * as mockReviewApi from '../api/reviewApi.mock'
import { canReportReview, validateReport } from '../utils/reviewUtils'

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

const review = { id: 'r1', customerName: 'Amaya Rathnayake', status: 'PUBLISHED' }

function apiError(status, error, message) {
  const err = new Error(message)
  err.response = { status, data: { status, error, message } }
  return err
}

const renderDialog = (api, props = {}) =>
  render(<ReportReviewDialog isOpen review={review} onClose={vi.fn()} api={api} {...props} />)

describe('S10 report rules', () => {
  it('needs a reason, and details only for "Something else"', () => {
    expect(validateReport({ reason: '', details: '' })?.field).toBe('reason')
    expect(validateReport({ reason: 'SPAM', details: '' })).toBeNull()
    expect(validateReport({ reason: 'OTHER', details: '   ' })?.field).toBe('details')
    expect(validateReport({ reason: 'OTHER', details: 'Not about my service' })).toBeNull()
    expect(validateReport({ reason: 'FAKE', details: 'x'.repeat(501) })?.field).toBe('details')
  })

  it('only published reviews can be reported', () => {
    expect(canReportReview({ status: 'PUBLISHED' })).toBe(true)
    expect(canReportReview({ status: 'REMOVED' })).toBe(false)
    expect(canReportReview({ status: 'PENDING_MODERATION' })).toBe(false)
    expect(canReportReview(null)).toBe(false)
  })
})

describe('S10 Report review dialog', () => {
  it('does not send without a reason', async () => {
    const user = userEvent.setup()
    const api = { reportReview: vi.fn() }
    renderDialog(api)

    await user.click(screen.getByRole('button', { name: 'Send report' }))

    expect(await screen.findByText('Choose a reason.')).toBeTruthy()
    expect(api.reportReview).not.toHaveBeenCalled()
  })

  it('sends the reason and trimmed details, then shows "Report sent"', async () => {
    const user = userEvent.setup()
    const onReported = vi.fn()
    const api = { reportReview: vi.fn().mockResolvedValue({ id: 'rep-1', status: 'OPEN' }) }
    renderDialog(api, { onReported })

    await user.selectOptions(screen.getByLabelText(/Reason/), 'CONTACT_DETAILS')
    await user.type(screen.getByLabelText(/Details/), '  Has a phone number  ')
    await user.click(screen.getByRole('button', { name: 'Send report' }))

    expect(await screen.findByText('Report sent')).toBeTruthy()
    expect(api.reportReview).toHaveBeenCalledWith('r1', { reason: 'CONTACT_DETAILS', details: '  Has a phone number  ' })
    expect(onReported).toHaveBeenCalledWith('r1')
  })

  it('"Something else" needs details', async () => {
    const user = userEvent.setup()
    const api = { reportReview: vi.fn() }
    renderDialog(api)

    await user.selectOptions(screen.getByLabelText(/Reason/), 'OTHER')
    await user.click(screen.getByRole('button', { name: 'Send report' }))

    expect(await screen.findByText('Tell us what is wrong with this review.')).toBeTruthy()
    expect(api.reportReview).not.toHaveBeenCalled()
  })

  it('treats 409 REVIEW_ALREADY_REPORTED as done', async () => {
    const user = userEvent.setup()
    const onReported = vi.fn()
    const api = {
      reportReview: vi.fn().mockRejectedValue(apiError(409, 'REVIEW_ALREADY_REPORTED', 'You have already reported this review')),
    }
    renderDialog(api, { onReported })

    await user.selectOptions(screen.getByLabelText(/Reason/), 'SPAM')
    await user.click(screen.getByRole('button', { name: 'Send report' }))

    expect(await screen.findByText('Already reported')).toBeTruthy()
    expect(onReported).toHaveBeenCalledWith('r1')
  })

  it('shows the server message for other errors and keeps the form open', async () => {
    const user = userEvent.setup()
    const onReported = vi.fn()
    const api = {
      reportReview: vi.fn().mockRejectedValue(apiError(409, 'REVIEW_NOT_PUBLISHED', 'Only published reviews can be reported')),
    }
    renderDialog(api, { onReported })

    await user.selectOptions(screen.getByLabelText(/Reason/), 'FAKE')
    await user.click(screen.getByRole('button', { name: 'Send report' }))

    expect((await screen.findByRole('alert')).textContent).toContain('Only published reviews can be reported')
    expect(screen.getByRole('button', { name: 'Send report' })).toBeTruthy()
    expect(onReported).not.toHaveBeenCalled()
  })
})

describe('S10 on the provider My Reviews page', () => {
  const reviews = [
    { id: 'r1', providerId: 'p-1', customerName: 'Amaya Rathnayake', rating: 5, comment: 'Careful job.', status: 'PUBLISHED', providerReply: null, edited: false, createdAt: '2026-11-18T04:00:00Z' },
    { id: 'r4', providerId: 'p-1', customerName: 'Kasun J', rating: 1, comment: 'Spam', status: 'REMOVED', providerReply: null, edited: false, createdAt: '2026-11-10T04:00:00Z' },
  ]
  const summary = { providerId: 'p-1', averageRating: 5, reviewCount: 1, ratingCounts: { 5: 1, 4: 0, 3: 0, 2: 0, 1: 0 } }

  it('shows Report only on published reviews and "Reported" after sending', async () => {
    const user = userEvent.setup()
    const api = {
      getProviderReviews: vi.fn().mockResolvedValue({ reviews, total: reviews.length, complete: true }),
      getRatingSummary: vi.fn().mockResolvedValue(summary),
      replyToReview: vi.fn(),
      reportReview: vi.fn().mockResolvedValue({ id: 'rep-1', status: 'OPEN' }),
    }
    render(
      <MemoryRouter>
        <ProviderReviewsPage api={api} />
      </MemoryRouter>,
    )

    await screen.findByText('Amaya Rathnayake')
    expect(screen.getAllByRole('button', { name: /^Report review by/ })).toHaveLength(1)

    await user.click(screen.getByRole('button', { name: 'Report review by Amaya Rathnayake' }))
    const dialog = await screen.findByRole('dialog')
    await user.selectOptions(within(dialog).getByLabelText(/Reason/), 'OFFENSIVE')
    await user.click(within(dialog).getByRole('button', { name: 'Send report' }))
    expect(await screen.findByText('Report sent')).toBeTruthy()
    await user.click(screen.getByRole('button', { name: 'Close' }))

    await waitFor(() => expect(screen.queryByRole('button', { name: /^Report review by/ })).toBeNull())
    expect(screen.getByText('Reported')).toBeTruthy()
    expect(api.reportReview).toHaveBeenCalledWith('r1', { reason: 'OFFENSIVE', details: '' })
  })
})

describe('S10 mock API', () => {
  beforeEach(() => mockReviewApi.resetMockReviews())

  it('accepts one report per review and rejects a second one with 409', async () => {
    mockReviewApi.seedProviderReview({ id: 'm1', rating: 4, status: 'PUBLISHED', createdAt: '2026-11-18T04:00:00Z' })

    const report = await mockReviewApi.reportReview('m1', { reason: 'SPAM', details: '  ' })
    expect(report).toMatchObject({ reviewId: 'm1', reason: 'SPAM', details: null, status: 'OPEN' })

    await expect(mockReviewApi.reportReview('m1', { reason: 'SPAM' })).rejects.toMatchObject({
      response: { status: 409, data: { error: 'REVIEW_ALREADY_REPORTED' } },
    })
  })
})
