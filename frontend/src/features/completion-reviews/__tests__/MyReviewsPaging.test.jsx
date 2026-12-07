// @vitest-environment jsdom
// My Reviews lists (customer S09 and provider S11) show 5 reviews per page with Previous / page numbers / Next.
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'

import MyReviewsPage from '../pages/MyReviewsPage'
import ProviderReviewsPage from '../pages/ProviderReviewsPage'

afterEach(() => cleanup())

const NOW = new Date('2026-12-01T10:00:00Z')
const minutesAgo = (m) => new Date(NOW.getTime() - m * 60 * 1000).toISOString()

function customerApi(count) {
  const reviews = Array.from({ length: count }, (_, i) => ({
    id: `rv-${i + 1}`,
    bookingId: `bk-${i + 1}`,
    rating: 4,
    comment: `Customer review ${i + 1}`,
    status: 'PUBLISHED',
    providerReply: null,
    edited: false,
    createdAt: minutesAgo(5000 + i),
  }))
  return {
    supportsToReview: true,
    getMyReviews: vi.fn().mockResolvedValue({ reviews, total: count, complete: true }),
    getBookingsToReview: vi.fn().mockResolvedValue([]),
    getBookingSummary: vi.fn().mockResolvedValue(null),
  }
}

function providerApi(count) {
  const reviews = Array.from({ length: count }, (_, i) => ({
    id: `prv-${i + 1}`,
    providerId: 'p-1',
    customerName: `Customer ${i + 1}`,
    rating: i === 7 ? 2 : 5,
    comment: `Provider review ${i + 1}`,
    status: 'PUBLISHED',
    providerReply: i === 7 ? null : { text: 'Thanks!' },
    createdAt: minutesAgo(i + 1),
  }))
  return {
    getProviderReviews: vi.fn().mockResolvedValue({ reviews, total: count, complete: true }),
    getRatingSummary: vi.fn().mockResolvedValue({ providerId: 'p-1', averageRating: 4.8, reviewCount: count, ratingCounts: { 5: count - 1, 2: 1 } }),
  }
}

const shownComments = (prefix) => screen.queryAllByText(new RegExp(`^“?${prefix} \\d+”?$`)).map((el) => el.textContent)

describe('My Reviews – 5 reviews per page', () => {
  it('customer: shows 5 reviews, Next opens the remaining ones', async () => {
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <MyReviewsPage api={customerApi(12)} now={NOW} />
      </MemoryRouter>,
    )

    await screen.findByText('“Customer review 1”')
    expect(shownComments('Customer review')).toHaveLength(5)
    expect(screen.getByRole('button', { name: 'Go to previous page' }).disabled).toBe(true)
    expect(screen.getByRole('button', { name: 'Go to page 3' })).toBeTruthy()

    await user.click(screen.getByRole('button', { name: 'Go to next page' }))
    expect(shownComments('Customer review')[0]).toBe('“Customer review 6”')

    await user.click(screen.getByRole('button', { name: 'Go to page 3' }))
    expect(shownComments('Customer review')).toEqual(['“Customer review 11”', '“Customer review 12”'])
    expect(screen.getByRole('button', { name: 'Go to next page' }).disabled).toBe(true)
  })

  it('customer: no pagination when 5 reviews or fewer', async () => {
    render(
      <MemoryRouter>
        <MyReviewsPage api={customerApi(5)} now={NOW} />
      </MemoryRouter>,
    )

    await screen.findByText('“Customer review 5”')
    expect(screen.queryByRole('navigation', { name: 'Pagination navigation' })).toBeNull()
  })

  it('provider: shows 5 reviews per page and goes back to page 1 when a filter changes', async () => {
    const user = userEvent.setup()
    render(
      <MemoryRouter>
        <ProviderReviewsPage api={providerApi(11)} />
      </MemoryRouter>,
    )

    await screen.findByText('Provider review 1')
    expect(shownComments('Provider review')).toHaveLength(5)

    await user.click(screen.getByRole('button', { name: 'Go to next page' }))
    expect(shownComments('Provider review')[0]).toBe('Provider review 6')
    expect(screen.getByRole('button', { name: 'Go to page 2' }).getAttribute('aria-current')).toBe('page')

    await user.click(screen.getByRole('button', { name: 'Not replied' }))
    expect(shownComments('Provider review')).toEqual(['Provider review 8'])
    expect(screen.queryByRole('navigation', { name: 'Pagination navigation' })).toBeNull()

    await user.click(screen.getByRole('button', { name: 'Not replied' }))
    expect(shownComments('Provider review')[0]).toBe('Provider review 1')
  })
})
