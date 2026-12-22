import { afterEach, describe, expect, it, vi } from 'vitest'

import { apiClient, normalizeError } from '../../../shared/services/apiClient'
import {
  cancelBooking,
  clearProviderCache,
  createBooking,
  getDistricts,
  getProviderSummary,
  listCustomerBookings,
  isRequestCancelled,
  parseBookingError,
} from '../services/bookingApi'

afterEach(() => {
  vi.restoreAllMocks()
  clearProviderCache()
})

describe('bookingApi', () => {
  it('lists customer bookings with the statuses as one comma-separated parameter', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValue({ data: { content: [] } })
    await listCustomerBookings({ statuses: ['CONFIRMED', 'IN_PROGRESS'], page: 1, size: 10 })
    expect(get).toHaveBeenCalledWith('/bookings/customer', {
      params: { page: 1, size: 10, status: 'CONFIRMED,IN_PROGRESS' },
      signal: undefined,
    })
  })

  it('sends a booking request without add-ons and with trimmed notes; customer and price come from the server', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({ data: { id: 'b1' } })
    const address = { line1: '12 Flower Rd', city: 'Colombo 07', district: 'Colombo' }
    await createBooking({ providerId: 'p1', listingId: 'l1', slotStart: '2026-10-23T04:30:00Z', address, notes: '  ' })
    expect(post).toHaveBeenCalledWith('/bookings', {
      providerId: 'p1',
      listingId: 'l1',
      slotStart: '2026-10-23T04:30:00Z',
      addOnIds: [],
      address,
      notes: null,
    })
  })

  it('cancels with the reason code and an optional note', async () => {
    const post = vi.spyOn(apiClient, 'post').mockResolvedValue({ data: {} })
    await cancelBooking('b 1', { reason: 'OTHER', note: ' Moving house ' })
    expect(post).toHaveBeenCalledWith('/bookings/b%201/cancel', { reason: 'OTHER', note: 'Moving house', paidTermsId: null })

    // Paid booking: the confirmed preview terms are sent back (PR #90 F2).
    await cancelBooking('b1', { reason: 'CHANGE_OF_PLANS', paidTermsId: 'terms-50' })
    expect(post).toHaveBeenLastCalledWith('/bookings/b1/cancel', { reason: 'CHANGE_OF_PLANS', note: null, paidTermsId: 'terms-50' })
  })

  it('loads a provider name once and returns null (not an error) when it cannot be loaded', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValueOnce({ data: { name: 'Kamal Services', rating: 4.8 } })
    expect(await getProviderSummary('p1')).toMatchObject({ id: 'p1', name: 'Kamal Services', rating: 4.8 })
    expect(await getProviderSummary('p1')).toMatchObject({ name: 'Kamal Services' })
    expect(get).toHaveBeenCalledTimes(1)

    get.mockRejectedValueOnce(new Error('down'))
    expect(await getProviderSummary('p2')).toBeNull()
  })

  it('flattens and sorts districts from all provinces; a failure is thrown so the form can offer a retry', async () => {
    const get = vi.spyOn(apiClient, 'get').mockResolvedValueOnce({
      data: { provinces: [{ districts: ['Kandy', 'Colombo'] }, { districts: ['Galle', 'Colombo'] }] },
    })
    expect(await getDistricts()).toEqual(['Colombo', 'Galle', 'Kandy'])
    get.mockRejectedValueOnce(new Error('down'))
    await expect(getDistricts()).rejects.toThrow('down')
  })

  it('reads the backend error code from "error" and the text from "message"', () => {
    const parsed = parseBookingError({
      response: { status: 409, data: { error: 'SLOT_UNAVAILABLE', message: 'That time is no longer available' } },
    })
    expect(parsed).toEqual({
      status: 409,
      code: 'SLOT_UNAVAILABLE',
      message: 'That time is no longer available',
      fieldErrors: [],
    })
    expect(parseBookingError(new Error('Network Error'))).toMatchObject({ status: 0, code: null, message: null })
  })

  // WP05-DEF-006: the real apiClient rejects with normaliseError(axiosError), not the raw axios error.
  it('reads the code and message from the error shape the shared apiClient really rejects with', () => {
    const axiosError = {
      message: 'Request failed with status code 409',
      config: {},
      request: {},
      response: {
        status: 409,
        headers: {},
        data: {
          error: 'BOOKING_LIMIT_REACHED',
          message: 'Because of recent cancellations you can have only 1 pending request until 22 Dec 2026 10:00.',
          fieldErrors: [],
        },
      },
    }

    expect(parseBookingError(normalizeError(axiosError))).toEqual({
      status: 409,
      code: 'BOOKING_LIMIT_REACHED',
      message: 'Because of recent cancellations you can have only 1 pending request until 22 Dec 2026 10:00.',
      fieldErrors: [],
    })
  })

  it('keeps field errors and status from a normalised 400, and gives no code for a normalised network error', () => {
    const badRequest = normalizeError({
      message: 'Request failed with status code 400',
      request: {},
      response: {
        status: 400,
        headers: {},
        data: { error: 'VALIDATION_FAILED', message: 'Please check the form', fieldErrors: [{ field: 'notes' }] },
      },
    })
    expect(parseBookingError(badRequest)).toMatchObject({
      status: 400,
      code: 'VALIDATION_FAILED',
      fieldErrors: [{ field: 'notes' }],
    })

    const offline = normalizeError({ message: 'Network Error', request: {} })
    expect(parseBookingError(offline)).toMatchObject({ status: 0, code: null, message: null })
  })

  it('recognises a cancelled request also after apiClient normalised it', () => {
    const cancelled = normalizeError({ name: 'CanceledError', code: 'ERR_CANCELED', message: 'canceled', request: {} })
    expect(isRequestCancelled(cancelled)).toBe(true)
    expect(isRequestCancelled({ name: 'CanceledError' })).toBe(true)
    expect(isRequestCancelled(normalizeError({ message: 'Network Error', request: {} }))).toBe(false)
  })
})
