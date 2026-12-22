// @vitest-environment jsdom
// F2 (PR #74): ServiceCompletionCard must follow the booking page (WP05) without the page remounting it:
// external status changes and booking switches start a fresh section; its own actions keep the current one;
// late responses from a replaced section must not affect the new booking.
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'

const api = vi.hoisted(() => ({}))

vi.mock('../api', () => ({
  completionApi: api,
  completionErrorMessage: () => 'Something went wrong. Please try again.',
}))

import ServiceCompletionCard from '../components/ServiceCompletionCard'

vi.setConfig({ testTimeout: 20000 })

beforeAll(() => {
  if (!HTMLDialogElement.prototype.showModal) {
    HTMLDialogElement.prototype.showModal = function showModal() { this.setAttribute('open', '') }
  }
  if (!HTMLDialogElement.prototype.close) {
    HTMLDialogElement.prototype.close = function close() { this.removeAttribute('open') }
  }
})

// Start Service is only enabled during the booked slot, so the slot is around the real current time
const SLOT = {
  slotStart: new Date(Date.now() - 30 * 60 * 1000).toISOString(),
  slotEnd: new Date(Date.now() + 90 * 60 * 1000).toISOString(),
}
const pendingOf = (bookingId, note) => ({
  id: `c-${bookingId}`, bookingId, startedAt: '2026-11-11T04:35:00Z', photoUrls: [],
  completionNote: note, markedCompletedAt: new Date().toISOString(),
})

/** A promise the test resolves later (a response that arrives late). */
function deferred() {
  let resolve
  const promise = new Promise((r) => {
    resolve = r
  })
  return { promise, resolve }
}

beforeEach(() => {
  for (const key of Object.keys(api)) delete api[key]
  Object.assign(api, {
    supportsCompletionPhotos: false,
    supportsEvidence: false,
    getCompletion: vi.fn(),
    startService: vi.fn(),
    markCompleted: vi.fn(),
    confirmCompletion: vi.fn(),
    raiseIssue: vi.fn(),
    reportNoShow: vi.fn(),
  })
})

afterEach(() => cleanup())

function renderCard(props) {
  const view = render(
    <MemoryRouter>
      <ServiceCompletionCard {...SLOT} {...props} />
    </MemoryRouter>,
  )
  return {
    ...view,
    update: (next) =>
      view.rerender(
        <MemoryRouter>
          <ServiceCompletionCard {...SLOT} {...next} />
        </MemoryRouter>,
      ),
  }
}

describe('F2 – ServiceCompletionCard follows the booking page', () => {
  it('provider: an external CONFIRMED → COMPLETION_PENDING change shows the new state and loads the completion', async () => {
    api.getCompletion.mockResolvedValue(pendingOf('bk-1', 'Done by the provider app.'))
    const { update } = renderCard({ bookingId: 'bk-1', status: 'CONFIRMED', role: 'PROVIDER' })

    expect(screen.getByRole('button', { name: 'Start Service' })).toBeTruthy()
    expect(api.getCompletion).not.toHaveBeenCalled()

    update({ bookingId: 'bk-1', status: 'COMPLETION_PENDING', role: 'PROVIDER' })

    expect(await screen.findByText(/to confirm/)).toBeTruthy()
    expect(screen.getByText('“Done by the provider app.”')).toBeTruthy()
    expect(screen.queryByRole('button', { name: 'Start Service' })).toBeNull()
    expect(api.getCompletion).toHaveBeenCalledWith('bk-1')
  })

  it('customer: an external CONFIRMED → COMPLETION_PENDING change shows Confirm and Raise issue', async () => {
    api.getCompletion.mockResolvedValue(pendingOf('bk-1', 'All rooms cleaned.'))
    const { update } = renderCard({ bookingId: 'bk-1', status: 'CONFIRMED', role: 'CUSTOMER' })

    update({ bookingId: 'bk-1', status: 'COMPLETION_PENDING', role: 'CUSTOMER' })

    expect(await screen.findByRole('button', { name: /Confirm Completion/ })).toBeTruthy()
    expect(screen.getByRole('button', { name: /Raise Issue/ })).toBeTruthy()
    expect(api.getCompletion).toHaveBeenCalledWith('bk-1')
  })

  it('switching to another booking loads that booking and ignores the late response of the previous one', async () => {
    const late = deferred()
    api.getCompletion.mockImplementation((id) =>
      id === 'bk-1' ? late.promise : Promise.resolve(pendingOf('bk-2', 'Second booking note.')),
    )
    const { update } = renderCard({ bookingId: 'bk-1', status: 'COMPLETION_PENDING', role: 'PROVIDER' })

    update({ bookingId: 'bk-2', status: 'COMPLETION_PENDING', role: 'PROVIDER' })
    expect(await screen.findByText('“Second booking note.”')).toBeTruthy()

    late.resolve(pendingOf('bk-1', 'First booking note.'))
    await new Promise((r) => setTimeout(r, 20))

    expect(screen.queryByText('“First booking note.”')).toBeNull()
    expect(screen.getByText('“Second booking note.”')).toBeTruthy()
    expect(api.getCompletion).toHaveBeenCalledWith('bk-2')
  })

  it('a late action result from the previous booking does not report a status for the new booking', async () => {
    const user = userEvent.setup()
    const lateStart = deferred()
    api.startService.mockReturnValue(lateStart.promise)
    const onStatusChange = vi.fn()
    const { update } = renderCard({ bookingId: 'bk-1', status: 'CONFIRMED', role: 'PROVIDER', onStatusChange })

    await user.click(screen.getByRole('button', { name: 'Start Service' }))
    await user.click(screen.getAllByRole('button', { name: 'Start Service' }).at(-1))
    await waitFor(() => expect(api.startService).toHaveBeenCalledWith('bk-1'))

    update({ bookingId: 'bk-2', status: 'CONFIRMED', role: 'PROVIDER', onStatusChange })
    lateStart.resolve({ id: 'c-bk-1', bookingId: 'bk-1', startedAt: '2026-11-11T04:35:00Z' })
    await new Promise((r) => setTimeout(r, 20))

    expect(onStatusChange).not.toHaveBeenCalled()
    expect(screen.getByRole('button', { name: 'Start Service' })).toBeTruthy()
    expect(screen.queryByText(/Service started at/)).toBeNull()
  })

  it('its own action keeps the section when the page passes the new status back (no reload, message stays)', async () => {
    const user = userEvent.setup()
    api.startService.mockResolvedValue({ id: 'c-bk-1', bookingId: 'bk-1', startedAt: '2026-11-11T04:35:00Z' })
    let page
    const onStatusChange = vi.fn((status) => page.update({ bookingId: 'bk-1', status, role: 'PROVIDER', onStatusChange }))
    page = renderCard({ bookingId: 'bk-1', status: 'CONFIRMED', role: 'PROVIDER', onStatusChange })

    await user.click(screen.getByRole('button', { name: 'Start Service' }))
    await user.click(screen.getAllByRole('button', { name: 'Start Service' }).at(-1))

    expect(await screen.findByText(/Service started at/)).toBeTruthy()
    expect(onStatusChange).toHaveBeenCalledWith('IN_PROGRESS')
    expect(api.getCompletion).not.toHaveBeenCalled() // not restarted
    expect(screen.getByRole('button', { name: 'Mark Completed' })).toBeTruthy()
  })
})
