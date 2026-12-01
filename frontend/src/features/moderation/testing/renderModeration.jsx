import { render } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'

import { ToastProvider } from '../../../shared/components/feedback'
import { AreaAccessContext } from '../../disputes-admin/access/accessContexts'

// jsdom does not implement the native <dialog> methods the shared Modal uses; provide minimal behaviour.
if (typeof HTMLDialogElement !== 'undefined') {
  HTMLDialogElement.prototype.showModal =
    HTMLDialogElement.prototype.showModal ||
    function showModal() {
      this.open = true
    }
  HTMLDialogElement.prototype.close =
    HTMLDialogElement.prototype.close ||
    function close() {
      this.open = false
      this.dispatchEvent(new Event('close'))
    }
}

/**
 * Renders a moderation page inside a data router with the given admin area's access, so the same component can be
 * verified for MODERATOR (canEdit) and SUPER_ADMIN (view-only, canEdit=false).
 *
 * @param {object} opts
 * @param {string} [opts.routePath] the route pattern (e.g. '/admin/moderator/moderation/reported-content/:id')
 * @param {string} [opts.path]      the initial URL to visit
 */
export function renderModeration(Page, { routePath = '/*', path = '/', area = 'MODERATOR', canEdit = true } = {}) {
  const access = { area, mode: canEdit ? 'edit' : 'view', canEdit, isViewOnly: !canEdit }
  const router = createMemoryRouter(
    [
      {
        path: routePath,
        element: (
          <AreaAccessContext.Provider value={access}>
            <ToastProvider>
              <Page />
            </ToastProvider>
          </AreaAccessContext.Provider>
        ),
      },
    ],
    { initialEntries: [path] },
  )
  render(<RouterProvider router={router} />)
  return router
}

export const excerpt = (text, overrides = {}) => ({
  available: true,
  contentType: 'MESSAGE',
  excerpt: text,
  authorId: 'author-123456',
  status: 'VISIBLE',
  ...overrides,
})

export const excerptUnavailable = (contentType = 'MESSAGE') => ({
  available: false,
  contentType,
  excerpt: null,
  authorId: null,
  status: null,
})

export function caseRow(overrides = {}) {
  return {
    id: 'case-1',
    contentType: 'MESSAGE',
    contentRef: 'msg-1',
    content: excerpt('Call me outside the platform on 0771234567 for a direct discount'),
    reporterId: 'reporter-abcdef',
    flagSource: 'USER_REPORT',
    reason: 'OFF_PLATFORM',
    aiScore: 0.88,
    status: 'PENDING',
    decisionBy: null,
    decisionAt: null,
    createdAt: '2026-03-24T10:42:00Z',
    ...overrides,
  }
}

export function queuePage(
  rows = [caseRow()],
  { totalElements = rows.length, page = 0, size = 6, thresholds = { flag: 0.6, highRisk: 0.85 } } = {},
) {
  return {
    content: rows,
    page,
    size,
    totalElements,
    totalPages: Math.max(1, Math.ceil(totalElements / size)),
    thresholds,
  }
}

export function caseDetail(overrides = {}) {
  return {
    id: 'case-1',
    contentType: 'MESSAGE',
    contentRef: 'msg-1',
    targetId: 'author-123456',
    content: excerpt('Call me outside the platform on 0771234567 for a direct discount'),
    aiAssistance: {
      available: true,
      score: 0.88,
      intentLabel: 'CONTACT_SHARING',
      intentConfidence: 0.94,
      regexMatched: true,
      matchedPatterns: ['PHONE', 'OFF_PLATFORM'],
      flagged: true,
      highRisk: true,
      advisoryNote: 'Advisory only — a moderator decides whether to act (BR-016).',
    },
    reporterId: 'reporter-abcdef',
    flagSource: 'USER_REPORT',
    reason: 'OFF_PLATFORM',
    reporterNote: 'Phone number shared to take the deal off-platform.',
    status: 'PENDING',
    decisionBy: null,
    decisionAt: null,
    decisionNote: null,
    previousInfractions: 0,
    createdAt: '2026-03-24T10:42:00Z',
    ...overrides,
  }
}

export function dashboardData(overrides = {}) {
  return {
    pendingCount: 12,
    flaggedByAi: 5,
    hiddenThisWeek: 9,
    rejectedThisWeek: 4,
    reportsPerDay: Array.from({ length: 14 }, (_, i) => ({ day: `2026-03-${11 + i}`, count: (i % 5) + 1 })),
    reportsByReason: [
      { reason: 'ABUSIVE', count: 11 },
      { reason: 'SPAM', count: 8 },
      { reason: 'FRAUD', count: 6 },
      { reason: 'OTHER', count: 5 },
    ],
    latestPending: [caseRow()],
    thresholds: { flag: 0.6, highRisk: 0.85 },
    ...overrides,
  }
}

export function apiError(status, error, message = error) {
  return Object.assign(new Error(error), { response: { status, data: { status, error, message } } })
}
