
export const DOCUMENT_TYPE_LABELS = Object.freeze({
  ID: 'Identity document',
  IDENTITY: 'Identity document',
  BUSINESS_REGISTRATION: 'Business registration',
  CERTIFICATE: 'Certificate / qualification',
  QUALIFICATION: 'Certificate / qualification',
})

export function getDocumentTypeLabel(type) {
  if (!type) return 'Verification document'

  return DOCUMENT_TYPE_LABELS[type]
    || String(type)
      .replaceAll('_', ' ')
      .toLowerCase()
      .replace(/^./, (character) => character.toUpperCase())
}

export function formatFileSize(bytes) {
  if (!Number.isFinite(bytes) || bytes < 0) return '—'

  if (bytes < 1024) return `${bytes} B`

  if (bytes < 1024 * 1024) {
    return `${(bytes / 1024).toFixed(1)} KB`
  }

  return `${(bytes / (1024 * 1024)).toFixed(2)} MB`
}

export function getProviderTypeLabel(type) {
  if (type === 'INDIVIDUAL') return 'Individual'
  if (type === 'BUSINESS') return 'Business'
  return '—'
}

export function canStartVerificationReview(status, canEdit) {
  return canEdit === true && status === 'SUBMITTED'
}

export function canDecideVerification(status, canEdit) {
  return canEdit === true && status === 'UNDER_REVIEW'
}

export function sortVerificationDocuments(documents) {
  return (Array.isArray(documents) ? documents : [])
    .filter(Boolean)
    .sort((a, b) => {
      const first = Date.parse(a.uploadedAt ?? '') || 0
      const second = Date.parse(b.uploadedAt ?? '') || 0
      return second - first
    })
}

export function getVerificationLocation(details) {
  const parts = [details?.city, details?.district]
    .filter((part) => typeof part === 'string' && part.trim())

  return [...new Set(parts)].join(', ') || '—'
}
