import { onSessionExpired } from '../../../shared/services/apiClient'

/*
 * Booking form draft (address + notes) kept for this browser tab only, so "Change time" and a taken slot
 * (SLOT_UNAVAILABLE) do not lose what the customer typed.
 *
 * Privacy (PR #81 F1): a draft holds personal data, so it is
 *  - keyed by the signed-in customer AND the listing:  wp05.bookingDraft.v2.<customerId>.<listingId>
 *  - never written or read without a signed-in customer,
 *  - removed for every other customer whenever a customer opens the form,
 *  - removed completely on logout and when the session expires,
 *  - ignored after DRAFT_TTL_MS.
 */

const PREFIX = 'wp05.bookingDraft.'
const VERSION = 'v2.'
/** A draft older than this is treated as abandoned. */
export const DRAFT_TTL_MS = 2 * 60 * 60 * 1000

function storage() {
  try {
    return typeof window !== 'undefined' ? window.sessionStorage : null
  } catch {
    return null
  }
}

function keyOf(customerId, listingId) {
  return `${PREFIX}${VERSION}${encodeURIComponent(customerId)}.${encodeURIComponent(listingId)}`
}

function ownerPrefix(customerId) {
  return `${PREFIX}${VERSION}${encodeURIComponent(customerId)}.`
}

function draftKeys(store) {
  const keys = []
  for (let i = 0; i < store.length; i += 1) {
    const key = store.key(i)
    if (key && key.startsWith(PREFIX)) {
      keys.push(key)
    }
  }
  return keys
}

/** The saved form of this customer for this listing, or null (none, expired, unreadable or no customer). */
export function readDraft(customerId, listingId, now = Date.now()) {
  const store = storage()
  if (!store || !customerId || !listingId) {
    return null
  }
  try {
    const raw = store.getItem(keyOf(customerId, listingId))
    if (!raw) {
      return null
    }
    const saved = JSON.parse(raw)
    const fresh = typeof saved?.savedAt === 'number' && now - saved.savedAt <= DRAFT_TTL_MS
    const owned = saved?.customerId === customerId && saved?.listingId === listingId
    if (!fresh || !owned || typeof saved.form !== 'object' || saved.form === null) {
      store.removeItem(keyOf(customerId, listingId))
      return null
    }
    return saved.form
  } catch {
    return null
  }
}

export function writeDraft(customerId, listingId, form, now = Date.now()) {
  const store = storage()
  if (!store || !customerId || !listingId) {
    return
  }
  try {
    store.setItem(keyOf(customerId, listingId), JSON.stringify({ customerId, listingId, savedAt: now, form }))
  } catch {
    // storage full or blocked: the form still works, it is only not kept
  }
}

export function clearDraft(customerId, listingId) {
  const store = storage()
  if (!store || !customerId || !listingId) {
    return
  }
  try {
    store.removeItem(keyOf(customerId, listingId))
  } catch {
    // ignore
  }
}

/** Removes the drafts of every other customer (and old unscoped drafts) from this tab. */
export function clearOtherCustomersDrafts(customerId) {
  const store = storage()
  if (!store) {
    return
  }
  try {
    const own = customerId ? ownerPrefix(customerId) : null
    draftKeys(store)
      .filter((key) => !own || !key.startsWith(own))
      .forEach((key) => store.removeItem(key))
  } catch {
    // ignore
  }
}

/** Removes every booking draft from this tab (logout / session expired). */
export function clearAllDrafts() {
  clearOtherCustomersDrafts(null)
}

const clearOnSessionExpired = () => clearAllDrafts()
let channelInstalled = false

/**
 * Clears all drafts when the user logs out (the auth module announces it on the "auth" BroadcastChannel, which
 * also reaches other channel objects in this tab) or when the session expires. Safe to call many times; it only
 * listens to auth events and never changes them.
 */
export function installDraftCleanup() {
  try {
    // A Set inside apiClient: registering the same function again has no effect.
    onSessionExpired(clearOnSessionExpired)
  } catch {
    // apiClient without session events: drafts are still scoped per customer
  }
  if (channelInstalled || typeof BroadcastChannel === 'undefined') {
    return
  }
  channelInstalled = true
  try {
    const channel = new BroadcastChannel('auth')
    channel.addEventListener('message', (event) => {
      if (event?.data?.type === 'logout') {
        clearAllDrafts()
      }
    })
    // Never keep a Node test process alive only for this listener.
    channel.unref?.()
  } catch {
    // ignore
  }
}
