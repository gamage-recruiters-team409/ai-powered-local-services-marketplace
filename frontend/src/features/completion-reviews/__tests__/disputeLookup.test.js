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

// TL F4: the lookup reads every page of the dispute list, so a dispute beyond the first page is found
describe('dispute lookup across pages', () => {
  const pageOf = (content, page, totalPages) => ({ content, page, size: 2, totalElements: totalPages * 2, totalPages })
  const others = (page) => [
    { id: `o-${page}-1`, bookingId: 'bk-other', updatedAt: '2026-12-06T00:00:00Z' },
    { id: `o-${page}-2`, bookingId: 'bk-other', updatedAt: '2026-12-06T00:00:00Z' },
  ]

  it('open dispute on page 3 (server page size smaller than requested): View dispute is found', async () => {
    disputes.fetchMyDisputes.mockReset()
    disputes.fetchMyDisputes
      .mockResolvedValueOnce(pageOf(others(0), 0, 3))
      .mockResolvedValueOnce(pageOf(others(1), 1, 3))
      .mockResolvedValueOnce(pageOf([{ id: 'd-late', bookingId: 'bk-1', status: 'UNDER_REVIEW' }], 2, 3))
    const controller = new AbortController()

    expect(await findOpenDispute('bk-1', controller.signal))
      .toEqual({ id: 'd-late', status: 'OPEN', disputeStatus: 'UNDER_REVIEW' })
    expect(disputes.fetchMyDisputes.mock.calls.map(([query]) => query.page)).toEqual([0, 1, 2])
    // The cancellation signal is passed to every page request
    disputes.fetchMyDisputes.mock.calls.forEach(([, signal]) => expect(signal).toBe(controller.signal))
  })

  it('decided dispute on page 2: Open appeal eligibility comes from that dispute', async () => {
    disputes.fetchMyDisputes.mockReset()
    disputes.fetchDispute.mockReset()
    disputes.fetchMyDisputes
      .mockResolvedValueOnce(pageOf(others(0), 0, 2))
      .mockResolvedValueOnce(pageOf([{ id: 'd-2', bookingId: 'bk-1', updatedAt: '2026-12-04T00:00:00Z' }], 1, 2))
    disputes.fetchDispute.mockResolvedValue({
      id: 'd-2', status: 'RESOLVED', appealEligible: true, outcome: { action: 'NO_REFUND', decidedAt: '2026-12-04T00:00:00Z' },
    })

    const result = await findDecidedDispute('bk-1')

    expect(disputes.fetchMyDisputes).toHaveBeenCalledTimes(2)
    expect(disputes.fetchDispute).toHaveBeenCalledWith('d-2', undefined)
    expect(result).toMatchObject({ id: 'd-2', status: 'RESOLVED', canAppeal: true })
  })

  it('keeps the newest matching dispute when the booking has disputes on several pages', async () => {
    disputes.fetchMyDisputes.mockReset()
    disputes.fetchMyDisputes
      .mockResolvedValueOnce(pageOf([{ id: 'd-a', bookingId: 'bk-1', status: 'OPEN', updatedAt: '2026-12-01T00:00:00Z' }], 0, 2))
      .mockResolvedValueOnce(pageOf([{ id: 'd-b', bookingId: 'bk-1', status: 'OPEN', updatedAt: '2026-12-03T00:00:00Z' }], 1, 2))

    expect((await findOpenDispute('bk-1')).id).toBe('d-b')
  })

  it('a cancelled or failed page request gives no dispute (never a partial answer from earlier pages)', async () => {
    disputes.fetchMyDisputes.mockReset()
    disputes.fetchMyDisputes
      .mockResolvedValueOnce(pageOf([{ id: 'd-a', bookingId: 'bk-1', status: 'OPEN' }], 0, 2))
      .mockRejectedValueOnce(Object.assign(new Error('canceled'), { name: 'CanceledError' }))

    expect(await findOpenDispute('bk-1')).toBeNull()
  })
})
