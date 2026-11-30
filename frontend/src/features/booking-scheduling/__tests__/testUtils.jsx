import { render } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'

import { ToastProvider } from '../../../shared/components/feedback'

// Native <dialog> support for jsdom (the shared Modal uses showModal / close).
if (typeof HTMLDialogElement !== 'undefined') {
  if (typeof HTMLDialogElement.prototype.showModal !== 'function') {
    HTMLDialogElement.prototype.showModal = function showModal() {
      this.setAttribute('open', '')
    }
  }
  if (typeof HTMLDialogElement.prototype.close !== 'function') {
    HTMLDialogElement.prototype.close = function close() {
      this.removeAttribute('open')
    }
  }
}

/** Renders {@code routes} at {@code path} with the toast provider; returns the router to inspect navigation. */
export function renderRoutes(routes, path) {
  const router = createMemoryRouter(
    [...routes, { path: '*', element: <p>Other page</p> }],
    { initialEntries: [path] },
  )
  render(
    <ToastProvider>
      <RouterProvider router={router} />
    </ToastProvider>,
  )
  return router
}

export const LISTING = Object.freeze({
  id: 'l1',
  providerId: 'p1',
  categoryName: 'Cleaning',
  title: 'Deep House Cleaning',
  pricingModel: 'FIXED',
  basePrice: 6500,
  durationMin: 180,
  district: 'Colombo',
  serviceAreas: ['Colombo', 'Gampaha'],
  status: 'ACTIVE',
  availableForBooking: true,
})

export const PROVIDER = Object.freeze({ id: 'p1', name: 'Kamal Services', rating: 4.8, reviewCount: 120 })

export function slot(date, hhmm) {
  const start = new Date(`${date}T${hhmm}:00+05:30`)
  const end = new Date(start.getTime() + 180 * 60000)
  const [h, m] = hhmm.split(':').map(Number)
  const endH = String(h + 3).padStart(2, '0')
  return { start: start.toISOString(), end: end.toISOString(), localStart: hhmm, localEnd: `${endH}:${String(m).padStart(2, '0')}` }
}
