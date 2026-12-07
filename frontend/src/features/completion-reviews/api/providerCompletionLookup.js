/**
 * Data for the provider's completed Service Completion card (WP08), read with the existing APIs:
 * the booking's earnings (WP07 provider earnings) and the customer's review (WP08 provider reviews).
 * Every lookup returns null when nothing is found or the service cannot be read, so the card simply leaves
 * that panel out.
 */
import { getProviderEarningsTransactions, getProviderItemizedEarnings } from '../../payments-earnings/services/paymentsEarningsApi'
import { getProviderReviews } from './reviewApi'

export const PROVIDER_EARNINGS_URL = '/provider/earnings'

const PAGE_SIZE = 50
const MAX_PAGES = 4

/** Ledger event → payout state shown on the card (PENDING | ON_HOLD | RELEASED). */
const PAYOUT_STATE = {
  EARNING_PENDING: 'PENDING',
  EARNING_RELEASE_TO_PENDING: 'PENDING',
  EARNING_HOLD: 'ON_HOLD',
  EARNING_HOLD_FROM_PENDING: 'ON_HOLD',
  EARNING_AVAILABLE: 'RELEASED',
  EARNING_RELEASE: 'RELEASED',
}

/** Reads pages until `pick` finds something or there are no more pages (at most MAX_PAGES). */
async function findInPages(readPage, pick) {
  for (let page = 0; page < MAX_PAGES; page += 1) {
    const data = await readPage(page, PAGE_SIZE)
    const found = pick(data?.content ?? [])
    if (found != null) return found
    if (!data || page + 1 >= (data.totalPages ?? 0)) return null
  }
  return null
}

export function formatAmount(amount, currency = 'LKR') {
  const value = Number(amount)
  if (!Number.isFinite(value)) return null
  return `${currency} ${value.toLocaleString('en-US', { minimumFractionDigits: 0, maximumFractionDigits: 2 })}`
}

/** { amountLabel, payoutStatus, url } for the booking, or null. */
export async function findBookingEarnings(bookingId) {
  if (!bookingId) return null
  try {
    const item = await findInPages(getProviderItemizedEarnings,
      (content) => content.find((entry) => entry.bookingId === bookingId) ?? null)
    if (!item) return null
    const state = await findInPages(getProviderEarningsTransactions, (content) => {
      const events = content
        .filter((entry) => entry.bookingId === bookingId && PAYOUT_STATE[entry.eventType])
        .sort((a, b) => (Number(b.sequenceNumber ?? 0) - Number(a.sequenceNumber ?? 0))
          || String(b.createdAt ?? '').localeCompare(String(a.createdAt ?? '')))
      return events.length ? PAYOUT_STATE[events[0].eventType] : null
    }).catch(() => null)
    return {
      amountLabel: formatAmount(item.grossAmount, item.currency ?? 'LKR'),
      payoutStatus: state ?? 'PENDING',
      url: PROVIDER_EARNINGS_URL,
    }
  } catch {
    return null
  }
}

/** { id, customerName, rating, comment, status } of the customer's review of this booking, or null. */
export async function findBookingReview(bookingId) {
  if (!bookingId) return null
  try {
    const { reviews } = await getProviderReviews()
    const review = (reviews ?? []).find((item) => item.bookingId === bookingId)
    return review
      ? { id: review.id, customerName: review.customerName, rating: review.rating, comment: review.comment, status: review.status }
      : null
  } catch {
    return null
  }
}
