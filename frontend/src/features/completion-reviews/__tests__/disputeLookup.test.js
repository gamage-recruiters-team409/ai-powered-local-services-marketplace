// WP08 → WP09: the completion card finds the booking's decided dispute with the existing dispute API,
// so "Open appeal" is shown while the appeal window is open.
import { describe, expect, it, vi } from 'vitest'

const disputes = vi.hoisted(() => ({ fetchMyDisputes: vi.fn(), fetchDispute: vi.fn() }))
vi.mock('../../disputes/services/disputesApi', () => disputes)

import { findDecidedDispute, findOpenDispute } from '../api/disputeLookup'

describe('findDecidedDispute', () => {
  it('returns the latest decided dispute of the booking with the decision and whether an appeal is possible', async () => {
    disputes.fetchMyDisputes.mockResolvedValue({
      content: [
        { id: 'd-old', bookingId: 'bk-1', updatedAt: '2026-12-01T00:00:00Z' },
        { id: 'd-new', bookingId: 'bk-1', updatedAt: '2026-12-05T00:00:00Z' },
        { id: 'd-x', bookingId: 'bk-2', updatedAt: '2026-12-06T00:00:00Z' },
      ],
    })
    disputes.fetchDispute.mockResolvedValue({
      id: 'd-new', status: 'RESOLVED', appealEligible: true, appealDeadline: '2026-12-07T00:00:00Z',
      outcome: { action: 'REFUND_PARTIAL', customerRefundPercent: 40, decidedAt: '2026-12-05T00:00:00Z' },
    })

    const result = await findDecidedDispute('bk-1')

    expect(disputes.fetchMyDisputes).toHaveBeenCalledWith(
      { statuses: ['RESOLVED', 'APPEALED', 'RESOLVED_FINAL'], page: 0, size: 100 }, undefined)
    expect(disputes.fetchDispute).toHaveBeenCalledWith('d-new', undefined)
    expect(result).toMatchObject({
      id: 'd-new', status: 'RESOLVED', disputeStatus: 'RESOLVED', resolvedAt: '2026-12-05T00:00:00Z', canAppeal: true,
    })
    expect(result.outcome).toMatch(/40%/)
  })

  it('returns null without a decided dispute for the booking or when the dispute service fails', async () => {
    disputes.fetchMyDisputes.mockResolvedValue({ content: [{ id: 'd-x', bookingId: 'bk-2' }] })
    expect(await findDecidedDispute('bk-1')).toBeNull()

    disputes.fetchMyDisputes.mockRejectedValue(new Error('offline'))
    expect(await findDecidedDispute('bk-1')).toBeNull()
  })

  it('findOpenDispute returns the booking\'s open dispute (before a decision) or null', async () => {
    disputes.fetchMyDisputes.mockResolvedValue({
      content: [{ id: 'd-9', bookingId: 'bk-1', status: 'AWAITING_RESPONSE', updatedAt: '2026-12-06T00:00:00Z' }],
    })
    expect(await findOpenDispute('bk-1')).toEqual({ id: 'd-9', status: 'OPEN', disputeStatus: 'AWAITING_RESPONSE' })
    expect(disputes.fetchMyDisputes).toHaveBeenLastCalledWith(
      { statuses: ['OPEN', 'AWAITING_RESPONSE', 'UNDER_REVIEW'], page: 0, size: 100 }, undefined)
    expect(await findOpenDispute('bk-2')).toBeNull()
  })
})
