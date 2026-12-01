// @vitest-environment jsdom

import { fireEvent, screen } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import AdminAuditLogPage from '../pages/AdminAuditLogPage'
import { exportAdminAuditLogsCsv, getAdminAuditLogs } from '../services/adminConsoleApi'
import { renderAdminConsolePage } from '../testing/renderAdminConsole'

vi.mock('../services/adminConsoleApi', () => ({
  getAdminAuditLogs: vi.fn(),
  exportAdminAuditLogsCsv: vi.fn(),
  isRequestCancelled: () => false,
}))

const mockLogsData = {
  content: [
    {
      id: 'log-1',
      actorId: 'Alex Dawson',
      actorRole: 'Admin',
      action: 'USER_SUSPENDED',
      targetUserId: 'USR-8821',
      entityType: 'User',
      reason: 'Applied 14-day suspension for excessive repeat cancellations',
      fromStatus: 'ACTIVE',
      toStatus: 'SUSPENDED',
      createdAt: '2026-03-31T09:02:10Z',
    },
    {
      id: 'log-2',
      actorId: 'Priya Patel',
      actorRole: 'Support Admin',
      action: 'DISPUTE_RESOLVED',
      targetUserId: 'DSP-4092',
      entityType: 'Dispute',
      reason: 'Full refund $180.00 released to customer',
      createdAt: '2026-03-31T07:45:44Z',
    },
  ],
  totalElements: 428,
  totalPages: 22,
  page: 0,
  size: 20,
}

beforeEach(() => {
  getAdminAuditLogs.mockReset().mockResolvedValue(mockLogsData)
  exportAdminAuditLogsCsv.mockReset().mockResolvedValue({ data: 'col1,col2\nval1,val2' })
})

afterEach(() => vi.restoreAllMocks())

describe('AdminAuditLogPage', () => {
  it('renders audit log table with records, action labels, and pagination info', async () => {
    renderAdminConsolePage(AdminAuditLogPage)

    expect(await screen.findByRole('heading', { name: /Audit log/ })).toBeTruthy()
    expect(await screen.findByText('Alex Dawson')).toBeTruthy()
    expect(screen.getByText('USR-8821')).toBeTruthy()
    expect(screen.getByRole('cell', { name: 'User Suspended' })).toBeTruthy()
    expect(screen.getByText(/428 audit records/)).toBeTruthy()
  })

  it('filters by action type and triggers api refetch with new param', async () => {
    renderAdminConsolePage(AdminAuditLogPage)

    const select = await screen.findByLabelText(/Filter by action type/)
    fireEvent.change(select, { target: { value: 'DISPUTE_RESOLVED' } })

    expect(getAdminAuditLogs).toHaveBeenCalledWith(
      expect.objectContaining({ action: 'DISPUTE_RESOLVED' }),
      expect.any(AbortSignal),
    )
  })

  it('triggers CSV export call when Export button is clicked', async () => {
    renderAdminConsolePage(AdminAuditLogPage)

    const exportBtn = await screen.findByRole('button', { name: /Export Log \(CSV\)/ })
    fireEvent.click(exportBtn)

    expect(exportAdminAuditLogsCsv).toHaveBeenCalled()
  })

  it('resets filters when Reset filters button is clicked', async () => {
    renderAdminConsolePage(AdminAuditLogPage, { path: '/?action=USER_SUSPENDED' })

    const resetBtn = await screen.findByRole('button', { name: /Reset filters/ })
    fireEvent.click(resetBtn)

    expect(getAdminAuditLogs).toHaveBeenCalledWith(
      expect.objectContaining({ action: '' }),
      expect.any(AbortSignal),
    )
  })
})
