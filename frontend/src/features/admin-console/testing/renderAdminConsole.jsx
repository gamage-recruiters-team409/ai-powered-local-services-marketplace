import { render } from '@testing-library/react'
import { createMemoryRouter, RouterProvider } from 'react-router-dom'
import { ToastProvider } from '../../../shared/components/feedback'
import { AreaAccessContext } from '../../disputes-admin/access/accessContexts'

// jsdom dialog polyfill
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
 * Renders an admin console page inside a memory router with ADMIN access context.
 */
export function renderAdminConsolePage(
  Page,
  { path = '/', canEdit = true, area = 'ADMIN' } = {},
) {
  const access = {
    area,
    mode: canEdit ? 'edit' : 'view',
    canEdit,
    isViewOnly: !canEdit,
  }

  const router = createMemoryRouter(
    [
      {
        path: '*',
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

export function mockAdminDashboardData(overrides = {}) {
  return {
    openDisputes: {
      value: 18,
      available: true,
      source: 'DisputeService',
      deltaPct: null,
      metadata: { deltaToday: 2, highPriorityCount: 3 },
    },
    appealsWaiting: {
      value: 3,
      available: true,
      source: 'DisputeAppealService',
      deltaPct: null,
      metadata: { urgent: true },
    },
    reportedContent: {
      value: null,
      available: false,
      source: 'WP06 Messaging / WP08 Reviews',
      reason: 'Facade not exposed',
      deltaPct: null,
      metadata: {},
    },
    overdueBookings: {
      value: 7,
      available: true,
      source: 'OperationsDashboardService',
      deltaPct: null,
      metadata: {},
    },
    disputesRaisedVsResolved: {
      available: true,
      source: 'DisputeRepository',
      resolutionVelocityPct: 14.0,
      avgResolutionHours: 18.4,
      series: [
        { date: 'Day 1', raised: 2, resolved: 3 },
        { date: 'Day 7', raised: 4, resolved: 5 },
        { date: 'Day 14', raised: 6, resolved: 5 },
        { date: 'Day 21', raised: 8, resolved: 7 },
        { date: 'Day 30', raised: 5, resolved: 8 },
      ],
    },
    disputesByReason: {
      available: true,
      source: 'DisputeRepository',
      totalCases: 142,
      highestFrictionCategory: 'Domestic cleaning',
      distribution: [
        { reason: 'NO_SHOW', label: 'No-show', count: 60, percentage: 42.0 },
        { reason: 'POOR_QUALITY', label: 'Poor quality', count: 40, percentage: 28.0 },
        { reason: 'PAYMENT_ISSUE', label: 'Payment issue', count: 26, percentage: 18.0 },
        { reason: 'OTHER', label: 'Other', count: 16, percentage: 12.0 },
      ],
    },
    recentDisputes: [
      {
        disputeId: 'dsp-1042',
        caseId: 'DSP-1042',
        customerName: 'Sarah Jenkins',
        providerName: 'CleanPro Ltd',
        reason: 'Poor quality',
        status: 'UNDER_REVIEW',
        raisedAt: new Date(Date.now() - 2 * 3600 * 1000).toISOString(),
        highPriority: true,
      },
      {
        disputeId: 'dsp-1039',
        caseId: 'DSP-1039',
        customerName: 'David Silva',
        providerName: 'FixMaster Plumbing',
        reason: 'No-show',
        status: 'APPEALED',
        raisedAt: new Date(Date.now() - 5 * 3600 * 1000).toISOString(),
        highPriority: false,
      },
    ],
    needsAttention: {
      appealsWaiting: {
        count: 3,
        available: true,
        note: 'Oldest: 18h ago',
        targetPath: '/admin/admin/disputes?status=APPEALED',
      },
      overdueBookings: {
        count: 7,
        available: true,
        note: 'Action required within 4h',
        targetPath: '/admin/admin/overdue-bookings',
      },
      lateCases: {
        count: 5,
        available: true,
        note: 'Breaching response SLA',
        targetPath: '/admin/admin/late-cases',
      },
      repeatCancellations: {
        count: 4,
        available: true,
        note: 'Provider review triggered',
        targetPath: '/admin/admin/repeat-cancellations',
      },
      automatedDispatch: {
        status: 'ACTIVE',
        note: 'All 6 regional gateways active',
        healthy: true,
      },
    },
    ...overrides,
  }
}

export function mockProviderAnalyticsData(overrides = {}) {
  return {
    activeProviders: {
      value: null,
      available: false,
      source: 'WP02',
      reason: 'Facade not exposed',
      deltaPct: null,
      metadata: {},
    },
    averageRating: {
      value: null,
      available: false,
      source: 'WP08',
      reason: 'Facade not exposed',
      deltaPct: null,
      metadata: {},
    },
    completionRate: {
      value: null,
      available: false,
      source: 'WP05',
      reason: 'Facade not exposed',
      deltaPct: null,
      metadata: {},
    },
    cancellationRate: {
      value: null,
      available: false,
      source: 'WP05',
      reason: 'Facade not exposed',
      deltaPct: null,
      metadata: {},
    },
    topProvidersByBookings: {
      available: false,
      source: 'WP05',
      reason: 'WP05 Booking System aggregate not exposed',
      items: [],
    },
    completionRateHistory: {
      available: false,
      source: 'WP05',
      reason: 'WP05 Booking System history not exposed',
      benchmarkPct: 92.0,
      points: [],
    },
    providerDirectory: {
      rows: [
        {
          providerId: 'prv-8041',
          name: 'CoolAir Experts',
          category: 'HVAC & Air Conditioning',
          joinedDate: '2024-08-15T10:00:00Z',
          verified: true,
          bookings: { value: 142, available: true, source: 'BookingStatsFacade' },
          rating: { average: 4.9, reviewCount: 118, available: true, source: 'ReviewRatingFacade' },
          cancellationRate: { value: 1.8, available: true, source: 'BookingStatsFacade' },
          disputes: { total: 1, underReview: 0, resolved: 1, available: true, source: 'DisputeRepository' },
        },
        {
          providerId: 'prv-6290',
          name: 'QuickPipe Plumbers',
          category: 'Plumbing & Pipe Repair',
          joinedDate: '2024-09-01T10:00:00Z',
          verified: true,
          bookings: { value: 128, available: true, source: 'BookingStatsFacade' },
          rating: { average: 4.7, reviewCount: 94, available: true, source: 'ReviewRatingFacade' },
          cancellationRate: { value: 2.4, available: true, source: 'BookingStatsFacade' },
          disputes: { total: 2, underReview: 0, resolved: 2, available: true, source: 'DisputeRepository' },
        },
      ],
      page: 0,
      size: 20,
      totalElements: 2,
      totalPages: 1,
    },
    ...overrides,
  }
}
