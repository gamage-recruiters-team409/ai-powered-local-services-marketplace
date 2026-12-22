// @vitest-environment jsdom
// F3 (PR #74): review lists are read page by page with the backend page size, so nothing is cut off:
// an unanswered provider review and a customer review beyond the first page are found and counted.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes } from 'react-router-dom'

const http = vi.hoisted(() => ({ get: null }))

vi.mock('axios', () => ({
  default: {
    create: () => ({
      get: (...args) => http.get(...args),
      interceptors: { request: { use: () => {} } },
    }),
  },
}))

import * as realReviewApi from '../api/reviewApi'
import EditReviewPage from '../pages/EditReviewPage'
import ProviderReviewsPage from '../pages/ProviderReviewsPage'
import { MAX_REVIEW_PAGES, REVIEW_PAGE_SIZE, collectReviewPages, pageOf } from '../utils/reviewPaging'

vi.setConfig({ testTimeout: 20000 })

afterEach(() => cleanup())

const NOW = new Date('2026-11-30T10:00:00Z')
const minutesAgo = (m) => new Date(NOW.getTime() - m * 60 * 1000).toISOString()

/** 120 replied provider reviews, newest first, with one unanswered 2★ review on page 3. */
function providerReviews() {
  return Array.from({ length: 120 }, (_, i) => ({
    id: `prv-${i + 1}`,
    providerId: 'p-1',
    customerName: `Customer ${i + 1}`,
    rating: i === 104 ? 2 : 5,
    comment: i === 104 ? 'Balcony was not cleaned.' : 'Great work.',
    status: 'PUBLISHED',
    providerReply: i === 104 ? null : { text: 'Thank you!' },
    createdAt: minutesAgo(i + 1),
  }))
}

/** 60 customer reviews, newest first; rv-58 (page 2) can still be edited. */
function customerReviews() {
  return Array.from({ length: 60 }, (_, i) => ({
    id: `rv-${i + 1}`,
    bookingId: `bk-${i + 1}`,
    rating: 4,
    comment: i === 57 ? 'Older review on page two.' : 'Fine.',
    status: 'PUBLISHED',
    providerReply: null,
    edited: false,
    createdAt: i === 57 ? minutesAgo(30) : minutesAgo(i + 1),
  }))
}

/** Backend-like GET: ReviewPageResponse for the requested page and size (max 50). */
function backend(listByPath) {
  return vi.fn(async (path, { params }) => {
    expect(params.size).toBeLessThanOrEqual(50)
    return { data: pageOf(listByPath[path], params.page, Math.min(params.size, 50)) }
  })
}

describe('F3 – collectReviewPages', () => {
  it('reads every page with the backend page size and keeps a moved review only once', async () => {
    const all = providerReviews()
    const fetchPage = vi.fn(async (page, size) => {
      const result = pageOf(all, page, size)
      if (page === 0) {
        return result
      }
      // A new review arrived after page 0 was read: page 1 starts with the last review of page 0 again.
      const content = page === 1 ? [all[49], ...result.content.slice(0, size - 1)] : result.content
      return { ...result, content, totalElements: 121 }
    })

    const { reviews, total, complete } = await collectReviewPages(fetchPage)

    expect(fetchPage.mock.calls).toEqual([[0, REVIEW_PAGE_SIZE], [1, REVIEW_PAGE_SIZE], [2, REVIEW_PAGE_SIZE]])
    expect(new Set(reviews.map((r) => r.id)).size).toBe(reviews.length)
    expect(total).toBe(121)
    expect(complete).toBe(true)
  })

  it('stops at the safety limit and says the list is partial', async () => {
    const big = Array.from({ length: (MAX_REVIEW_PAGES + 2) * 50 }, (_, i) => ({ id: `r-${i}` }))
    const fetchPage = vi.fn(async (page, size) => pageOf(big, page, size))

    const result = await collectReviewPages(fetchPage)

    expect(fetchPage).toHaveBeenCalledTimes(MAX_REVIEW_PAGES)
    expect(result.reviews).toHaveLength(MAX_REVIEW_PAGES * 50)
    expect(result.total).toBe(big.length)
    expect(result.complete).toBe(false)
  })
})

describe('F3 – real review API keeps the backend pagination contract', () => {
  it('getProviderReviews requests page 0, 1, 2 with size 50 and returns all 120 reviews', async () => {
    http.get = backend({ '/providers/me/reviews': providerReviews() })

    const { reviews, total, complete } = await realReviewApi.getProviderReviews()

    expect(http.get.mock.calls.map(([path, { params }]) => [path, params])).toEqual([
      ['/providers/me/reviews', { page: 0, size: 50 }],
      ['/providers/me/reviews', { page: 1, size: 50 }],
      ['/providers/me/reviews', { page: 2, size: 50 }],
    ])
    expect(reviews).toHaveLength(120)
    expect(total).toBe(120)
    expect(complete).toBe(true)
  })

  it('getMyReviews returns the customer reviews of every page', async () => {
    http.get = backend({ '/reviews/me': customerReviews() })

    const { reviews } = await realReviewApi.getMyReviews()

    expect(reviews.map((r) => r.id)).toContain('rv-58')
    expect(reviews).toHaveLength(60)
  })
})

describe('F3 – pages use the whole collection', () => {
  it('S11: "Not replied" counts and filters the unanswered review on page 3', async () => {
    const user = userEvent.setup()
    http.get = backend({ '/providers/me/reviews': providerReviews() })
    const api = {
      ...realReviewApi,
      getRatingSummary: vi.fn().mockResolvedValue({ providerId: 'p-1', averageRating: 5, reviewCount: 120, ratingCounts: { 5: 119, 2: 1 } }),
    }
    render(
      <MemoryRouter>
        <ProviderReviewsPage api={api} />
      </MemoryRouter>,
    )

    const notReplied = (await screen.findByText('Not replied', { selector: '.rv-stat-label' })).closest('.rv-stat')
    expect(within(notReplied).getByText('1')).toBeTruthy()

    await user.click(screen.getByRole('button', { name: 'Not replied' }))
    expect(screen.getByText('Balcony was not cleaned.')).toBeTruthy()
    expect(screen.getAllByText(/Customer \d+/)).toHaveLength(1)
    expect(screen.queryByRole('note')).toBeNull() // complete list: no partial-list note
  })

  it('S08: a direct visit opens a review that is on page 2', async () => {
    http.get = backend({ '/reviews/me': customerReviews() })
    const api = { ...realReviewApi, getBookingSummary: vi.fn().mockResolvedValue(null) }
    render(
      <MemoryRouter initialEntries={['/customer/reviews/rv-58/edit']}>
        <Routes>
          <Route path="/customer/reviews/:reviewId/edit" element={<EditReviewPage api={api} now={NOW} />} />
        </Routes>
      </MemoryRouter>,
    )

    expect(await screen.findByDisplayValue('Older review on page two.')).toBeTruthy()
    expect(screen.queryByText('This review could not be found.')).toBeNull()
    await waitFor(() => expect(http.get).toHaveBeenCalledWith('/reviews/me', { params: { page: 1, size: 50 } }))
  })

  it('S11: says the counts cover the latest reviews only when the safety limit is reached', async () => {
    const api = {
      getProviderReviews: vi.fn().mockResolvedValue({ reviews: providerReviews(), total: 1500, complete: false }),
      getRatingSummary: vi.fn().mockResolvedValue({ providerId: 'p-1', averageRating: 4.9, reviewCount: 1500, ratingCounts: { 5: 1500 } }),
    }
    render(
      <MemoryRouter>
        <ProviderReviewsPage api={api} />
      </MemoryRouter>,
    )

    expect(await screen.findByRole('note')).toBeTruthy()
    expect(screen.getByText(/cover your latest 120 of 1500 reviews/)).toBeTruthy()
    expect(screen.getByText('In your latest 120 reviews')).toBeTruthy()
  })
})
