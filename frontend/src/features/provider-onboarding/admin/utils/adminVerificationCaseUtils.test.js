
import { describe, expect, it } from 'vitest'

import {
  canDecideVerification,
  canStartVerificationReview,
  formatFileSize,
  getDocumentTypeLabel,
  getProviderTypeLabel,
  getVerificationLocation,
  sortVerificationDocuments,
} from './adminVerificationCaseUtils'

describe('WP02 Admin verification case utilities', () => {
  it('allows ADMIN to start a submitted review', () => {
    expect(
      canStartVerificationReview('SUBMITTED', true),
    ).toBe(true)
  })

  it('prevents read-only users from starting reviews', () => {
    expect(
      canStartVerificationReview('SUBMITTED', false),
    ).toBe(false)
  })

  it('allows verification decisions during review', () => {
    expect(
      canDecideVerification('UNDER_REVIEW', true),
    ).toBe(true)
  })

  it('prevents verification decisions before review begins', () => {
    expect(
      canDecideVerification('SUBMITTED', true),
    ).toBe(false)
  })

  it('prevents decisions for resubmission-requested cases', () => {
    expect(
      canDecideVerification('RESUBMISSION_REQUESTED', true),
    ).toBe(false)
  })

  it('prevents Super Admin read-only decisions', () => {
    expect(
      canDecideVerification('UNDER_REVIEW', false),
    ).toBe(false)
  })

  it('formats verification document types', () => {
    expect(
      getDocumentTypeLabel('ID'),
    ).toBe('Identity document')

    expect(
      getDocumentTypeLabel('BUSINESS_REGISTRATION'),
    ).toBe('Business registration')

    expect(
      getDocumentTypeLabel('CERTIFICATE'),
    ).toBe('Certificate / qualification')
  })

  it('formats document file sizes', () => {
    expect(
      formatFileSize(1024),
    ).toBe('1.0 KB')

    expect(
      formatFileSize(1048576),
    ).toBe('1.00 MB')

    expect(
      formatFileSize(-1),
    ).toBe('—')
  })

  it('formats provider types', () => {
    expect(
      getProviderTypeLabel('INDIVIDUAL'),
    ).toBe('Individual')

    expect(
      getProviderTypeLabel('BUSINESS'),
    ).toBe('Business')
  })

  it('formats the provider location', () => {
    expect(
      getVerificationLocation({
        city: 'Maharagama',
        district: 'Colombo',
      }),
    ).toBe('Maharagama, Colombo')
  })

  it('sorts verification documents by latest upload', () => {
    const documents = [
      {
        id: 'old',
        uploadedAt: '2026-10-10T10:00:00Z',
      },
      {
        id: 'new',
        uploadedAt: '2026-10-21T10:00:00Z',
      },
    ]

    const result = sortVerificationDocuments(documents)

    expect(
      result.map((item) => item.id),
    ).toEqual(['new', 'old'])

    expect(
      documents[0].id,
    ).toBe('old')
  })
})
