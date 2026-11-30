import { useCallback, useEffect, useRef, useState } from 'react'
import { getMyVerificationDocumentAccess } from '../services/providerProfileApi'

/**
 * Provider-owned secure document preview, independent from Admin preview.
 * Every open/close invalidates older async responses. AbortController also
 * cancels unnecessary requests when the HTTP client supports cancellation.
 */
export default function useProviderDocumentPreview() {
  const [previewDocument, setPreviewDocument] = useState(null)
  const [previewAccess, setPreviewAccess] = useState(null)
  const [previewError, setPreviewError] = useState('')
  const [previewLoading, setPreviewLoading] = useState(false)
  const activeRequest = useRef({ id: 0, controller: null })

  const closePreview = useCallback(() => {
    activeRequest.current.controller?.abort()
    activeRequest.current = { id: activeRequest.current.id + 1, controller: null }
    setPreviewDocument(null)
    setPreviewAccess(null)
    setPreviewError('')
    setPreviewLoading(false)
  }, [])

  const viewDocument = useCallback(async (document) => {
    if (!document?.id) return

    // Opening a new document invalidates the prior request, even when the
    // older promise later fulfills despite an abort signal.
    activeRequest.current.controller?.abort()
    const controller = new AbortController()
    const id = activeRequest.current.id + 1
    activeRequest.current = { id, controller }
    const isCurrent = () =>
      activeRequest.current.id === id &&
      activeRequest.current.controller === controller &&
      !controller.signal.aborted

    setPreviewDocument(document)
    setPreviewAccess(null)
    setPreviewError('')
    setPreviewLoading(true)

    try {
      const access = await getMyVerificationDocumentAccess(document.id, {
        signal: controller.signal,
      })
      if (isCurrent()) setPreviewAccess(access)
    } catch (failure) {
      if (isCurrent()) {
        setPreviewError(failure?.message || 'Unable to open this verification document.')
      }
    } finally {
      if (isCurrent()) setPreviewLoading(false)
    }
  }, [])

  // Prevent a late response from updating an already unmounted page.
  useEffect(() => () => {
    activeRequest.current.controller?.abort()
    activeRequest.current.id += 1
    activeRequest.current.controller = null
  }, [])

  return {
    previewDocument,
    previewAccess,
    previewError,
    previewLoading,
    viewDocument,
    closePreview,
  }
}
