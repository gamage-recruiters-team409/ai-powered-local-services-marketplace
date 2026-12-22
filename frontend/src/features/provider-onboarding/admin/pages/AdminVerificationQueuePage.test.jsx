
/**
 * @vitest-environment jsdom
 */

import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter, useLocation } from 'react-router-dom'

import AdminVerificationQueuePage from './AdminVerificationQueuePage'
import { getAdminVerificationReviewQueue } from '../../services/adminVerificationApi'
import { getProviderCategories } from '../../services/providerProfileApi'

const { permissions } = vi.hoisted(() => ({
  permissions: { canEdit: true },
}))

vi.mock('../../../disputes-admin/access/useAdminAccess', () => ({
  useAreaAccess: () => ({ canEdit: permissions.canEdit }),
}))

vi.mock('../../services/adminVerificationApi', () => ({
  getAdminVerificationReviewQueue: vi.fn(),
}))

vi.mock('../../services/providerProfileApi', () => ({
  getProviderCategories: vi.fn(),
}))

const records = [
  {
    providerId: 'provider-1',
    displayName: 'Himaya Services',
    email: 'himaya@example.com',
    providerType: 'INDIVIDUAL',
    status: 'SUBMITTED',
    submittedAt: '2026-10-21T10:00:00Z',
    categoryIds: ['cat-1'],
  },
  {
    providerId: 'provider-2',
    displayName: 'ABC Electrical',
    email: 'abc@example.com',
    providerType: 'BUSINESS',
    status: 'UNDER_REVIEW',
    submittedAt: '2026-10-20T10:00:00Z',
    categoryIds: ['cat-2'],
  },
  {
    providerId: 'provider-3',
    displayName: 'Apex Cleaning',
    email: 'apex@example.com',
    providerType: 'BUSINESS',
    status: 'RESUBMISSION_REQUESTED',
    submittedAt: '2026-10-18T10:00:00Z',
    categoryIds: [],
  },
]

function CurrentPath() {
  const location = useLocation()

  return (
    <output data-testid="current-path">
      {location.pathname}
    </output>
  )
}

function renderQueue() {
  return render(
    <MemoryRouter
      initialEntries={['/admin/admin/provider-verification']}
    >
      <AdminVerificationQueuePage />
      <CurrentPath />
    </MemoryRouter>,
  )
}

describe('WP02 Admin Verification Queue page', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    permissions.canEdit = true

    getAdminVerificationReviewQueue.mockResolvedValue(records)

    getProviderCategories.mockResolvedValue([
      { id: 'cat-1', name: 'Home Cleaning' },
      { id: 'cat-2', name: 'Electrical Services' },
    ])
  })

  it('loads verification cases and real category names', async () => {
    renderQueue()

    expect(
      await screen.findByText('Himaya Services'),
    ).toBeTruthy()

    expect(screen.getByText('ABC Electrical')).toBeTruthy()
    expect(screen.getByText('Apex Cleaning')).toBeTruthy()

    await waitFor(() => {
      expect(screen.getByText('Home Cleaning')).toBeTruthy()
      expect(screen.getByText('Electrical Services')).toBeTruthy()
    })
  })

  it('includes resubmission-requested cases in the queue', async () => {
    renderQueue()

    await screen.findByText('Apex Cleaning')

    fireEvent.change(
      screen.getByRole('combobox', {
        name: 'Filter by status',
      }),
      {
        target: {
          value: 'RESUBMISSION_REQUESTED',
        },
      },
    )

    expect(screen.getByText('Apex Cleaning')).toBeTruthy()
    expect(screen.queryByText('Himaya Services')).toBeNull()
    expect(screen.queryByText('ABC Electrical')).toBeNull()
  })

  it('searches providers by email', async () => {
    renderQueue()

    await screen.findByText('Himaya Services')

    fireEvent.change(
      screen.getByRole('textbox', {
        name: 'Search provider by name or email',
      }),
      {
        target: {
          value: 'abc@example.com',
        },
      },
    )

    expect(screen.getByText('ABC Electrical')).toBeTruthy()
    expect(screen.queryByText('Himaya Services')).toBeNull()
  })

  it('filters cases by provider type', async () => {
    renderQueue()

    await screen.findByText('Himaya Services')

    fireEvent.change(
      screen.getByRole('combobox', {
        name: 'Filter by provider type',
      }),
      {
        target: {
          value: 'INDIVIDUAL',
        },
      },
    )

    expect(screen.getByText('Himaya Services')).toBeTruthy()
    expect(screen.queryByText('ABC Electrical')).toBeNull()
  })

  it('shows Continue review for an ADMIN reviewing a case', async () => {
    renderQueue()

    await screen.findByText('ABC Electrical')

    fireEvent.click(
      screen.getByRole('button', {
        name: 'Continue review',
      }),
    )

    expect(
      screen.getByTestId('current-path').textContent,
    ).toBe(
      '/admin/admin/provider-verification/provider-2',
    )
  })

  it('uses View instead of Continue review for read-only access', async () => {
    permissions.canEdit = false

    renderQueue()

    await screen.findByText('ABC Electrical')

    expect(
      screen.queryByRole('button', {
        name: 'Continue review',
      }),
    ).toBeNull()

    expect(
      screen.getAllByRole('button', {
        name: 'View',
      }).length,
    ).toBe(3)
  })

  it('paginates the queue with eight records per page', async () => {
    const manyRecords = Array.from(
      { length: 10 },
      (_, index) => ({
        providerId: `p-${index + 1}`,
        displayName:
          `Provider ${String(index + 1).padStart(2, '0')}`,
        email: `provider${index + 1}@example.com`,
        providerType: 'INDIVIDUAL',
        status: 'SUBMITTED',
        submittedAt: '2026-10-21T10:00:00Z',
        categoryIds: [],
      }),
    )

    getAdminVerificationReviewQueue.mockResolvedValue(manyRecords)

    renderQueue()

    await screen.findByText('Provider 01')

    expect(
      screen.queryByText('Provider 09'),
    ).toBeNull()

    fireEvent.click(
      screen.getByRole('button', {
        name: 'Go to page 2',
      }),
    )

    expect(screen.getByText('Provider 09')).toBeTruthy()
    expect(screen.getByText('Provider 10')).toBeTruthy()
    expect(screen.queryByText('Provider 01')).toBeNull()
  })
})
