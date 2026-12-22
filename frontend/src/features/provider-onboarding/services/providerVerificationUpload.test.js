import { describe, expect, it } from 'vitest'
import { documentDisplayTitle, validateVerificationUpload } from './providerVerificationUiUtils'

const today = '2026-11-29'
const validate = (data) => validateVerificationUpload(data, today)

describe('WP02 document upload validation', () => {
  it('requires no dates for identity documents', () => {
    expect(validate({ documentType: 'ID', issueDate: '', expiryDate: '' })).toBe('')
  })

  it('requires issue and expiry dates for certificates', () => {
    expect(validate({ documentType: 'CERTIFICATE', issueDate: '', expiryDate: '' }))
      .toBe('Select an issue date.')
    expect(validate({ documentType: 'CERTIFICATE', issueDate: '2026-01-01', expiryDate: '' }))
      .toBe('Select an expiry date.')
  })

  it('blocks expiry before issue date', () => {
    expect(validate({ documentType: 'BUSINESS', issueDate: '2026-12-20', expiryDate: '2026-12-01' }))
      .toBe('Issue date cannot be in the future.')
    expect(validate({ documentType: 'BUSINESS', issueDate: '2026-11-20', expiryDate: '2026-11-18' }))
      .toBe('Expiry date cannot be earlier than the issue date.')
  })

  it('rejects expired documents and expiry today', () => {
    expect(validate({ documentType: 'CERTIFICATE', issueDate: '2025-01-01', expiryDate: today }))
      .toBe('Expiry date must be later than today.')
    expect(validate({ documentType: 'CERTIFICATE', issueDate: '2025-01-01', expiryDate: '2026-11-28' }))
      .toBe('Expiry date must be later than today.')
  })

  it('requires a name for an additional certificate', () => {
    expect(validate({ documentType: 'CERTIFICATE', additionalCertificate: true, documentName: '   ' }))
      .toBe('Enter a name for this certificate or qualification.')
  })

  it('displays custom certificate names without affecting defaults', () => {
    expect(documentDisplayTitle({ documentType: 'CERTIFICATE', documentName: 'Fire Safety' }))
      .toBe('Fire Safety')
    expect(documentDisplayTitle({ documentType: 'ID' })).toBe('Identity document')
  })
})
