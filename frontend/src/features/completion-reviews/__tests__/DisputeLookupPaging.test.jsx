// @vitest-environment jsdom
// TL F4: the completion card finds the booking's dispute even when it is not on the first page of the dispute list:
// "View dispute" (provider, DISPUTED) and "Open appeal" eligibility (customer, decided dispute).
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'

const calls = vi.hoisted(() => ({ customer: [], provider: [] }))
const disputes = vi.hoisted(() => ({ fetchMyDisputes: vi.fn(), fetchDispute: vi.fn() }))

vi.mock('../../disputes/services/disputesApi', () => disputes)
vi.mock('../components/CustomerCompletionSection', () => ({
  default: (props) => {
    calls.customer.push(props)
    return <div>customer-card</div>
  },
}))
vi.mock('../components/ServiceCompletionSection', () => ({
  default: (props) => {
    calls.provider.push(props)
    return <div>provider-card</div>
  },
}))

import { ServiceCompletionCard } from '..'

afterEach(() => {
  cleanup()
  calls.customer.length = 0
  calls.provider.length = 0
  disputes.fetchMyDisputes.mockReset()
  disputes.fetchDispute.mockReset()
})

const otherDisputes = (page) => ({
  content: [
    { id: `o-${page}-1`, bookingId: 'bk-other', updatedAt: '2026-12-06T00:00:00Z' },
    { id: `o-${page}-2`, bookingId: 'bk-other', updatedAt: '2026-12-06T00:00:00Z' },
  ],
  page,
  size: 2,
  totalElements: 5,
  totalPages: 3,
})

const renderCard = (props) =>
  render(
    <MemoryRouter>
      <ServiceCompletionCard bookingId="bk-1" slotStart="2026-11-21T04:00:00Z" {...props} />
    </MemoryRouter>,
  )

describe('Completion card – dispute beyond the first page (TL F4)', () => {
  it('provider, DISPUTED: the open dispute on page 3 gives "View dispute"', async () => {
    disputes.fetchMyDisputes
      .mockResolvedValueOnce(otherDisputes(0))
      .mockResolvedValueOnce(otherDisputes(1))
      .mockResolvedValueOnce({ content: [{ id: 'd-late', bookingId: 'bk-1', status: 'AWAITING_RESPONSE' }], page: 2, size: 2, totalElements: 5, totalPages: 3 })

    renderCard({ status: 'DISPUTED', role: 'PROVIDER' })

    await waitFor(() => expect(calls.provider.at(-1).dispute?.id).toBe('d-late'))
    expect(calls.provider.at(-1).dispute.url).toBe('/provider/disputes/d-late')
    expect(disputes.fetchMyDisputes).toHaveBeenCalledTimes(3)
  })

  it('customer, COMPLETED: the decided dispute on page 2 gives "Open appeal" while the appeal window is open', async () => {
    disputes.fetchMyDisputes
      .mockResolvedValueOnce({ ...otherDisputes(0), totalPages: 2 })
      .mockResolvedValueOnce({ content: [{ id: 'd-2', bookingId: 'bk-1', updatedAt: '2026-12-04T00:00:00Z' }], page: 1, size: 2, totalElements: 3, totalPages: 2 })
    disputes.fetchDispute.mockResolvedValue({
      id: 'd-2', status: 'RESOLVED', appealEligible: true, appealDeadline: '2026-12-10T00:00:00Z',
      outcome: { action: 'NO_REFUND', decidedAt: '2026-12-04T00:00:00Z' },
    })

    renderCard({ status: 'COMPLETED', role: 'CUSTOMER' })

    await waitFor(() => expect(calls.customer.at(-1).dispute?.id).toBe('d-2'))
    expect(calls.customer.at(-1).dispute).toMatchObject({ status: 'RESOLVED', canAppeal: true })
  })
})
