/**
 * @vitest-environment jsdom
 */
import { act, renderHook } from '@testing-library/react'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import useProviderDocumentPreview from './useProviderDocumentPreview'
import { getMyVerificationDocumentAccess } from '../services/providerProfileApi'

vi.mock('../services/providerProfileApi', () => ({
  getMyVerificationDocumentAccess: vi.fn(),
}))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((done, fail) => {
    resolve = done
    reject = fail
  })
  return { promise, resolve, reject }
}

const firstDocument = { id: 'doc-a', documentType: 'ID', originalFileName: 'A.pdf' }
const secondDocument = { id: 'doc-b', documentType: 'CERTIFICATE', originalFileName: 'B.pdf' }

describe('WP02 F2: secure provider preview request identity', () => {
  beforeEach(() => vi.clearAllMocks())

  it('ignores a delayed response from document A after switching to B', async () => {
    const requestA = deferred()
    const requestB = deferred()
    getMyVerificationDocumentAccess.mockImplementation((id) =>
      id === 'doc-a' ? requestA.promise : requestB.promise)
    const { result } = renderHook(() => useProviderDocumentPreview())

    let firstRequest
    let secondRequest
    act(() => { firstRequest = result.current.viewDocument(firstDocument) })
    act(() => { secondRequest = result.current.viewDocument(secondDocument) })

    expect(getMyVerificationDocumentAccess.mock.calls[0][1].signal.aborted).toBe(true)
    expect(getMyVerificationDocumentAccess.mock.calls[1][1].signal.aborted).toBe(false)
    await act(async () => {
      requestB.resolve({ accessUrl: 'https://example.test/b.pdf' })
      await secondRequest
    })
    await act(async () => {
      requestA.resolve({ accessUrl: 'https://example.test/a.pdf' })
      await firstRequest
    })

    expect(result.current.previewDocument.id).toBe('doc-b')
    expect(result.current.previewAccess.accessUrl).toBe('https://example.test/b.pdf')
    expect(result.current.previewLoading).toBe(false)
    expect(result.current.previewError).toBe('')
  })

  it('does not apply a response after preview is closed', async () => {
    const pending = deferred()
    getMyVerificationDocumentAccess.mockReturnValue(pending.promise)
    const { result } = renderHook(() => useProviderDocumentPreview())

    let request
    act(() => { request = result.current.viewDocument(firstDocument) })
    act(() => { result.current.closePreview() })
    expect(getMyVerificationDocumentAccess.mock.calls[0][1].signal.aborted).toBe(true)

    await act(async () => {
      pending.resolve({ accessUrl: 'https://example.test/a.pdf' })
      await request
    })
    expect(result.current.previewDocument).toBeNull()
    expect(result.current.previewAccess).toBeNull()
    expect(result.current.previewLoading).toBe(false)
  })

  it('does not show an error from a stale preview request', async () => {
    const requestA = deferred()
    const requestB = deferred()
    getMyVerificationDocumentAccess.mockImplementation((id) =>
      id === 'doc-a' ? requestA.promise : requestB.promise)
    const { result } = renderHook(() => useProviderDocumentPreview())

    let firstRequest
    let secondRequest
    act(() => { firstRequest = result.current.viewDocument(firstDocument) })
    act(() => { secondRequest = result.current.viewDocument(secondDocument) })
    await act(async () => {
      requestB.resolve({ accessUrl: 'https://example.test/b.pdf' })
      await secondRequest
    })
    await act(async () => {
      requestA.reject(new Error('First request failed'))
      await firstRequest
    })
    expect(result.current.previewDocument.id).toBe('doc-b')
    expect(result.current.previewError).toBe('')
    expect(result.current.previewAccess.accessUrl).toBe('https://example.test/b.pdf')
  })
})
