// @vitest-environment jsdom

import { screen, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import ModeratorDashboardPage from '../pages/ModeratorDashboardPage'
import { getDashboard } from '../services/moderationService'
import { dashboardData, renderModeration } from '../testing/renderModeration'

vi.mock('../services/moderationService', () => ({
  getDashboard: vi.fn(),
  isRequestCancelled: () => false,
}))

beforeEach(() => {
  getDashboard.mockReset().mockResolvedValue(dashboardData())
})

afterEach(() => vi.restoreAllMocks())

describe('Moderator dashboard', () => {
  it('renders the four real stat counts', async () => {
    renderModeration(ModeratorDashboardPage)
    await screen.findByText('12')
    const values = Array.from(document.querySelectorAll('[class*="statValue"]')).map((el) => el.textContent)
    expect(values).toEqual(expect.arrayContaining(['12', '5', '9', '4']))
    expect(screen.getByText('Pending reports')).toBeTruthy()
    expect(screen.getByText('Flagged by AI')).toBeTruthy()
    expect(screen.getByText('Hidden this week')).toBeTruthy()
    expect(screen.getByText('Rejected this week')).toBeTruthy()
  })

  it('renders the per-day trend and by-reason donut charts as SVG', async () => {
    renderModeration(ModeratorDashboardPage)
    await screen.findByText('12')
    const trend = document.querySelector('[aria-labelledby="dash-trend"]')
    const reason = document.querySelector('[aria-labelledby="dash-reason"]')
    expect(trend.querySelector('svg')).toBeTruthy()
    expect(reason.querySelector('svg')).toBeTruthy()
    expect(within(reason).getAllByText('Abusive language').length).toBeGreaterThan(0)
  })

  it('lists latest pending reports with a Review link to the detail page', async () => {
    renderModeration(ModeratorDashboardPage, { path: '/admin/moderator' })
    await screen.findByText('12')
    const review = screen.getByRole('link', { name: /Review/ })
    expect(review.getAttribute('href')).toContain('/admin/moderator/moderation/reported-content/case-1')
  })

  it('keeps the advisory banner about AI being advisory', async () => {
    renderModeration(ModeratorDashboardPage)
    await screen.findByText('12')
    expect(screen.getByText(/A Moderator makes the final decision/)).toBeTruthy()
  })

  it('shows an error state when the dashboard fails to load', async () => {
    getDashboard.mockRejectedValueOnce(
      Object.assign(new Error('fail'), { response: { status: 500, data: { message: 'Server error' } } }),
    )
    renderModeration(ModeratorDashboardPage)
    expect(await screen.findByText(/could not be loaded/i)).toBeTruthy()
  })
})
