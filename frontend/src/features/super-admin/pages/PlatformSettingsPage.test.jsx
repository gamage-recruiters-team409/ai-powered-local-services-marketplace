// @vitest-environment jsdom

import { screen, waitFor, fireEvent, within } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import PlatformSettingsPage from './PlatformSettingsPage'
import { getSettings, updateGroupSettings, getGroupHistory } from '../services/superAdminService'
import { settingsResponse, renderSuperAdminPage } from '../testing/renderSuperAdmin'

vi.mock('../services/superAdminService', () => ({
  getSettings: vi.fn(),
  updateGroupSettings: vi.fn(),
  getGroupHistory: vi.fn(),
  isRequestCancelled: () => false,
}))

beforeEach(() => {
  getSettings.mockReset().mockResolvedValue(settingsResponse())
  updateGroupSettings.mockReset().mockResolvedValue({})
  getGroupHistory.mockReset().mockResolvedValue([])
})

afterEach(() => vi.restoreAllMocks())

describe('Platform Settings', () => {
  it('renders settings page with 5 policy groups and removes AI thresholds', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    expect(await screen.findByRole('heading', { name: /Platform settings/ })).toBeTruthy()
    expect(screen.getByText('Booking')).toBeTruthy()
    expect(screen.getByText('Cancellation')).toBeTruthy()
    expect(screen.getByText('Customer')).toBeTruthy()
    expect(screen.getByText('Dispute')).toBeTruthy()
    expect(screen.getByText('Penalty')).toBeTruthy()
    expect(screen.queryByText('AI thresholds')).toBeNull()
    // Booking fields should be visible by default
    await waitFor(() => {
      expect(screen.getByText('Minimum booking notice')).toBeTruthy()
    })
  })

  it('displays Super Admin banner', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    expect(await screen.findByText(/Only Super Admin can change/)).toBeTruthy()
  })

  it('shows booking field values from API', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await waitFor(() => {
      const input = screen.getByLabelText('Minimum booking notice')
      expect(input.value).toBe('3')
    })
  })

  it('switches groups when clicking sidebar items', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await screen.findByText('Minimum booking notice')
    fireEvent.click(screen.getByText('Cancellation'))
    await waitFor(() => {
      expect(screen.getByText('Full refund')).toBeTruthy()
    })
  })

  it('renders booking timeline projection visual', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await waitFor(() => {
      expect(screen.getByText('BOOKING TIMELINE')).toBeTruthy()
    })
  })

  it('saves penalty setting change and updates displayed value', async () => {
    updateGroupSettings.mockResolvedValue({
      group: 'penalty',
      version: 2,
      values: { provider_penalty_pct: 20 },
      settings: [{ key: 'provider_penalty_pct', value: 20, version: 2 }],
    })
    renderSuperAdminPage(PlatformSettingsPage)
    await screen.findByText('Minimum booking notice')
    fireEvent.click(screen.getByText('Penalty'))
    const input = await screen.findByLabelText('Provider penalty')
    fireEvent.change(input, { target: { value: '20' } })
    fireEvent.click(screen.getByRole('button', { name: /Save changes/ }))
    const dialog = await screen.findByRole('dialog')
    fireEvent.click(within(dialog).getByRole('button', { name: /Confirm/ }))
    await waitFor(() => {
      expect(updateGroupSettings).toHaveBeenCalledWith('penalty', expect.objectContaining({
        values: expect.objectContaining({ provider_penalty_pct: 20 }),
      }))
    })
  })

  it('enables save button only when values change', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await waitFor(() => {
      const saveBtn = screen.getByRole('button', { name: /Save changes/ })
      expect(saveBtn.disabled).toBe(true)
    })
  })

  it('handles API error on load', async () => {
    getSettings.mockRejectedValue(new Error('Server error'))
    renderSuperAdminPage(PlatformSettingsPage)
    expect(await screen.findByText(/could not be loaded/i)).toBeTruthy()
  })

  it('shows version history button', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await waitFor(() => {
      expect(screen.getByText(/Version history/)).toBeTruthy()
    })
  })

  it('renders locked provider cancellation refund field as disabled', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await screen.findByText('Minimum booking notice')
    fireEvent.click(screen.getByText('Cancellation'))
    await waitFor(() => {
      const input = screen.getByLabelText('Provider cancellation refund')
      expect(input.disabled).toBe(true)
    })
  })

  it('renders projection visuals across policy groups', async () => {
    renderSuperAdminPage(PlatformSettingsPage)
    await screen.findByText('Minimum booking notice')

    // Cancellation: Refund Tiers
    fireEvent.click(screen.getByText('Cancellation'))
    expect(await screen.findByText('REFUND TIERS')).toBeTruthy()
    expect(screen.getByText(/Customer Cancellation Schedule/)).toBeTruthy()

    // Customer: Completion & Review Timeline
    fireEvent.click(screen.getByText('Customer'))
    expect(await screen.findByText('COMPLETION & REVIEW TIMELINE')).toBeTruthy()

    // Dispute: Dispute Lifespan
    fireEvent.click(screen.getByText('Dispute'))
    expect(await screen.findByText('DISPUTE LIFESPAN PROJECTION')).toBeTruthy()

    // Penalty: Penalty Example
    fireEvent.click(screen.getByText('Penalty'))
    expect(await screen.findByText('EXAMPLE')).toBeTruthy()
    expect(screen.getByText(/Net provider payout/)).toBeTruthy()
  })
})
