/** Clear messages for the backend's moderation error codes (shown in toasts and inline). */
const CODE_MESSAGES = Object.freeze({
  MODERATION_ALREADY_REPORTED: 'There is already an open report for this content.',
  MODERATION_CASE_NOT_PENDING: 'This case has already been decided. Reload to see the latest state.',
  MODERATION_CASE_CONFLICT: 'The case was changed by someone else. Reload and try again.',
  MODERATION_CASE_NOT_FOUND: 'This case no longer exists.',
  CONTENT_MODERATION_UNAVAILABLE: 'The owning module could not take down this content. It was not hidden — please try again.',
  MODERATION_INVALID_STATUS: 'That status filter is not recognised.',
  MODERATION_INVALID_TYPE: 'That content type is not recognised.',
  MODERATION_EXPORT_SOURCE_UNAVAILABLE: 'The export source is temporarily unavailable. Please try again shortly.',
  ACCESS_DENIED: 'You do not have permission to do this.',
  UNAUTHORIZED: 'Your session has ended. Please sign in again.',
})

/** Normalises an Axios error to { status, code, message }. */
export function parseApiError(error) {
  const response = error?.response
  if (!response) {
    return {
      status: 0,
      code: 'NETWORK_ERROR',
      message: 'The server could not be reached. Check your connection and try again.',
    }
  }
  const body = response.data && typeof response.data === 'object' ? response.data : {}
  const code = body.error ?? null
  const known = code ? CODE_MESSAGES[code] : undefined
  let message = known
  if (!message) {
    message = typeof body.message === 'string' && body.message ? body.message : 'Something went wrong. Please try again.'
  }
  return { status: response.status, code, message }
}

export function isConflict(apiError) {
  return apiError?.status === 409
}
