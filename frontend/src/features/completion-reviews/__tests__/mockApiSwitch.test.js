// F4 (PR #74): the in-memory mock APIs are used only in a development build with the explicit flag.
import { describe, expect, it } from 'vitest'

import { shouldUseCompletionMock } from '../api'

describe('F4 – mock API only in development', () => {
  it('uses the mock only with DEV and VITE_USE_COMPLETION_MOCK=true', () => {
    expect(shouldUseCompletionMock({ DEV: true, VITE_USE_COMPLETION_MOCK: 'true' })).toBe(true)
  })

  it('a production build always uses the real API, even if the flag is set by mistake', () => {
    expect(shouldUseCompletionMock({ DEV: false, PROD: true, VITE_USE_COMPLETION_MOCK: 'true' })).toBe(false)
  })

  it('development without the flag uses the real API', () => {
    expect(shouldUseCompletionMock({ DEV: true })).toBe(false)
    expect(shouldUseCompletionMock({ DEV: true, VITE_USE_COMPLETION_MOCK: 'false' })).toBe(false)
    expect(shouldUseCompletionMock(undefined)).toBe(false)
  })
})
