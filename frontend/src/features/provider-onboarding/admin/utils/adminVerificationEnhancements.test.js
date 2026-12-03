import { describe, expect, it } from 'vitest'

import {
  REVIEW_STATUSES,
  countReviewStatuses,
  filterAndSortReviewQueue,
} from './adminVerificationQueueUtils'

describe('Admin verification queue enhancement', () => {
  const records = [
    { providerId: 'a', displayName: 'Alpha', status: 'APPROVED' },
    { providerId: 'b', displayName: 'Bravo', status: 'REJECTED' },
    { providerId: 'c', displayName: 'Charlie', status: 'APPROVED' },
    { providerId: 'd', displayName: 'Delta', status: 'SUBMITTED' },
  ]

  it('counts actual approved verifications independently of the current UI filter', () => {
    expect(countReviewStatuses(records).APPROVED).toBe(2)
  })

  it('includes rejected cases in the supported review queue statuses', () => {
    expect(REVIEW_STATUSES).toContain('REJECTED')
  })

  it('filters rejected cases without changing other queue statuses', () => {
    const result = filterAndSortReviewQueue(records, { status: 'REJECTED' })
    expect(result.map((record) => record.providerId)).toEqual(['b'])
  })
})
