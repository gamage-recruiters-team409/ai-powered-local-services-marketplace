// WP09 (FR-ADM-005): reporting a review posts to the WP09 reporting endpoint so a PENDING moderation case is
// created and surfaces in the moderation Reported-content queue + dashboard counts — not to the old WP08 path.
import { afterEach, describe, expect, it, vi } from 'vitest'

const http = vi.hoisted(() => ({ post: null }))

vi.mock('axios', () => ({
  default: {
    create: () => ({
      post: (...args) => http.post(...args),
      get: () => Promise.resolve({ data: {} }),
      interceptors: { request: { use: () => {} } },
    }),
  },
}))

import { reportReview } from '../api/reviewApi'

afterEach(() => {
  vi.clearAllMocks()
})

describe('reportReview → POST /reports (WP09 moderation case)', () => {
  it('posts contentType REVIEW with the content ref, reason and trimmed note', async () => {
    const ack = { reportId: 'case-9', status: 'PENDING', createdAt: '2026-12-01T10:00:00Z' }
    http.post = vi.fn().mockResolvedValue({ data: ack })

    const result = await reportReview('r1', { reason: 'CONTACT_DETAILS', details: '  shared a phone number  ' })

    expect(http.post).toHaveBeenCalledWith('/reports', {
      contentType: 'REVIEW',
      contentRef: 'r1',
      reason: 'CONTACT_DETAILS',
      reporterNote: 'shared a phone number',
    })
    expect(result).toEqual(ack)
  })

  it('omits reporterNote when no details are given', async () => {
    http.post = vi.fn().mockResolvedValue({ data: {} })

    await reportReview('r2', { reason: 'SPAM' })

    expect(http.post).toHaveBeenCalledWith('/reports', {
      contentType: 'REVIEW',
      contentRef: 'r2',
      reason: 'SPAM',
    })
  })
})
