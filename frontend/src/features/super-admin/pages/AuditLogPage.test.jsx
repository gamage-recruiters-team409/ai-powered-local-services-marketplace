// @vitest-environment jsdom

import { screen, waitFor, fireEvent } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import AuditLogPage from './AuditLogPage'
import { getAdminAuditLogs, getAdminAuditLogSummary } from '../services/superAdminService'
import { auditLogsResponse, renderSuperAdminPage } from '../testing/renderSuperAdmin'

vi.mock('../services/superAdminService', () => ({
  getAdminAuditLogs: vi.fn(),
  getAdminAuditLogSummary: vi.fn(),
  isRequestCancelled: () => false,
}))

beforeEach(() => {
  getAdminAuditLogs.mockReset().mockResolvedValue(auditLogsResponse())
  getAdminAuditLogSummary.mockReset().mockResolvedValue({
    criticalMutations: {
      available: true,
      count: 42,
      actions: ['ADMIN_ACCOUNT_CREATED', 'ADMIN_ROLE_CHANGED', 'ADMIN_STATUS_CHANGED', 'PLATFORM_SETTINGS_UPDATED'],
    },
    ledgerHealth: {
      available: true,
      status: 'Append-only (write-only collection)',
      appendOnly: true,
      totalEvents: 248,
      oldestEventAt: '2026-11-01T08:00:00Z',
      newestEventAt: '2026-11-27T10:00:00Z',
      timestampsOrdered: true,
      reconciliationEvents: 0,
    },
  })
})

afterEach(() => vi.restoreAllMocks())

describe('Audit Log Page', () => {
  it('renders audit log title, badges and factual append-only policy card', async () => {
    renderSuperAdminPage(AuditLogPage)
    expect(await screen.findByRole('heading', { name: /Audit log/i })).toBeTruthy()
    expect(screen.getByText('Read-only')).toBeTruthy()
    expect(screen.getByText('Audit Trail Active')).toBeTruthy()

    // Real aggregate count, critical mutations, and factual ledger policy
    await waitFor(() => {
      expect(screen.getByText('248')).toBeTruthy() // Total audit events
      expect(screen.getByText('248 Total Events')).toBeTruthy()
      expect(screen.getByText('ACTIVE ACTORS')).toBeTruthy()
      expect(screen.getByText('42')).toBeTruthy()
      expect(screen.getByText('Append-only (write-only collection)')).toBeTruthy()
    })

    expect(screen.queryByText(/100% Immutable/i)).toBeNull()
    expect(screen.queryByText('Healthy')).toBeNull()
    expect(screen.getByText('Write-only collection · Not tamper-verified')).toBeTruthy()
  })

  it('shows 0 and factual policy when range is empty', async () => {
    getAdminAuditLogs.mockResolvedValue({ content: [], totalElements: 0, totalPages: 1, page: 0, size: 20 })
    getAdminAuditLogSummary.mockResolvedValue({
      criticalMutations: { available: true, count: 0, actions: [] },
      ledgerHealth: {
        available: true,
        status: 'Append-only (write-only collection)',
        appendOnly: true,
        totalEvents: 0,
        oldestEventAt: null,
        newestEventAt: null,
        timestampsOrdered: true,
        reconciliationEvents: 0,
      },
    })
    renderSuperAdminPage(AuditLogPage)
    await waitFor(() => {
      expect(screen.getByText('No critical events in range')).toBeTruthy()
      expect(screen.getByText('Write-only collection · No events in range')).toBeTruthy()
    })
    expect(screen.getByText('Append-only (write-only collection)')).toBeTruthy()
  })

  it('shows Unavailable when ledger summary is missing or fails (never defaults to Healthy/Immutable)', async () => {
    getAdminAuditLogSummary.mockRejectedValue(new Error('Summary endpoint unavailable'))
    renderSuperAdminPage(AuditLogPage)
    await waitFor(() => {
      expect(screen.getByText('Unavailable')).toBeTruthy()
      expect(screen.getByText('Ledger summary unavailable')).toBeTruthy()
    })
    expect(screen.queryByText(/100% Immutable/i)).toBeNull()
    expect(screen.queryByText('Healthy')).toBeNull()
  })

  it('surfaces unresolved reconciliation events as an open concern', async () => {
    getAdminAuditLogSummary.mockResolvedValue({
      criticalMutations: { available: true, count: 5, actions: [] },
      ledgerHealth: {
        available: true,
        status: 'Reconciliation Required',
        appendOnly: true,
        totalEvents: 50,
        oldestEventAt: '2026-11-01T08:00:00Z',
        newestEventAt: '2026-11-27T10:00:00Z',
        timestampsOrdered: true,
        reconciliationEvents: 3,
      },
    })
    renderSuperAdminPage(AuditLogPage)
    await waitFor(() => {
      expect(screen.getByText('Reconciliation Required')).toBeTruthy()
      expect(screen.getByText('3 unresolved reconciliation events')).toBeTruthy()
    })
  })

  it('renders table columns with time, actor, action, entity, and bracketed before/after pills', async () => {
    renderSuperAdminPage(AuditLogPage)
    expect(await screen.findByText('TIME')).toBeTruthy()
    expect(screen.getByText('ACTOR')).toBeTruthy()
    expect(screen.getByText('ACTION')).toBeTruthy()
    expect(screen.getByText('ENTITY')).toBeTruthy()
    expect(screen.getByText('BEFORE & AFTER')).toBeTruthy()

    // Real table data
    expect(screen.getAllByText('Account Created').length).toBeGreaterThan(0)
    expect(screen.getAllByText('Status Changed').length).toBeGreaterThan(0)
    expect(screen.getByText(/\[ACTIVE\]/i)).toBeTruthy()
    expect(screen.getByText(/\[SUSPENDED\]/i)).toBeTruthy()
    expect(screen.getByText(/\[Created \(SUPPORT_ADMIN\)\]/i)).toBeTruthy()
  })

  it('filters by action and actor', async () => {
    renderSuperAdminPage(AuditLogPage)
    expect(await screen.findByText('TIME')).toBeTruthy()

    const actionSelect = screen.getByLabelText(/Filter by action/i)
    fireEvent.change(actionSelect, { target: { value: 'ADMIN_STATUS_CHANGED' } })

    await waitFor(() => {
      expect(getAdminAuditLogs).toHaveBeenCalledWith(
        expect.objectContaining({ action: 'ADMIN_STATUS_CHANGED' }),
        expect.anything(),
      )
    })
  })

  it('displays real-time stream info and browser timezone', async () => {
    renderSuperAdminPage(AuditLogPage)
    expect(await screen.findByText('TIME')).toBeTruthy()

    expect(screen.getByText(/real-time execution stream/i)).toBeTruthy()
    expect(screen.getByText(/Timezone:/i)).toBeTruthy()
  })

  it('renders pagination and does not send empty/invalid date params', async () => {
    renderSuperAdminPage(AuditLogPage)
    expect(await screen.findByText('TIME')).toBeTruthy()

    // Real pagination text based on totalElements
    expect(screen.getByText(/Showing 1 to 20 of 248 audit entries/i)).toBeTruthy()

    // Verify initial load does not send invalid empty string dates to the API
    const calls = getAdminAuditLogs.mock.calls
    expect(calls.length).toBeGreaterThan(0)
    const initialCallArgs = calls[0][0]
    expect(initialCallArgs.from).toBeFalsy()
    expect(initialCallArgs.to).toBeFalsy()
  })

  it('handles load error with retry button', async () => {
    getAdminAuditLogs.mockRejectedValue(new Error('Network error'))
    renderSuperAdminPage(AuditLogPage)

    expect(await screen.findByText(/Audit logs could not be loaded/i)).toBeTruthy()
  })
})
