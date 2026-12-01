// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import { NotificationPreferencesTab } from '../components/NotificationPreferencesTab'
import * as api from '../services/notificationPreferencesApi'

const mockToast = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('../../../shared/components/feedback', async () => {
  const actual = await vi.importActual('../../../shared/components/feedback')
  return {
    ...actual,
    useToast: () => mockToast,
  }
})

vi.mock('../../auth/hooks/useAuth', () => ({
  useAuth: () => ({
    user: { id: 'cust-1', role: 'CUSTOMER' },
    isAuthenticated: true,
  }),
}))

vi.mock('../services/notificationPreferencesApi', async () => {
  const actual = await vi.importActual('../services/notificationPreferencesApi')
  return {
    ...actual,
    getNotificationPreferences: vi.fn(),
    updateNotificationPreferences: vi.fn(),
  }
})

function samplePreferences(reviewInvitation = false) {
  return {
    userId: 'cust-1',
    preferences: {
      PAYMENT_SUCCESSFUL: true,
      BOOKING_RESPONSE_REMINDER: true,
      REVIEW_INVITATION: reviewInvitation,
    },
    items: [
      {
        type: 'PAYMENT_SUCCESSFUL',
        label: 'Payment successful',
        description: 'Receipts for completed payments.',
        category: 'PAYMENT',
        emailEnabled: true,
        mandatory: true,
        defaultEnabled: true,
      },
      {
        type: 'BOOKING_RESPONSE_REMINDER',
        label: 'Booking response reminders',
        description: 'Reminder emails for pending booking requests.',
        category: 'REMINDER',
        emailEnabled: true,
        mandatory: false,
        defaultEnabled: true,
      },
      {
        type: 'REVIEW_INVITATION',
        label: 'Review invitations <img src=x>',
        description: 'Invitation emails asking you to review a service.',
        category: 'REVIEW',
        emailEnabled: reviewInvitation,
        mandatory: false,
        defaultEnabled: false,
      },
    ],
    updatedAt: null,
  }
}

describe('NotificationPreferencesTab', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    cleanup()
  })

  it('shows loading skeletons while preferences are loading', () => {
    api.getNotificationPreferences.mockReturnValueOnce(new Promise(() => {}))

    render(<NotificationPreferencesTab />)

    expect(screen.getAllByRole('status', { name: 'Loading' }).length).toBeGreaterThan(0)
  })

  it('shows error state with retry button and recovers on retry', async () => {
    api.getNotificationPreferences
      .mockRejectedValueOnce({ status: 503, message: 'Service unavailable' })
      .mockResolvedValueOnce(samplePreferences())

    render(<NotificationPreferencesTab />)

    await waitFor(() => {
      expect(screen.getByRole('alert')).toBeTruthy()
      expect(screen.getByText('Service unavailable')).toBeTruthy()
    })

    fireEvent.click(screen.getByRole('button', { name: 'Try again' }))

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Always on' })).toBeTruthy()
      expect(screen.getByRole('heading', { name: 'Optional emails' })).toBeTruthy()
    })
  })

  it('renders Always on locked card, Optional emails card, locked attempt message, and text-only labels', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(samplePreferences())

    const { container } = render(<NotificationPreferencesTab />)

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Always on' })).toBeTruthy()
    })

    // Text-only rendering: HTML tags in text are never parsed as DOM elements.
    expect(container.querySelector('img')).toBeNull()
    expect(screen.getByText('Review invitations <img src=x>')).toBeTruthy()

    const lockedToggle = screen.getByRole('switch', { name: /Payment successful/i })
    expect(lockedToggle.getAttribute('aria-checked')).toBe('true')
    expect(lockedToggle.getAttribute('aria-disabled')).toBe('true')

    fireEvent.click(lockedToggle)

    expect(
      screen.getByText('Payment successful is a required notification and cannot be turned off.'),
    ).toBeTruthy()
    expect(screen.getByRole('button', { name: 'Save changes' }).disabled).toBe(true)
  })

  it('tracks unsaved changes, reverts on Cancel, and saves with toast on Save changes', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(samplePreferences(false))
    api.updateNotificationPreferences.mockResolvedValueOnce(samplePreferences(true))

    render(<NotificationPreferencesTab />)

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Optional emails' })).toBeTruthy()
    })

    const optionalToggle = screen.getByRole('switch', { name: /Review invitations/i })
    expect(optionalToggle.getAttribute('aria-checked')).toBe('false')

    fireEvent.click(optionalToggle)
    expect(optionalToggle.getAttribute('aria-checked')).toBe('true')
    expect(screen.getByText('You have unsaved changes.')).toBeTruthy()

    fireEvent.click(screen.getByRole('button', { name: 'Cancel' }))
    expect(optionalToggle.getAttribute('aria-checked')).toBe('false')
    expect(screen.queryByText('You have unsaved changes.')).toBeNull()

    fireEvent.click(optionalToggle)
    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }))

    await waitFor(() => {
      expect(api.updateNotificationPreferences).toHaveBeenCalledWith({
        BOOKING_RESPONSE_REMINDER: true,
        REVIEW_INVITATION: true,
      })
      expect(mockToast.success).toHaveBeenCalledWith('Notification preferences saved.')
    })
  })

  it('shows save error alert if backend rejects with 422', async () => {
    api.getNotificationPreferences.mockResolvedValueOnce(samplePreferences(false))
    api.updateNotificationPreferences.mockRejectedValueOnce({
      status: 422,
      code: 'MANDATORY_NOTIFICATION_TYPE',
      message: 'Mandatory notification email cannot be disabled',
    })

    render(<NotificationPreferencesTab />)

    await waitFor(() => {
      expect(screen.getByRole('heading', { name: 'Optional emails' })).toBeTruthy()
    })

    fireEvent.click(screen.getByRole('switch', { name: /Review invitations/i }))
    fireEvent.click(screen.getByRole('button', { name: 'Save changes' }))

    await waitFor(() => {
      expect(screen.getByText('Mandatory notification email cannot be disabled')).toBeTruthy()
    })
    expect(mockToast.success).not.toHaveBeenCalled()
  })
})
