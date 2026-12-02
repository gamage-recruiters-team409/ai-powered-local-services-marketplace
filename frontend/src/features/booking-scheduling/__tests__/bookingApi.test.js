import { afterEach, describe, expect, it, vi } from 'vitest'

import { apiClient } from '../../../shared/services/apiClient'
import {
  cancelBooking,
  clearProviderCache,
  createBooking,
  getDistricts,
  getProviderSummary,
  listCustomerBookings,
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
})
