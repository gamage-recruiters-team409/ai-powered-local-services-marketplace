// @vitest-environment jsdom
import { act, renderHook, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { useNotificationPreferences } from '../hooks/useNotificationPreferences'
import * as api from '../services/notificationPreferencesApi'

const authState = vi.hoisted(() => ({
  current: {
    user: { id: 'user-1', role: 'CUSTOMER' },
    isAuthenticated: true,
  },
}))

vi.mock('../../auth/hooks/useAuth', () => ({
  useAuth: () => authState.current,
}))

vi.mock('../services/notificationPreferencesApi', async () => {
  const actual = await vi.importActual('../services/notificationPreferencesApi')
  return {
    ...actual,
    getNotificationPreferences: vi.fn(),
    updateNotificationPreferences: vi.fn(),
  }
})

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function makeResponse(userId, reviewInvitation = false, reminder = true) {
  return {
    userId,
    preferences: {
      PAYMENT_SUCCESSFUL: true,
      BOOKING_RESPONSE_REMINDER: reminder,
      REVIEW_INVITATION: reviewInvitation,
    },
    items: [
      {
        type: 'PAYMENT_SUCCESSFUL',
        label: 'Payment successful',
        description: 'Receipts for completed payments.',
        category: 'PAYMENT',
        emailEnabled: true,
        mandatory: true,
        defaultEnabled: true,
      },
      {
        type: 'BOOKING_RESPONSE_REMINDER',
        label: 'Booking response reminders',
        description: 'Reminder emails for pending requests.',
        category: 'REMINDER',
        emailEnabled: reminder,
        mandatory: false,
        defaultEnabled: true,
      },
      {
        type: 'REVIEW_INVITATION',
        label: 'Review invitations',
        description: 'Invitation emails to review completed services.',
        category: 'REVIEW',
        emailEnabled: reviewInvitation,
        mandatory: false,
        defaultEnabled: false,
      },
    ],
    updatedAt: null,
  }
}

describe('useNotificationPreferences', () => {
  beforeEach(() => {
    authState.current = {
      user: { id: 'user-1', role: 'CUSTOMER' },
      isAuthenticated: true,
    }
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.clearAllMocks()
  })

  it('loads preferences, tracks unsaved changes, and supports cancel', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(makeResponse('user-1', false, true))

    const { result } = renderHook(() => useNotificationPreferences())
    expect(result.current.loading).toBe(true)

    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.preferences.REVIEW_INVITATION).toBe(false)
    expect(result.current.hasUnsavedChanges).toBe(false)

    act(() => {
      result.current.togglePreference('REVIEW_INVITATION')
    })

    expect(result.current.preferences.REVIEW_INVITATION).toBe(true)
    expect(result.current.hasUnsavedChanges).toBe(true)

    act(() => {
      result.current.cancelChanges()
    })

    expect(result.current.preferences.REVIEW_INVITATION).toBe(false)
    expect(result.current.hasUnsavedChanges).toBe(false)
  })

  it('sets locked message when attempting to toggle mandatory type without modifying state', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(makeResponse('user-1'))

    const { result } = renderHook(() => useNotificationPreferences())
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => {
      result.current.togglePreference('PAYMENT_SUCCESSFUL')
    })

    expect(result.current.lockedMessage).toContain('cannot be turned off')
    expect(result.current.preferences.PAYMENT_SUCCESSFUL).toBe(true)
    expect(result.current.hasUnsavedChanges).toBe(false)
  })

  it('resets state on session change and ignores stale response from previous user', async () => {
    const firstReq = deferred()
    const secondReq = deferred()
    api.getNotificationPreferences
      .mockReturnValueOnce(firstReq.promise)
      .mockReturnValueOnce(secondReq.promise)

    const { result, rerender } = renderHook(() => useNotificationPreferences())
    expect(result.current.loading).toBe(true)

    authState.current = {
      user: { id: 'user-2', role: 'CUSTOMER' },
      isAuthenticated: true,
    }
    rerender()

    expect(result.current.loading).toBe(true)
    expect(result.current.items).toEqual([])

    await act(async () => {
      firstReq.resolve(makeResponse('user-1', true, false))
    })

    // Stale user-1 data must not leak into user-2 session.
    expect(result.current.items).toEqual([])
    expect(result.current.loading).toBe(true)

    await act(async () => {
      secondReq.resolve(makeResponse('user-2', false, true))
    })

    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.preferences.REVIEW_INVITATION).toBe(false)
    expect(result.current.preferences.BOOKING_RESPONSE_REMINDER).toBe(true)
  })

  it('clears state when user signs out', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(makeResponse('user-1', true, true))

    const { result, rerender } = renderHook(() => useNotificationPreferences())
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.items).toHaveLength(3)

    authState.current = { user: null, isAuthenticated: false }
    rerender()

    expect(result.current.loading).toBe(false)
    expect(result.current.items).toEqual([])
    expect(result.current.preferences).toEqual({})
    expect(result.current.hasUnsavedChanges).toBe(false)
  })

  it('ignores stale retry response and recovers on retry', async () => {
    api.getNotificationPreferences.mockRejectedValueOnce({ status: 500, message: 'Server error' })

    const { result } = renderHook(() => useNotificationPreferences())
    await waitFor(() => expect(result.current.error).not.toBeNull())

    const retryReq = deferred()
    api.getNotificationPreferences.mockReturnValueOnce(retryReq.promise)

    act(() => {
      result.current.retry()
    })
    expect(result.current.loading).toBe(true)

    await act(async () => {
      retryReq.resolve(makeResponse('user-1', false, true))
    })

    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.error).toBeNull()
    expect(result.current.items).toHaveLength(3)
  })

  it('ignores stale in-flight save response if user changes before save resolves', async () => {
    api.getNotificationPreferences
      .mockResolvedValueOnce(makeResponse('user-1', false, true))
      .mockResolvedValueOnce(makeResponse('user-2', false, true))
    const pendingSave = deferred()
    api.updateNotificationPreferences.mockReturnValueOnce(pendingSave.promise)

    const { result, rerender } = renderHook(() => useNotificationPreferences())
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => {
      result.current.togglePreference('REVIEW_INVITATION')
    })

    let saveOutcome
    act(() => {
      result.current.saveChanges().then((res) => {
        saveOutcome = res
      })
    })

    authState.current = { user: { id: 'user-2', role: 'CUSTOMER' }, isAuthenticated: true }
    rerender()

    await act(async () => {
      pendingSave.resolve(makeResponse('user-1', true, true))
    })

    await waitFor(() => expect(saveOutcome).toEqual({ ok: false, stale: true }))
    await waitFor(() => expect(result.current.loading).toBe(false))
    expect(result.current.preferences.REVIEW_INVITATION).toBe(false)
  })

  it('submits only modified optional preferences so concurrent edits in another session are not overwritten', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(makeResponse('user-1', false, true))
    // Another browser session disabled BOOKING_RESPONSE_REMINDER while this session only toggled REVIEW_INVITATION.
    api.updateNotificationPreferences.mockResolvedValueOnce(makeResponse('user-1', true, false))

    const { result } = renderHook(() => useNotificationPreferences())
    await waitFor(() => expect(result.current.loading).toBe(false))

    act(() => {
      result.current.togglePreference('REVIEW_INVITATION')
    })

    await act(async () => {
      await result.current.saveChanges()
    })

    expect(api.updateNotificationPreferences).toHaveBeenCalledWith({
      REVIEW_INVITATION: true,
    })
    expect(result.current.preferences.REVIEW_INVITATION).toBe(true)
    expect(result.current.preferences.BOOKING_RESPONSE_REMINDER).toBe(false)
    expect(result.current.hasUnsavedChanges).toBe(false)
  })

  it('aborts in-flight fetch on unmount and ignores late resolution', async () => {
    const pending = deferred()
    let capturedSignal = null
    api.getNotificationPreferences.mockImplementationOnce(({ signal }) => {
      capturedSignal = signal
      return pending.promise
    })

    const { unmount } = renderHook(() => useNotificationPreferences())
    expect(capturedSignal.aborted).toBe(false)

    unmount()
    expect(capturedSignal.aborted).toBe(true)

    await act(async () => {
      pending.resolve(makeResponse('user-1'))
    })
  })
})
