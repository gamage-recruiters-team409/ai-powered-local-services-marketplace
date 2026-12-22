
/**
 * @vitest-environment jsdom
 */

import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'
import { MemoryRouter, Route, Routes } from 'react-router-dom'

import AdminVerificationCasePage from './AdminVerificationCasePage'

import {
  approveAdminVerification,
  getAdminVerificationDetails,
  getAdminVerificationDocumentAccess,
  getAdminVerificationReviewQueue,
  rejectAdminVerification,
  requestAdminVerificationResubmission,
  startAdminVerificationReview,
} from '../../services/adminVerificationApi'

import { getProviderCategories } from '../../services/providerProfileApi'

const { permissions, toastSuccess, toastError } = vi.hoisted(() => ({
  permissions: { canEdit: true },
  toastSuccess: vi.fn(),
  toastError: vi.fn(),
}))

vi.mock('../../../disputes-admin/access/useAdminAccess', () => ({
  useAreaAccess: () => ({
    canEdit: permissions.canEdit,
    isViewOnly: !permissions.canEdit,
  }),
}))

vi.mock('../../../../shared/components/feedback/useToast', () => ({
  useToast: () => ({
    success: toastSuccess,
    error: toastError,
  }),
}))

vi.mock('../../services/adminVerificationApi', () => ({
  approveAdminVerification: vi.fn(),
  getAdminVerificationDetails: vi.fn(),
  getAdminVerificationDocumentAccess: vi.fn(),
  getAdminVerificationReviewQueue: vi.fn(),
  rejectAdminVerification: vi.fn(),
  requestAdminVerificationResubmission: vi.fn(),
  startAdminVerificationReview: vi.fn(),
}))

vi.mock('../../services/providerProfileApi', () => ({
  getProviderCategories: vi.fn(),
}))

// Mock native dialog rendering only.
// Real WP02 decision and preview components remain under test.
vi.mock('../../../../shared/components/forms/Modal', () => ({
  default: ({ isOpen, title, children, footer }) =>
    isOpen ? (
      <section role="dialog" aria-label={title || 'Dialog'}>
        {title && <h2>{title}</h2>}
        {children}
        {footer}
      </section>
    ) : null,
}))

const baseDetails = {
  providerId: 'provider-1',
  verificationId: 'verification-1',
  displayName: 'Himaya Services',

  categoryIds: ['cat-1'],
  providerType: 'INDIVIDUAL',
  district: 'Colombo',
  city: 'Maharagama',
  bio: 'Professional cleaning services',
  experienceYears: 5,
  status: 'UNDER_REVIEW',
  submittedAt: '2026-10-21T10:00:00Z',
  decisionReason: null,
  documents: [
    {
      id: 'document-1',
      documentType: 'ID',
      originalFileName: 'identity.pdf',
      format: 'pdf',
      bytes: 1024,
      status: 'SUBMITTED',
      uploadedAt: '2026-10-21T10:00:00Z',
    },
  ],
}

function renderCase() {
  return render(
    <MemoryRouter
      initialEntries={[
        '/admin/admin/provider-verification/provider-1',
      ]}
    >
      <Routes>
        <Route
          path="/admin/admin/provider-verification/:providerId"
          element={<AdminVerificationCasePage />}
        />
      </Routes>
    </MemoryRouter>,
  )
}

describe('WP02 Admin Verification Case page', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    permissions.canEdit = true

    getAdminVerificationDetails.mockResolvedValue({
      ...baseDetails,
      documents: [...baseDetails.documents],
    })

    getAdminVerificationReviewQueue.mockResolvedValue([
      {
        providerId: 'provider-1',
        email: 'himaya@example.com',
        categoryIds: ['cat-1'],
      },
    ])

    getProviderCategories.mockResolvedValue([
      { id: 'cat-1', name: 'Home Cleaning' },
    ])

    getAdminVerificationDocumentAccess.mockResolvedValue({
      accessUrl: 'https://example.test/identity.pdf',
      expiresAt: '2099-01-01T00:00:00Z',
    })

    startAdminVerificationReview.mockResolvedValue({
      status: 'UNDER_REVIEW',
    })

    approveAdminVerification.mockResolvedValue({
      status: 'APPROVED',
    })

    rejectAdminVerification.mockResolvedValue({
      status: 'REJECTED',
    })

    requestAdminVerificationResubmission.mockResolvedValue({
      status: 'RESUBMISSION_REQUESTED',
    })
  })

  it('loads the provider profile and verification documents', async () => {
    renderCase()

    expect(
      await screen.findByText('Professional cleaning services'),
    ).toBeTruthy()

    expect(
      screen.getAllByText('Himaya Services').length,
    ).toBeGreaterThan(0)

    expect(screen.getByText('identity.pdf')).toBeTruthy()
    expect(screen.getByText('Home Cleaning')).toBeTruthy()
  })

  it('prevents read-only users from making decisions', async () => {
    permissions.canEdit = false

    renderCase()

    await screen.findByText('Professional cleaning services')

    expect(
      screen.getByText(
        'You have read-only access to provider verification.',
      ),
    ).toBeTruthy()

    expect(
      screen.queryByRole('button', { name: 'Approve' }),
    ).toBeNull()

    expect(
      screen.queryByRole('button', { name: 'Reject' }),
    ).toBeNull()

    expect(
      screen.queryByRole('button', {
        name: 'Request resubmission',
      }),
    ).toBeNull()
  })

  it('allows ADMIN to start a submitted verification review', async () => {
    getAdminVerificationDetails.mockResolvedValue({
      ...baseDetails,
      status: 'SUBMITTED',
    })

    renderCase()

    fireEvent.click(
      await screen.findByRole('button', {
        name: 'Start review',
      }),
    )

    await waitFor(() => {
      expect(startAdminVerificationReview).toHaveBeenCalledWith(
        'provider-1',
      )
    })
  })

  it('allows ADMIN to approve an under-review verification', async () => {
    renderCase()

    fireEvent.click(
      await screen.findByRole('button', { name: 'Approve' }),
    )

    const dialog = screen.getByRole('dialog', {
      name: 'Approve provider verification?',
    })

    fireEvent.click(
      within(dialog).getByRole('button', {
        name: 'Approve',
      }),
    )

    await waitFor(() => {
      expect(approveAdminVerification).toHaveBeenCalledWith(
        'provider-1',
      )
    })
  })

  it('requires a reason before requesting resubmission', async () => {
    renderCase()

    fireEvent.click(
      await screen.findByRole('button', {
        name: 'Request resubmission',
      }),
    )

    const dialog = screen.getByRole('dialog', {
      name: 'Request verification resubmission?',
    })

    const sendButton = within(dialog).getByRole('button', {
      name: 'Send request',
    })

    expect(sendButton.disabled).toBe(true)

    fireEvent.change(
      within(dialog).getByRole('textbox', {
        name: /Required corrections \/ documents/,
      }),
      {
        target: {
          value: 'Please replace the unreadable identity document.',
        },
      },
    )

    expect(sendButton.disabled).toBe(false)

    fireEvent.click(sendButton)

    await waitFor(() => {
      expect(requestAdminVerificationResubmission)
        .toHaveBeenCalledWith(
          'provider-1',
          'Please replace the unreadable identity document.',
        )
    })
  })

  it('requires a reason before rejecting verification', async () => {
    renderCase()

    fireEvent.click(
      await screen.findByRole('button', { name: 'Reject' }),
    )

    const dialog = screen.getByRole('dialog', {
      name: 'Reject provider verification?',
    })

    const confirmButton = within(dialog).getByRole('button', {
      name: 'Reject',
    })

    expect(confirmButton.disabled).toBe(true)

    fireEvent.change(
      within(dialog).getByRole('textbox', {
        name: /Reason for rejection/,
      }),
      {
        target: {
          value: 'The submitted identity document is not readable.',
        },
      },
    )

    expect(confirmButton.disabled).toBe(false)

    fireEvent.click(confirmButton)

    await waitFor(() => {
      expect(rejectAdminVerification).toHaveBeenCalledWith(
        'provider-1',
        'The submitted identity document is not readable.',
      )
    })
  })

  it('blocks decisions while resubmission is pending', async () => {
    getAdminVerificationDetails.mockResolvedValue({
      ...baseDetails,
      status: 'RESUBMISSION_REQUESTED',
    })

    renderCase()

    await screen.findByText('Professional cleaning services')

    expect(
      screen.getByText(
        /Await an updated submission from the provider/,
      ),
    ).toBeTruthy()

    expect(
      screen.queryByRole('button', { name: 'Approve' }),
    ).toBeNull()

    expect(
      screen.queryByRole('button', { name: 'Reject' }),
    ).toBeNull()
  })

  it('requests secure document access when opening a document', async () => {
    renderCase()

    fireEvent.click(
      await screen.findByRole('button', {
        name: 'View document',
      }),
    )

    await waitFor(() => {
      expect(getAdminVerificationDocumentAccess)
        .toHaveBeenCalledWith(
          'provider-1',
          'document-1',
          expect.objectContaining({
            signal: expect.anything(),
          }),
        )
    })

    expect(
      await screen.findByTitle(
        'Secure preview: identity.pdf',
      ),
    ).toBeTruthy()
  })
})
