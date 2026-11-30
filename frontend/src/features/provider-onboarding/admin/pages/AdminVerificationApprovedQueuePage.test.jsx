/**
 * @vitest-environment jsdom
 */

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'

import AdminVerificationQueuePage from './AdminVerificationQueuePage'
import { getAdminVerificationReviewQueue } from '../../services/adminVerificationApi'
import { getProviderCategories } from '../../services/providerProfileApi'

vi.mock('../../../disputes-admin/access/useAdminAccess', () => ({
  useAreaAccess: () => ({ canEdit: true }),
}))

vi.mock('../../services/adminVerificationApi', () => ({
  getAdminVerificationReviewQueue: vi.fn(),
}))

vi.mock('../../services/providerProfileApi', () => ({
  getProviderCategories: vi.fn(),
}))

const testRecords = [
  {
    providerId: 'approved-provider',
    displayName: 'Approved Provider',
    email: 'approved@example.test',
    providerType: 'INDIVIDUAL',
    status: 'APPROVED',
    submittedAt: '2026-10-21T10:00:00Z',
    categoryIds: [],
  },
  {
    providerId: 'submitted-provider',
    displayName: 'Submitted Provider',
    email: 'submitted@example.test',
    providerType: 'BUSINESS',
    status: 'SUBMITTED',
    submittedAt: '2026-10-22T10:00:00Z',
    categoryIds: [],
  },
]

describe('WP02 Approved verifications remain visible in Admin queue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    getAdminVerificationReviewQueue.mockResolvedValue(testRecords)
    getProviderCategories.mockResolvedValue([])
  })

  it('shows Approved with View action, not Continue review', async () => {
    render(
      <MemoryRouter initialEntries={['/admin/admin/provider-verification']}>
        <AdminVerificationQueuePage />
      </MemoryRouter>,
    )

    const provider = await screen.findByText('Approved Provider')
    const row = provider.closest('tr')

    expect(row).toBeTruthy()
    expect(within(row).getByText('Approved')).toBeTruthy()
    expect(within(row).getByRole('button', { name: 'View' })).toBeTruthy()
    expect(within(row).queryByRole('button', { name: 'Continue review' })).toBeNull()

    expect(screen.getByTestId('summary-submitted').textContent).toContain('1')
    expect(screen.getByTestId('summary-under_review').textContent).toContain('0')
  })

  it('filters for Approved while keeping other statuses available', async () => {
    render(
      <MemoryRouter initialEntries={['/admin/admin/provider-verification']}>
        <AdminVerificationQueuePage />
      </MemoryRouter>,
    )

    await screen.findByText('Approved Provider')

    fireEvent.change(
      screen.getByRole('combobox', { name: 'Filter by status' }),
      { target: { value: 'APPROVED' } },
    )

    expect(screen.getByText('Approved Provider')).toBeTruthy()
    expect(screen.queryByText('Submitted Provider')).toBeNull()
  })
})
