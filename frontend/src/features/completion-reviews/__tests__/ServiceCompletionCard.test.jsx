// @vitest-environment jsdom
import { afterEach, describe, expect, it, vi } from 'vitest'
import { cleanup, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'

// These screen tests open dialogs and type text; slower PCs need more than the 5 s default.
vi.setConfig({ testTimeout: 20000 })

const calls = vi.hoisted(() => ({ customer: [], provider: [] }))

vi.mock('../components/CustomerCompletionSection', () => ({
  default: (props) => {
    calls.customer.push(props)
    return <div>customer-card</div>
  },
}))
vi.mock('../components/ServiceCompletionSection', () => ({
  default: (props) => {
    calls.provider.push(props)
    return <div>provider-card</div>
  },
}))

import { ServiceCompletionCard } from '..'

afterEach(() => {
  cleanup()
  calls.customer.length = 0
  calls.provider.length = 0
})

const renderCard = (props) =>
  render(
    <MemoryRouter>
      <ServiceCompletionCard bookingId="bk-1" slotStart="2026-11-21T04:00:00Z" {...props} />
    </MemoryRouter>,
  )

describe('ServiceCompletionCard (for the WP05 Booking Details pages)', () => {
  it.each(['PENDING_PROVIDER', 'AWAITING_PAYMENT', 'DECLINED', 'EXPIRED', 'CANCELLED_BY_CUSTOMER', 'CANCELLED_BY_PROVIDER'])(
    'renders nothing for %s',
    (status) => {
      const { container } = renderCard({ status, role: 'CUSTOMER' })
      expect(container.textContent).toBe('')
    },
  )

  it('shows the customer view with the booking, review links and dispute links', () => {
    const onStatusChange = vi.fn()
    renderCard({ status: 'COMPLETION_PENDING', role: 'CUSTOMER', slotEnd: '2026-11-21T06:00:00Z', onStatusChange, hasReview: true })

    expect(screen.getByText('customer-card')).toBeTruthy()
    const props = calls.customer.at(-1)
    expect(props.booking).toEqual({ id: 'bk-1', status: 'COMPLETION_PENDING', slotStart: '2026-11-21T04:00:00Z', slotEnd: '2026-11-21T06:00:00Z' })
    expect(props.hasReview).toBe(true)
    expect(props.disputeUrlFor('d 1')).toBe('/customer/disputes/d%201')
    props.onBookingStatusChange('COMPLETED')
    expect(onStatusChange).toHaveBeenCalledWith('COMPLETED')
  })

  it('shows the provider view from CONFIRMED with the provider dispute link', () => {
    renderCard({ status: 'CONFIRMED', role: 'PROVIDER', dispute: { id: 'd-9', status: 'OPEN' } })

    expect(screen.getByText('provider-card')).toBeTruthy()
    const props = calls.provider.at(-1)
    expect(props.booking.status).toBe('CONFIRMED')
    expect(props.dispute).toEqual({ url: '/provider/disputes/d-9', id: 'd-9', status: 'OPEN' })
  })

  it('OBS-005: passes the optional booking reference, service title and names on to the completion dialogs', () => {
    renderCard({
      status: 'CONFIRMED',
      role: 'PROVIDER',
      bookingRef: 'BK-1024',
      serviceTitle: 'Deep house cleaning',
      customerName: 'Nimal Perera',
      providerName: 'Kamal Silva',
    })

    expect(calls.provider.at(-1).booking).toEqual({
      id: 'bk-1',
      status: 'CONFIRMED',
      slotStart: '2026-11-21T04:00:00Z',
      slotEnd: null,
      ref: 'BK-1024',
      title: 'Deep house cleaning',
      customerName: 'Nimal Perera',
      providerName: 'Kamal Silva',
    })
  })

  it('renders nothing without a bookingId or with an unknown role', () => {
    expect(renderCard({ bookingId: '', status: 'COMPLETED', role: 'CUSTOMER' }).container.textContent).toBe('')
    cleanup()
    expect(renderCard({ status: 'COMPLETED', role: 'ADMIN' }).container.textContent).toBe('')
  })

  it('looks up the decided dispute itself for a dispute outcome status and passes it with the Dispute Details link', async () => {
    const decided = { id: 'd-7', status: 'RESOLVED', disputeStatus: 'RESOLVED', outcome: 'Full refund to the customer', canAppeal: true }
    const findDispute = vi.fn().mockResolvedValue(decided)
    renderCard({ status: 'REFUNDED', role: 'PROVIDER', findDispute })

    await waitFor(() => expect(calls.provider.at(-1).dispute).toEqual({ url: '/provider/disputes/d-7', ...decided }))
    expect(findDispute).toHaveBeenCalledWith('bk-1', expect.anything())
  })

  it('DISPUTED: looks up the open dispute, so the provider and the customer get the Dispute Details link', async () => {
    const findOpen = vi.fn().mockResolvedValue({ id: 'd-3', status: 'OPEN', disputeStatus: 'AWAITING_RESPONSE' })
    const findDispute = vi.fn()
    renderCard({ status: 'DISPUTED', role: 'PROVIDER', findOpen, findDispute })

    await waitFor(() => expect(calls.provider.at(-1).dispute).toMatchObject({ id: 'd-3', url: '/provider/disputes/d-3' }))
    expect(findDispute).not.toHaveBeenCalled()
  })

  it('provider, COMPLETED: passes the booking earnings and the customer review; the customer card does not look them up', async () => {
    const findEarnings = vi.fn().mockResolvedValue({ amountLabel: 'LKR 6,500', payoutStatus: 'PENDING', url: '/provider/earnings' })
    const findReview = vi.fn().mockResolvedValue({ customerName: 'Nimal Perera', rating: 5, status: 'PUBLISHED' })
    const findDispute = vi.fn().mockResolvedValue(null)
    renderCard({ status: 'COMPLETED', role: 'PROVIDER', findEarnings, findReview, findDispute })

    await waitFor(() => expect(calls.provider.at(-1).earnings).toMatchObject({ amountLabel: 'LKR 6,500' }))
    expect(calls.provider.at(-1).review).toMatchObject({ customerName: 'Nimal Perera' })

    cleanup()
    renderCard({ status: 'COMPLETED', role: 'CUSTOMER', findEarnings: vi.fn(), findReview: vi.fn(), findDispute })
    expect(calls.customer.at(-1).earnings).toBeUndefined()
  })

  it('does not look up a dispute when the page passes one or the status has no dispute outcome', () => {
    const findDispute = vi.fn().mockResolvedValue(null)
    renderCard({ status: 'COMPLETED', role: 'CUSTOMER', dispute: { id: 'd-1', status: 'OPEN' }, findDispute })
    renderCard({ status: 'IN_PROGRESS', role: 'PROVIDER', findDispute })
    expect(findDispute).not.toHaveBeenCalled()
  })
})
