
import apiClient from '../../../shared/services/apiClient'

const BASE_PATH = '/admin/provider-verifications'

function providerPath(providerId) {
  if (typeof providerId !== 'string' || !providerId.trim()) {
    throw new TypeError('A valid provider ID is required')
  }

  return `${BASE_PATH}/${encodeURIComponent(providerId.trim())}`
}

function documentPath(providerId, documentId) {
  if (typeof documentId !== 'string' || !documentId.trim()) {
    throw new TypeError('A valid document ID is required')
  }

  return `${providerPath(providerId)}/documents/${encodeURIComponent(documentId.trim())}`
}

/**
 * Existing backend endpoint.
 * Returns the original pending verification list.
 * Retained for backward compatibility.
 */
export async function getAdminPendingVerifications({ signal } = {}) {
  const response = await apiClient.get(BASE_PATH, { signal })
  return response.data
}

/**
 * New WP02 queue endpoint, to be implemented in the next
 * backend step.
 *
 * This will include SUBMITTED, UNDER_REVIEW and
 * RESUBMISSION_REQUESTED cases for the Admin queue.
 *
 * Do not call this against the current backend until
 * the corresponding endpoint is implemented.
 */
export async function getAdminVerificationReviewQueue({ signal } = {}) {
  const response = await apiClient.get(`${BASE_PATH}/review-queue`, {
    signal,
  })

  return response.data
}

/**
 * Retrieve an individual Provider verification case.
 */
export async function getAdminVerificationDetails(
  providerId,
  { signal } = {},
) {
  const response = await apiClient.get(providerPath(providerId), {
    signal,
  })

  return response.data
}

/**
 * Request short-lived access to a private document.
 * Only authorized users can call this backend endpoint.
 */
export async function getAdminVerificationDocumentAccess(
  providerId,
  documentId,
  { signal } = {},
) {
  const response = await apiClient.get(
    `${documentPath(providerId, documentId)}/access`,
    { signal },
  )

  return response.data
}

/**
 * Change SUBMITTED verification to UNDER_REVIEW.
 */
export async function startAdminVerificationReview(providerId) {
  const response = await apiClient.post(
    `${providerPath(providerId)}/start-review`,
  )

  return response.data
}

/**
 * Approve a reviewable verification.
 */
export async function approveAdminVerification(providerId) {
  const response = await apiClient.post(
    `${providerPath(providerId)}/approve`,
  )

  return response.data
}

/**
 * Reject a verification with the required written reason.
 */
export async function rejectAdminVerification(providerId, reason) {
  const response = await apiClient.post(
    `${providerPath(providerId)}/reject`,
    { reason: String(reason ?? '').trim() },
  )

  return response.data
}

/**
 * Request corrected or replacement documents.
 */
export async function requestAdminVerificationResubmission(
  providerId,
  reason,
) {
  const response = await apiClient.post(
    `${providerPath(providerId)}/request-resubmission`,
    { reason: String(reason ?? '').trim() },
  )

  return response.data
}
