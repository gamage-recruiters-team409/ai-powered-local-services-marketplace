import * as realApi from './completionApi'
import * as mockApi from './completionApi.mock'
import * as realReviewApi from './reviewApi'
import * as mockReviewApi from './reviewApi.mock'
import * as realModerationApi from './moderationApi'
import * as mockModerationApi from './moderationApi.mock'

/**
 * The in-memory mock APIs are used only in a development build (npm run dev / tests) AND with
 * VITE_USE_COMPLETION_MOCK=true in the local frontend/.env. A production build always uses the real backend,
 * even if the flag is set by mistake.
 */
export function shouldUseCompletionMock(env) {
  return env?.DEV === true && env?.VITE_USE_COMPLETION_MOCK === 'true'
}

export const useCompletionMock = shouldUseCompletionMock(import.meta.env)

export const completionApi = useCompletionMock ? mockApi : realApi

/** Turns an API error into a short message for the user. */
export function completionErrorMessage(error) {
  const data = error?.response?.data
  if (data?.message) {
    return data.message
  }
  if (error?.response?.status === 403) {
    return 'You are not allowed to do this for this booking.'
  }
  return 'Something went wrong. Please try again.'
}

// ---------------------------------------------------------------- reviews (S07–S09)

if (useCompletionMock) {
  mockReviewApi.seedDemoReviews()
}

/** Same switch as the completion API: VITE_USE_COMPLETION_MOCK=true uses the in-memory review data. */
export const reviewApi = useCompletionMock ? mockReviewApi : realReviewApi

/** Turns a review API error into a short message for the user. */
export function reviewErrorMessage(error) {
  const data = error?.response?.data
  if (data?.message) {
    return data.message
  }
  if (error?.response?.status === 403) {
    return 'You can only review your own bookings.'
  }
  return 'Something went wrong. Please try again.'
}

// ---------------------------------------------------------------- review moderation (S14–S16, admin)

if (useCompletionMock) {
  mockModerationApi.seedDemoModeration()
}

/** Same switch: VITE_USE_COMPLETION_MOCK=true uses the in-memory moderation data. */
export const moderationApi = useCompletionMock ? mockModerationApi : realModerationApi
