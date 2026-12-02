// @vitest-environment jsdom
// S02 photo capability: an API without photo support hides the picker and completes with the note only
// (PR #74 F1); the real API now supports photos (upload endpoint) and the mock keeps the full flow.
import { afterEach, beforeAll, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'

import * as realCompletionApi from '../api/completionApi'
import * as mockCompletionApi from '../api/completionApi.mock'
import ServiceCompletionSection from '../components/ServiceCompletionSection'

vi.setConfig({ testTimeout: 20000 })

beforeAll(() => {
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', '') }
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open') }
  }
})

afterEach(() => cleanup())

const NOW = new Date('2026-11-11T05:00:00Z')
const booking = {
  id: 'b-1', ref: 'BK-2041', title: 'Home cleaning', customerName: 'Nimal Perera',
  slotStart: '2026-11-11T04:30:00Z', slotEnd: '2026-11-11T06:30:00Z', status: 'IN_PROGRESS',
}
const started = { id: 'c-1', bookingId: 'b-1', startedAt: '2026-11-11T04:35:00Z', photoUrls: [] }
const marked = { ...started, completionNote: 'Cleaned 3 rooms.', markedCompletedAt: '2026-11-11T05:00:00Z' }

/** An API without photo upload (it throws if it is ever called). */
function liveLikeApi() {
  return {
    supportsCompletionPhotos: false,
    getCompletion: vi.fn().mockResolvedValue(started),
    markCompleted: vi.fn().mockResolvedValue(marked),
    uploadCompletionPhoto: vi.fn().mockRejectedValue(new Error('Photo upload is not available yet')),
  }
}

describe('F1 – completion photo capability', () => {
  it('the real API and the mock API both offer completion photos', () => {
    expect(realCompletionApi.supportsCompletionPhotos).toBe(true)
    expect(mockCompletionApi.supportsCompletionPhotos).toBe(true)
  })

  it('an API without photo support: S02 has no photo picker and completes with the note only', async () => {
    const user = userEvent.setup()
    const api = liveLikeApi()
    const onStatus = vi.fn()
    render(<ServiceCompletionSection booking={booking} api={api} now={NOW} onBookingStatusChange={onStatus} />)

    await user.click(await screen.findByRole('button', { name: 'Mark Completed' }))
    expect(screen.queryByTestId('sc-photo-input')).toBeNull()
    expect(screen.queryByText('Photos')).toBeNull()

    await user.type(screen.getByPlaceholderText('Describe the work you completed...'), 'Cleaned 3 rooms.')
    await user.click(screen.getAllByRole('button', { name: 'Mark Completed' }).at(-1))

    await waitFor(() =>
      expect(api.markCompleted).toHaveBeenCalledWith('b-1', { completionNote: 'Cleaned 3 rooms.', photoUrls: [] }),
    )
    expect(api.uploadCompletionPhoto).not.toHaveBeenCalled()
    expect(onStatus).toHaveBeenCalledWith('COMPLETION_PENDING')
    expect(await screen.findByText(/Waiting for Nimal P\. to confirm/)).toBeTruthy()
  })

  it('an API without photo support: completes without a note and without photos', async () => {
    const user = userEvent.setup()
    const api = liveLikeApi()
    render(<ServiceCompletionSection booking={booking} api={api} now={NOW} />)

    await user.click(await screen.findByRole('button', { name: 'Mark Completed' }))
    await user.click(screen.getAllByRole('button', { name: 'Mark Completed' }).at(-1))

    await waitFor(() => expect(api.markCompleted).toHaveBeenCalledWith('b-1', { completionNote: null, photoUrls: [] }))
    expect(api.uploadCompletionPhoto).not.toHaveBeenCalled()
  })

  it('an API with photo support: the photo picker is offered', async () => {
    const user = userEvent.setup()
    const api = { ...liveLikeApi(), supportsCompletionPhotos: true }
    render(<ServiceCompletionSection booking={booking} api={api} now={NOW} />)

    await user.click(await screen.findByRole('button', { name: 'Mark Completed' }))
    expect(screen.getByTestId('sc-photo-input')).toBeTruthy()
  })
})
