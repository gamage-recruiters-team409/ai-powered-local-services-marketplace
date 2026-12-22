import { useCallback, useEffect, useMemo, useRef, useState } from 'react'

import { useAuth } from '../../auth/hooks/useAuth'
import {
  getNotificationPreferences,
  isRequestCancelled,
  updateNotificationPreferences,
} from '../services/notificationPreferencesApi'

const EMPTY_RESULT = Object.freeze({
  sessionKey: null,
  data: null,
  error: null,
})

function buildSessionKey(userId, attempt) {
  return userId ? `${userId}:${attempt}` : null
}

/**
 * Loads and manages the signed-in user's notification email preferences with strict session isolation:
 * resets immediately when the user changes or signs out and ignores stale in-flight responses.
 */
export function useNotificationPreferences() {
  const { user, isAuthenticated } = useAuth()
  const userId = isAuthenticated && user?.id ? user.id : null

  const [attempt, setAttempt] = useState(0)
  const sessionKey = buildSessionKey(userId, attempt)

  const [fetchState, setFetchState] = useState(EMPTY_RESULT)
  const [draftState, setDraftState] = useState({ sessionKey: null, overrides: {} })
  const [savingState, setSavingState] = useState({ sessionKey: null, saving: false, saveError: '' })
  const [lockedState, setLockedState] = useState({ sessionKey: null, message: '' })

  const mountedRef = useRef(true)
  const activeSessionKeyRef = useRef(sessionKey)
  const loadSeqRef = useRef(0)
  const saveSeqRef = useRef(0)

  useEffect(() => {
    activeSessionKeyRef.current = sessionKey
  }, [sessionKey])

  useEffect(() => {
    mountedRef.current = true
    return () => {
      mountedRef.current = false
    }
  }, [])

  useEffect(() => {
    if (!sessionKey) {
      return undefined
    }

    const controller = new AbortController()
    const requestSeq = ++loadSeqRef.current
    const targetSessionKey = sessionKey

    getNotificationPreferences({ signal: controller.signal })
      .then((data) => {
        if (
          !mountedRef.current ||
          controller.signal.aborted ||
          activeSessionKeyRef.current !== targetSessionKey ||
          loadSeqRef.current !== requestSeq
        ) {
          return
        }
        setFetchState({ sessionKey: targetSessionKey, data, error: null })
        setDraftState({ sessionKey: targetSessionKey, overrides: {} })
      })
      .catch((err) => {
        if (
          !mountedRef.current ||
          controller.signal.aborted ||
          isRequestCancelled(err) ||
          activeSessionKeyRef.current !== targetSessionKey ||
          loadSeqRef.current !== requestSeq
        ) {
          return
        }
        setFetchState({
          sessionKey: targetSessionKey,
          data: null,
          error: {
            status: err?.status ?? null,
            code: err?.code ?? 'LOAD_ERROR',
            message: err?.message || 'Could not load notification preferences.',
          },
        })
      })

    return () => {
      controller.abort()
    }
  }, [sessionKey])

  const currentData = fetchState.sessionKey === sessionKey ? fetchState.data : null
  const currentError = fetchState.sessionKey === sessionKey ? fetchState.error : null
  const loading = Boolean(sessionKey) && fetchState.sessionKey !== sessionKey

  const items = useMemo(() => {
    return Array.isArray(currentData?.items) ? currentData.items : []
  }, [currentData])

  const savedMap = useMemo(() => {
    return currentData?.preferences && typeof currentData.preferences === 'object'
      ? currentData.preferences
      : {}
  }, [currentData])

  const overrides = useMemo(() => {
    return draftState.sessionKey === sessionKey ? draftState.overrides : {}
  }, [draftState, sessionKey])

  const draftPreferences = useMemo(() => {
    if (!currentData) {
      return {}
    }
    const merged = { ...savedMap }
    for (const [key, value] of Object.entries(overrides)) {
      merged[key] = value
    }
    return merged
  }, [currentData, savedMap, overrides])

  const hasUnsavedChanges = useMemo(() => {
    if (!currentData) {
      return false
    }
    return Object.entries(overrides).some(([key, value]) => savedMap[key] !== value)
  }, [currentData, overrides, savedMap])

  const saving = savingState.sessionKey === sessionKey && savingState.saving
  const saveError = savingState.sessionKey === sessionKey ? savingState.saveError : ''
  const lockedMessage = lockedState.sessionKey === sessionKey ? lockedState.message : ''

  const retry = useCallback(() => {
    if (!userId) {
      return
    }
    setLockedState({ sessionKey: null, message: '' })
    setSavingState({ sessionKey: null, saving: false, saveError: '' })
    setAttempt((value) => value + 1)
  }, [userId])

  const togglePreference = useCallback(
    (type) => {
      if (!sessionKey || !currentData) {
        return
      }
      const item = items.find((entry) => entry.type === type)
      if (!item) {
        return
      }
      if (item.mandatory) {
        setLockedState({
          sessionKey,
          message: `${item.label} is a required notification and cannot be turned off.`,
        })
        return
      }

      setLockedState({ sessionKey, message: '' })
      setSavingState((prev) =>
        prev.sessionKey === sessionKey ? { ...prev, saveError: '' } : prev,
      )
      setDraftState((prev) => {
        const baseOverrides = prev.sessionKey === sessionKey ? prev.overrides : {}
        const currentValue =
          type in baseOverrides ? baseOverrides[type] : Boolean(savedMap[type])
        const nextValue = !currentValue
        const nextOverrides = { ...baseOverrides }
        if (nextValue === Boolean(savedMap[type])) {
          delete nextOverrides[type]
        } else {
          nextOverrides[type] = nextValue
        }
        return { sessionKey, overrides: nextOverrides }
      })
    },
    [sessionKey, currentData, items, savedMap],
  )

  const cancelChanges = useCallback(() => {
    if (!sessionKey) {
      return
    }
    setDraftState({ sessionKey, overrides: {} })
    setLockedState({ sessionKey, message: '' })
    setSavingState({ sessionKey, saving: false, saveError: '' })
  }, [sessionKey])

  const clearLockedMessage = useCallback(() => {
    setLockedState({ sessionKey, message: '' })
  }, [sessionKey])

  const clearSaveError = useCallback(() => {
    setSavingState((prev) =>
      prev.sessionKey === sessionKey ? { ...prev, saveError: '' } : prev,
    )
  }, [sessionKey])

  const saveChanges = useCallback(async () => {
    if (!sessionKey || !currentData || !hasUnsavedChanges) {
      return { ok: false, skipped: true }
    }

    const optionalTypes = new Set(
      items.filter((item) => !item.mandatory).map((item) => item.type),
    )
    const optionalPayload = {}
    for (const [type, value] of Object.entries(overrides)) {
      if (optionalTypes.has(type) && savedMap[type] !== value) {
        optionalPayload[type] = Boolean(value)
      }
    }
    if (Object.keys(optionalPayload).length === 0) {
      return { ok: false, skipped: true }
    }

    const targetSessionKey = sessionKey
    const requestSeq = ++saveSeqRef.current
    setSavingState({ sessionKey: targetSessionKey, saving: true, saveError: '' })
    setLockedState({ sessionKey: targetSessionKey, message: '' })

    try {
      const updated = await updateNotificationPreferences(optionalPayload)
      if (
        !mountedRef.current ||
        activeSessionKeyRef.current !== targetSessionKey ||
        saveSeqRef.current !== requestSeq
      ) {
        return { ok: false, stale: true }
      }
      setFetchState({ sessionKey: targetSessionKey, data: updated, error: null })
      setDraftState({ sessionKey: targetSessionKey, overrides: {} })
      setSavingState({ sessionKey: targetSessionKey, saving: false, saveError: '' })
      return { ok: true, data: updated }
    } catch (err) {
      if (
        !mountedRef.current ||
        activeSessionKeyRef.current !== targetSessionKey ||
        saveSeqRef.current !== requestSeq
      ) {
        return { ok: false, stale: true }
      }
      const message =
        err?.code === 'MANDATORY_NOTIFICATION_TYPE'
          ? err.message || 'Required notification emails cannot be turned off.'
          : err?.message || 'Failed to save notification preferences.'
      setSavingState({ sessionKey: targetSessionKey, saving: false, saveError: message })
      return { ok: false, error: message }
    }
  }, [sessionKey, currentData, hasUnsavedChanges, items, overrides, savedMap])

  return {
    loading,
    saving,
    error: currentError,
    saveError,
    lockedMessage,
    items,
    preferences: draftPreferences,
    hasUnsavedChanges,
    togglePreference,
    cancelChanges,
    saveChanges,
    retry,
    clearLockedMessage,
    clearSaveError,
  }
}
