
import { beforeEach, describe, expect, it, vi } from 'vitest'

import apiClient from '../../../shared/services/apiClient'
import {
  approveAdminVerification,
  getAdminPendingVerifications,
  getAdminVerificationDetails,
  getAdminVerificationDocumentAccess,
  getAdminVerificationReviewQueue,
  rejectAdminVerification,
  requestAdminVerificationResubmission,
  startAdminVerificationReview,
} from './adminVerificationApi'

vi.mock('../../../shared/services/apiClient', () => ({
  default: {
    get: vi.fn(),
    post: vi.fn(),
  },
}))

const BASE_PATH = '/admin/provider-verifications'

describe('WP02 Admin Verification API', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('retrieves the existing pending queue', async () => {
    const items = [{ providerId: 'provider-1' }]
    apiClient.get.mockResolvedValue({ data: items })

    const result = await getAdminPendingVerifications()

    expect(apiClient.get).toHaveBeenCalledWith(BASE_PATH, {
      signal: undefined,
    })
    expect(result).toEqual(items)
  })

  it('uses the separate review queue endpoint', async () => {
    const items = [
      {
        providerId: 'provider-1',
        status: 'RESUBMISSION_REQUESTED',
      },
    ]

    apiClient.get.mockResolvedValue({ data: items })

    const result = await getAdminVerificationReviewQueue()

    expect(apiClient.get).toHaveBeenCalledWith(
      `${BASE_PATH}/review-queue`,
      { signal: undefined },
    )
    expect(result).toEqual(items)
  })

  it('supports cancellation signals for queue requests', async () => {
    const controller = new AbortController()
    apiClient.get.mockResolvedValue({ data: [] })

    await getAdminVerificationReviewQueue({
      signal: controller.signal,
    })

    expect(apiClient.get).toHaveBeenCalledWith(
      `${BASE_PATH}/review-queue`,
      { signal: controller.signal },
    )
  })

  it('retrieves a provider verification case', async () => {
    const details = { providerId: 'provider-1' }
    apiClient.get.mockResolvedValue({ data: details })

    const result = await getAdminVerificationDetails('provider-1')

    expect(apiClient.get).toHaveBeenCalledWith(
      `${BASE_PATH}/provider-1`,
      { signal: undefined },
    )
    expect(result).toEqual(details)
  })

  it('retrieves authorized temporary document access', async () => {
    const access = {
      accessUrl: 'https://example.test/private-document',
    }

    apiClient.get.mockResolvedValue({ data: access })

    const result = await getAdminVerificationDocumentAccess(
      'provider-1',
      'document-1',
    )

    expect(apiClient.get).toHaveBeenCalledWith(
      `${BASE_PATH}/provider-1/documents/document-1/access`,
      { signal: undefined },
    )
    expect(result).toEqual(access)
  })

  it('starts verification review', async () => {
    apiClient.post.mockResolvedValue({
      data: { status: 'UNDER_REVIEW' },
    })

    const result = await startAdminVerificationReview('provider-1')

    expect(apiClient.post).toHaveBeenCalledWith(
      `${BASE_PATH}/provider-1/start-review`,
    )
    expect(result.status).toBe('UNDER_REVIEW')
  })

  it('approves provider verification', async () => {
    apiClient.post.mockResolvedValue({
      data: { status: 'APPROVED' },
    })

    const result = await approveAdminVerification('provider-1')

    expect(apiClient.post).toHaveBeenCalledWith(
      `${BASE_PATH}/provider-1/approve`,
    )
    expect(result.status).toBe('APPROVED')
  })

  it('submits a trimmed rejection reason', async () => {
    apiClient.post.mockResolvedValue({
      data: { status: 'REJECTED' },
    })

    await rejectAdminVerification(
      'provider-1',
      '  Identification document is unclear  ',
    )

    expect(apiClient.post).toHaveBeenCalledWith(
      `${BASE_PATH}/provider-1/reject`,
      { reason: 'Identification document is unclear' },
    )
  })

  it('submits a trimmed resubmission reason', async () => {
    apiClient.post.mockResolvedValue({
      data: { status: 'RESUBMISSION_REQUESTED' },
    })

    await requestAdminVerificationResubmission(
      'provider-1',
      '  Upload an updated certificate  ',
    )

    expect(apiClient.post).toHaveBeenCalledWith(
      `${BASE_PATH}/provider-1/request-resubmission`,
      { reason: 'Upload an updated certificate' },
    )
  })

  it('rejects an invalid provider ID before calling the API', async () => {
    await expect(
      getAdminVerificationDetails('  '),
    ).rejects.toThrow('A valid provider ID is required')

    expect(apiClient.get).not.toHaveBeenCalled()
  })

  it('rejects an invalid document ID before calling the API', async () => {
    await expect(
      getAdminVerificationDocumentAccess('provider-1', ''),
    ).rejects.toThrow('A valid document ID is required')

    expect(apiClient.get).not.toHaveBeenCalled()
  })

  it('encodes route parameters safely', async () => {
    apiClient.get.mockResolvedValue({ data: {} })

    await getAdminVerificationDocumentAccess(
      'provider/1',
      'document/2',
    )

    expect(apiClient.get).toHaveBeenCalledWith(
      `${BASE_PATH}/provider%2F1/documents/document%2F2/access`,
      { signal: undefined },
    )
  })
})
