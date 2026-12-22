// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { getMyVerificationDocumentAccess } from '../services/providerProfileApi'
import ProviderVerificationStatusPanel from './ProviderVerificationStatusPanel'

vi.mock('../services/providerProfileApi', () => ({
  getMyVerificationDocumentAccess: vi.fn(),
}))

const identity = {
  id: 'document-123',
  documentType: 'ID',
  originalFileName: 'identity.pdf',
  format: 'pdf',
  uploadedAt: '2026-11-26T10:00:00Z',
}

const renderPanel = (status) => render(
  <ProviderVerificationStatusPanel
    verification={{ status, decisionReason: status === 'RESUBMISSION_REQUESTED' ? 'New category added' : '' }}
    documents={[identity]}
    asOfDate="2026-11-30"
    onViewProfile={vi.fn()}
    onEditDocuments={vi.fn()}
  />,
)

describe('WP02 read-only submitted document previews', () => {
  beforeEach(() => {
    // jsdom does not implement native <dialog>.showModal() / .close().
    // Polyfill only in this test; production shared Modal remains unchanged.
    Object.defineProperty(HTMLDialogElement.prototype, 'showModal', {
      configurable: true,
      value() { this.setAttribute('open', '') },
    })
    Object.defineProperty(HTMLDialogElement.prototype, 'close', {
      configurable: true,
      value() { this.removeAttribute('open') },
    })
    vi.clearAllMocks()
    getMyVerificationDocumentAccess.mockResolvedValue({
      documentId: 'document-123',
      format: 'pdf',
      accessUrl: 'https://example.test/short-lived-signed-file.pdf',
    })
  })

  it.each([
    'SUBMITTED', 'UNDER_REVIEW', 'APPROVED', 'REJECTED',
    'RESUBMISSION_REQUESTED', 'EXPIRED', 'SUSPENDED',
  ])('views a provider-owned document during %s without edit or remove controls', async (status) => {
    const user = userEvent.setup()
    renderPanel(status)
    expect(screen.queryByText(/Secure file previews are not available/i)).toBeNull()
    expect(screen.queryByRole('button', { name: /remove/i })).toBeNull()
    await user.click(screen.getByRole('button', { name: 'View Identity document' }))
    expect(getMyVerificationDocumentAccess).toHaveBeenCalledWith(
      'document-123', expect.objectContaining({ signal: expect.any(AbortSignal) }),
    )
    const frame = await screen.findByTitle('Secure preview: identity.pdf')
    expect(frame.getAttribute('src')).toBe('https://example.test/short-lived-signed-file.pdf')
    expect(frame.getAttribute('referrerpolicy')).toBe('no-referrer')
  })

  it('does not render an unsafe preview link', async () => {
    getMyVerificationDocumentAccess.mockResolvedValue({ accessUrl: 'javascript:alert(1)' })
    const user = userEvent.setup()
    renderPanel('APPROVED')
    await user.click(screen.getByRole('button', { name: 'View Identity document' }))
    expect(await screen.findByText('The secure preview link is unavailable.')).toBeTruthy()
    expect(screen.queryByTitle('Secure preview: identity.pdf')).toBeNull()
  })

  it('shows a friendly message if secure access fails', async () => {
    getMyVerificationDocumentAccess.mockRejectedValue(new Error('Unable to open this document.'))
    const user = userEvent.setup()
    renderPanel('SUBMITTED')
    await user.click(screen.getByRole('button', { name: 'View Identity document' }))
    expect(await screen.findByText('Unable to open this document.')).toBeTruthy()
  })
})
