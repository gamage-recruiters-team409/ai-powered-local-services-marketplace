
/* @vitest-environment jsdom */

import {
  afterEach,
  beforeEach,
  describe,
  expect,
  it,
  vi,
} from 'vitest'

import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from '@testing-library/react'

import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router-dom'

import ProviderVerificationDocumentsPage from './ProviderVerificationDocumentsPage'
import * as api from '../services/providerProfileApi'

vi.mock('../services/providerProfileApi', () => ({
  getMyProviderProfile: vi.fn(),
  getMyProviderVerificationStatus: vi.fn(),
  getMyVerificationDocuments: vi.fn(),
  removeMyVerificationDocument: vi.fn(),
  submitMyProviderVerification: vi.fn(),
  uploadMyVerificationDocument: vi.fn(),
}))

vi.mock('../../../shared/layouts/provider', () => ({
  ProviderPage: ({ title, children }) => (
    <main>
      <h1>{title}</h1>
      {children}
    </main>
  ),
}))

vi.mock('../../../shared/components/forms', () => ({
  Button: ({
    children,
    variant,
    loading,
    disabled,
    type = 'button',
    ...rest
  }) => (
    <button
      type={type}
      data-variant={variant}
      disabled={Boolean(disabled || loading)}
      {...rest}
    >
      {children}
    </button>
  ),

  Input: ({ label, helperText, error, ...rest }) => (
    <label>
      {label}
      <input {...rest} />
      {helperText && <small>{helperText}</small>}
      {error && <span role="alert">{error}</span>}
    </label>
  ),

  Modal: ({ isOpen, title, children, onClose }) =>
    isOpen ? (
      <div role="dialog" aria-label={title}>
        <button
          type="button"
          aria-label="Close dialog"
          onClick={onClose}
        >
          ×
        </button>
        {children}
      </div>
    ) : null,
}))

vi.mock('../../../shared/components/feedback', () => ({
  InlineMessage: ({ children }) => <div>{children}</div>,
  PageError: ({ title, message }) => (
    <div>{title}: {message}</div>
  ),
  PageLoader: ({ label }) => <div>{label}</div>,
  useToast: () => ({
    success: vi.fn(),
    error: vi.fn(),
  }),
}))

vi.mock('../components/ProviderVerificationStatusPanel', () => ({
  default: ({ onEditDocuments }) => (
    <button type="button" onClick={onEditDocuments}>
      Update documents
    </button>
  ),
}))

vi.mock('../hooks/useProviderDocumentPreview', () => ({
  default: () => ({
    previewDocument: null,
    previewAccess: null,
    previewError: '',
    previewLoading: false,
    viewDocument: vi.fn(),
    closePreview: vi.fn(),
  }),
}))

vi.mock('../components/ProviderFeatureIcon', () => ({
  default: () => <span aria-hidden="true" />,
}))

const oldIdentity = {
  id: 'identity-old',
  documentType: 'ID',
  originalFileName: 'identity.pdf',
  uploadedAt: '2026-07-01T10:00:00Z',
}

const oldBusiness = {
  id: 'business-old',
  documentType: 'BUSINESS',
  originalFileName: 'business-registration.pdf',
  issueDate: '2025-01-01',
  expiryDate: '2026-08-01',
  uploadedAt: '2026-07-01T09:00:00Z',
}

let serverDocuments
let nextId

function setup({
  providerType = 'BUSINESS',
  documents = [oldIdentity, oldBusiness],
  status = 'RESUBMISSION_REQUESTED',
  decisionReason = 'A new service category was added. Please update verification evidence.',
} = {}) {
  serverDocuments = documents.map((document) => ({
    ...document,
  }))

  nextId = 1

  api.getMyProviderProfile.mockResolvedValue({
    id: 'provider-1',
    providerType,
  })

  api.getMyProviderVerificationStatus.mockResolvedValue({
    status,
    decisionReason,
    submittedAt: '2026-08-01T00:00:00Z',
    reviewedAt: '2026-11-01T00:00:00Z',
  })

  api.getMyVerificationDocuments.mockImplementation(
    async () =>
      serverDocuments.map((document) => ({
        ...document,
      })),
  )

  api.uploadMyVerificationDocument.mockImplementation(
    async (payload) => {
      const saved = {
        id: `new-${nextId++}`,
        documentType: payload.documentType,
        originalFileName: payload.file.name,
        issueDate: payload.issueDate || null,
        expiryDate: payload.expiryDate || null,
        documentName: payload.documentName || null,
        uploadedAt: new Date().toISOString(),
      }

      serverDocuments = [saved, ...serverDocuments]
      return saved
    },
  )

  api.removeMyVerificationDocument.mockImplementation(
    async (id) => {
      serverDocuments = serverDocuments.filter(
        (document) => document.id !== id,
      )
    },
  )

  api.submitMyProviderVerification.mockResolvedValue({
    status: 'SUBMITTED',
  })

  render(
    <MemoryRouter>
      <ProviderVerificationDocumentsPage />
    </MemoryRouter>,
  )
}

async function openEditor(user) {
  await user.click(
    await screen.findByRole('button', {
      name: 'Update documents',
    }),
  )

  await screen.findByRole('heading', {
    name: 'Documents for your updated services',
  })
}

async function uploadBusinessReplacement(user) {
  await user.click(
    screen.getByRole('button', {
      name: 'Replace business registration',
    }),
  )

  const dialog = screen.getByRole('dialog', {
    name: /Upload business registration/i,
  })

  await user.upload(
    within(dialog).getByLabelText('Choose verification document'),
    new File(
      ['business registration'],
      'replacement.pdf',
      { type: 'application/pdf' },
    ),
  )

  // Match the input's label, not the calendar button's aria-label.
  // The ^ anchor excludes "Open issue date calendar".
  fireEvent.change(
    within(dialog).getByLabelText(/^Issue date/i),
    {
      target: { value: '2025-01-01' },
    },
  )

  fireEvent.change(
    within(dialog).getByLabelText(/^Expiry date/i),
    {
      target: { value: '2099-12-31' },
    },
  )

  expect(
    within(dialog).getByLabelText(/^Issue date/i).value,
  ).toBe('2025-01-01')

  expect(
    within(dialog).getByLabelText(/^Expiry date/i).value,
  ).toBe('2099-12-31')

  await user.click(
    within(dialog).getByRole('button', {
      name: 'Upload',
      exact: true,
    }),
  )

  await waitFor(() => {
    expect(api.uploadMyVerificationDocument)
      .toHaveBeenCalledOnce()
  })

  await waitFor(() => {
    expect(
      screen.queryByRole('dialog', {
        name: /Upload business registration/i,
      }),
    ).toBeNull()
  })
}

beforeEach(() => {
  vi.clearAllMocks()
})

afterEach(() => {
  cleanup()
})

describe('PR #78 F1 - mandatory-document recovery', () => {
  it('keeps certificate-only uploads when mandatory documents are valid', async () => {
    const user = userEvent.setup()

    setup({
      documents: [
        oldIdentity,
        {
          ...oldBusiness,
          expiryDate: '2099-12-31',
        },
      ],
    })

    await openEditor(user)

    expect(
      screen.getByRole('button', {
        name: /Add another certificate/i,
      }),
    ).toBeTruthy()

    expect(
      screen.queryByRole('button', {
        name: 'Replace identity document',
      }),
    ).toBeNull()

    expect(
      screen.queryByRole('button', {
        name: 'Replace business registration',
      }),
    ).toBeNull()

    expect(
      screen.getByRole('button', {
        name: 'Submit re-verification',
      }).disabled,
    ).toBe(true)
  })

  it('offers replacement when business registration is expired', async () => {
    const user = userEvent.setup()
    setup()

    await openEditor(user)

    expect(
      screen.getByRole('button', {
        name: 'Replace business registration',
      }),
    ).toBeTruthy()

    expect(
      screen.queryByRole('button', {
        name: 'Replace identity document',
      }),
    ).toBeNull()

    expect(
      screen.getByRole('button', {
        name: /Add another certificate/i,
      }),
    ).toBeTruthy()

    expect(
      screen.getByRole('button', {
        name: 'Submit re-verification',
      }).disabled,
    ).toBe(true)
  })

  it('offers identity replacement when required identity is missing', async () => {
    const user = userEvent.setup()

    setup({
      documents: [
        {
          ...oldBusiness,
          expiryDate: '2099-12-31',
        },
      ],
    })

    await openEditor(user)

    expect(
      screen.getByRole('button', {
        name: 'Replace identity document',
      }),
    ).toBeTruthy()

    expect(
      screen.queryByRole('button', {
        name: 'Replace business registration',
      }),
    ).toBeNull()

    expect(
      screen.getByRole('button', {
        name: 'Submit re-verification',
      }).disabled,
    ).toBe(true)
  })

  it('shows a new replacement with dates and View/Remove controls', async () => {
    const user = userEvent.setup()
    setup()

    await openEditor(user)
    await uploadBusinessReplacement(user)

    const newSection = screen
      .getByRole('heading', {
        name: /New uploads — pending submission/i,
      })
      .closest('section')

    expect(newSection).not.toBeNull()

    expect(
      within(newSection).getByText('replacement.pdf'),
    ).toBeTruthy()

    expect(
      within(newSection).getByText(/Issue date:.*2025/i),
    ).toBeTruthy()

    expect(
      within(newSection).getByText(/Expiry date:.*2099/i),
    ).toBeTruthy()

    expect(
      within(newSection).getByRole('button', {
        name: 'View',
      }),
    ).toBeTruthy()

    expect(
      within(newSection).getByRole('button', {
        name: 'Remove',
      }),
    ).toBeTruthy()

    expect(
      screen.queryByRole('button', {
        name: 'Replace business registration',
      }),
    ).toBeNull()

    expect(
      screen.getByRole('button', {
        name: 'Submit re-verification',
      }).disabled,
    ).toBe(false)
  })

  it('removes new evidence without deleting submitted evidence', async () => {
    const user = userEvent.setup()
    setup()

    await openEditor(user)
    await uploadBusinessReplacement(user)

    const newSection = screen
      .getByRole('heading', {
        name: /New uploads — pending submission/i,
      })
      .closest('section')

    await user.click(
      within(newSection).getByRole('button', {
        name: 'Remove',
      }),
    )

    await user.click(
      screen.getByRole('button', {
        name: 'Remove document',
      }),
    )

    await waitFor(() => {
      expect(api.removeMyVerificationDocument)
        .toHaveBeenCalledWith('new-1')
    })

    await waitFor(() => {
      expect(
        within(newSection).queryByText('replacement.pdf'),
      ).toBeNull()

      expect(
        screen.getByRole('button', {
          name: 'Replace business registration',
        }),
      ).toBeTruthy()

      expect(
        screen.getByRole('button', {
          name: 'Submit re-verification',
        }).disabled,
      ).toBe(true)
    })

    expect(api.removeMyVerificationDocument)
      .not.toHaveBeenCalledWith('business-old')
  })

  it('allows resubmission after a valid mandatory replacement', async () => {
    const user = userEvent.setup()
    setup()

    await openEditor(user)
    await uploadBusinessReplacement(user)

    const submit = screen.getByRole('button', {
      name: 'Submit re-verification',
    })

    expect(submit.disabled).toBe(false)

    await user.click(submit)

    await waitFor(() => {
      expect(api.submitMyProviderVerification)
        .toHaveBeenCalledOnce()
    })
  })
})


// PR #91 R2: expand the re-verification rendering and submission coverage.
// These tests intentionally use the same mocked APIs as the existing F1 suite;
// no WP02 production component or cross-module implementation is modified.
async function uploadRegularCertificate(user) {
  await user.click(
    screen.getByRole('button', {
      name: 'Upload certificate',
      exact: true,
    }),
  )

  const dialog = screen.getByRole('dialog', {
    name: /Upload certificate \/ qualification/i,
  })

  await user.upload(
    within(dialog).getByLabelText('Choose verification document'),
    new File(['valid certificate'], 'updated-qualification.pdf', {
      type: 'application/pdf',
    }),
  )

  fireEvent.change(within(dialog).getByLabelText(/^Issue date/i), {
    target: { value: '2025-01-01' },
  })
  fireEvent.change(within(dialog).getByLabelText(/^Expiry date/i), {
    target: { value: '2099-12-31' },
  })

  await user.click(
    within(dialog).getByRole('button', {
      name: 'Upload', exact: true,
    }),
  )

  await waitFor(() => {
    expect(api.uploadMyVerificationDocument).toHaveBeenCalledOnce()
    expect(screen.queryByRole('dialog', { name: /Upload certificate \/ qualification/i })).toBeNull()
  })
}

describe('PR #91 R2 - rejected and non-category resubmission', () => {
  it('opens a rejected provider in the update flow, without the initial onboarding stepper', async () => {
    const user = userEvent.setup()
    setup({
      providerType: 'INDIVIDUAL',
      status: 'REJECTED',
      documents: [oldIdentity],
      decisionReason: 'The certificate is unreadable. Upload a clearer copy.',
    })

    await user.click(await screen.findByRole('button', { name: 'Update documents' }))

    expect(await screen.findByRole('heading', { name: 'Upload updated documents' })).toBeTruthy()
    expect(screen.getByText(/certificate is unreadable/i)).toBeTruthy()
    expect(screen.queryByLabelText('Provider setup progress')).toBeNull()
    expect(screen.getByRole('button', { name: 'Submit re-verification' }).disabled).toBe(true)
  })

  it('keeps previously submitted evidence view-only for rejected providers', async () => {
    const user = userEvent.setup()
    setup({
      providerType: 'INDIVIDUAL',
      status: 'REJECTED',
      documents: [oldIdentity],
      decisionReason: 'A new document is required.',
    })

    await user.click(await screen.findByRole('button', { name: 'Update documents' }))

    const prior = (await screen.findByRole('heading', {
      name: /Previously submitted documents — read-only/i,
    })).closest('section')

    expect(within(prior).getByText('identity.pdf')).toBeTruthy()
    expect(within(prior).getByText('PREVIOUS SUBMISSION')).toBeTruthy()
    expect(within(prior).getByRole('button', { name: 'View' })).toBeTruthy()
    expect(within(prior).queryByRole('button', { name: 'Remove' })).toBeNull()
    expect(api.removeMyVerificationDocument).not.toHaveBeenCalled()
  })

  it('shows a non-category resubmission request with separate protected history', async () => {
    const user = userEvent.setup()
    setup({
      providerType: 'INDIVIDUAL',
      status: 'RESUBMISSION_REQUESTED',
      documents: [oldIdentity],
      decisionReason: 'Please upload a clearer qualification certificate.',
    })

    await user.click(await screen.findByRole('button', { name: 'Update documents' }))

    expect(await screen.findByRole('heading', { name: 'Upload updated documents' })).toBeTruthy()
    expect(screen.queryByRole('heading', { name: 'Documents for your updated services' })).toBeNull()
    expect(screen.getByRole('button', { name: 'Upload certificate', exact: true })).toBeTruthy()
    expect(screen.queryByLabelText('Provider setup progress')).toBeNull()

    const prior = screen.getByRole('heading', {
      name: /Previously submitted documents — read-only/i,
    }).closest('section')
    expect(within(prior).getByText('identity.pdf')).toBeTruthy()
    expect(within(prior).queryByRole('button', { name: 'Remove' })).toBeNull()
  })

  it('allows valid new evidence to be submitted after a rejected decision', async () => {
    const user = userEvent.setup()
    setup({
      providerType: 'INDIVIDUAL',
      status: 'REJECTED',
      documents: [oldIdentity],
      decisionReason: 'Please submit updated supporting evidence.',
    })

    await user.click(await screen.findByRole('button', { name: 'Update documents' }))
    await uploadRegularCertificate(user)

    const pending = screen.getByRole('heading', {
      name: /New uploads — pending submission/i,
    }).closest('section')
    expect(within(pending).getByText('updated-qualification.pdf')).toBeTruthy()
    expect(within(pending).getByRole('button', { name: 'Remove' })).toBeTruthy()

    const submit = screen.getByRole('button', { name: 'Submit re-verification' })
    expect(submit.disabled).toBe(false)
    await user.click(submit)

    await waitFor(() => {
      expect(api.submitMyProviderVerification).toHaveBeenCalledOnce()
    })
    expect(api.removeMyVerificationDocument).not.toHaveBeenCalledWith('identity-old')
  })

  it('permits removing newly uploaded evidence before non-category resubmission, preserving history', async () => {
    const user = userEvent.setup()
    setup({
      providerType: 'INDIVIDUAL',
      status: 'RESUBMISSION_REQUESTED',
      documents: [oldIdentity],
      decisionReason: 'Please provide an updated qualification.',
    })

    await user.click(await screen.findByRole('button', { name: 'Update documents' }))
    await uploadRegularCertificate(user)

    const pending = screen.getByRole('heading', {
      name: /New uploads — pending submission/i,
    }).closest('section')
    await user.click(within(pending).getByRole('button', { name: 'Remove' }))
    await user.click(screen.getByRole('button', { name: 'Remove document' }))

    await waitFor(() => {
      expect(api.removeMyVerificationDocument).toHaveBeenCalledWith('new-1')
      expect(within(pending).queryByText('updated-qualification.pdf')).toBeNull()
      expect(screen.getByRole('button', { name: 'Submit re-verification' }).disabled).toBe(true)
    })
    expect(api.removeMyVerificationDocument).not.toHaveBeenCalledWith('identity-old')
    expect(api.submitMyProviderVerification).not.toHaveBeenCalled()
  })
})
