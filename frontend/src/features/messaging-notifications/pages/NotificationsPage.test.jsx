// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const unread = vi.hoisted(() => ({ notificationCount: 0, refresh: vi.fn() }));

vi.mock('../hooks/useUnreadCounts', () => ({
  useUnreadCounts: () => ({ notificationCount: unread.notificationCount, refresh: unread.refresh }),
}));

vi.mock('../services/notificationsApi', () => ({
  listNotifications: vi.fn(),
  markAllNotificationsRead: vi.fn(),
  markNotificationRead: vi.fn(),
}));

vi.mock('../../auth/hooks/useAuth', () => ({
  useAuth: () => ({ user: { id: 'cust-1', role: 'CUSTOMER' }, isAuthenticated: true }),
}));

vi.mock('../services/notificationPreferencesApi', async () => {
  const actual = await vi.importActual('../services/notificationPreferencesApi');
  return {
    ...actual,
    getNotificationPreferences: vi.fn(),
    updateNotificationPreferences: vi.fn(),
  };
});

import { ToastProvider } from '../../../shared/components/feedback';
import { getNotificationPreferences } from '../services/notificationPreferencesApi';
import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '../services/notificationsApi';
import NotificationsPage from './NotificationsPage';

function LocationDisplay() {
  return <p data-testid="location">{useLocation().pathname}</p>;
}

function notificationPage(content, { page = 0, totalElements = content.length, totalPages = 1 } = {}) {
  return { content, page, size: 10, totalElements, totalPages };
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={['/customer/notifications']}>
      <ToastProvider>
        <NotificationsPage />
        <LocationDisplay />
      </ToastProvider>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  unread.notificationCount = 0;
});

afterEach(() => {
  cleanup();
});

describe('NotificationsPage', () => {
  it('loads page zero with ten items and shows notification rows with unread dots', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', title: 'Booking accepted', message: 'Your booking is confirmed.', createdAt: '2026-11-28T10:00:00.000Z', read: false },
      { id: 'notice-2', title: 'Payment complete', message: 'Your payment was successful.', createdAt: '2026-11-28T09:00:00.000Z', read: true },
    ]));
    renderPage();

    expect(await screen.findByText('Booking accepted')).toBeTruthy();
    expect(screen.getByText('Your booking is confirmed.')).toBeTruthy();
    expect(screen.getAllByLabelText('Unread')).toHaveLength(1);
    expect(listNotifications).toHaveBeenCalledWith({ page: 0, size: 10, unread: false });
  });

  it('switches to Unread and reloads page zero with the unread filter', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-1', title: 'All notice', message: 'Message', read: true }]))
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-2', title: 'Unread notice', message: 'Message', read: false }]));
    renderPage();
    await screen.findByText('All notice');

    fireEvent.click(screen.getByRole('button', { name: 'Unread' }));

    expect(await screen.findByText('Unread notice')).toBeTruthy();
    expect(listNotifications).toHaveBeenLastCalledWith({ page: 0, size: 10, unread: true });
    expect(screen.getByRole('button', { name: 'Unread' }).getAttribute('aria-pressed')).toBe('true');
  });

  it('shows loading, both empty variants, and an error with Retry', async () => {
    let resolveRequest;
    listNotifications.mockImplementationOnce(() => new Promise((resolve) => { resolveRequest = resolve; }));
    renderPage();
    expect(screen.getByRole('status', { name: 'Loading notifications' })).toBeTruthy();

    await act(async () => {
      resolveRequest(notificationPage([]));
    });
    expect(await screen.findByText('No notifications yet')).toBeTruthy();

    listNotifications.mockResolvedValueOnce(notificationPage([]));
    fireEvent.click(screen.getByRole('button', { name: 'Unread' }));
    expect(await screen.findByText('You are all caught up')).toBeTruthy();

    listNotifications.mockRejectedValueOnce(new Error('Network unavailable'));
    fireEvent.click(screen.getByRole('button', { name: 'All' }));
    expect((await screen.findByRole('alert')).textContent).toContain('Network unavailable');

    listNotifications.mockResolvedValueOnce(notificationPage([]));
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(listNotifications).toHaveBeenCalledTimes(4));
  });

  it('updates an All-filter row after marking it read and refreshes unread counts', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([
        { id: 'notice-1', title: 'Booking accepted', message: 'Confirmed', read: false },
      ]))
      .mockResolvedValueOnce(notificationPage([
        { id: 'notice-1', title: 'Booking accepted', message: 'Confirmed', read: true },
      ]));
    markNotificationRead.mockResolvedValue({ read: true });
    renderPage();
    await screen.findByText('Booking accepted');

    fireEvent.click(screen.getByRole('button', { name: 'Mark as read' }));

    await waitFor(() => expect(markNotificationRead).toHaveBeenCalledWith('notice-1'));
    await waitFor(() => expect(unread.refresh).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.queryByRole('button', { name: 'Mark as read' })).toBeNull());
  });

  it('removes an Unread-filter row after marking it read and refreshes unread counts', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([]))
      .mockResolvedValueOnce(notificationPage([
        { id: 'notice-1', title: 'Unread booking', message: 'Confirmed', read: false },
      ]))
      .mockResolvedValueOnce(notificationPage([]));
    markNotificationRead.mockResolvedValue({ read: true });
    renderPage();
    await screen.findByText('No notifications yet');
    fireEvent.click(screen.getByRole('button', { name: 'Unread' }));
    await screen.findByText('Unread booking');

    fireEvent.click(screen.getByRole('button', { name: 'Mark as read' }));

    expect(await screen.findByText('You are all caught up')).toBeTruthy();
    await waitFor(() => expect(unread.refresh).toHaveBeenCalledTimes(1));
  });

  it('shows an error toast and leaves a row unchanged when marking it read fails', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', title: 'Booking accepted', message: 'Confirmed', read: false },
    ]));
    markNotificationRead.mockRejectedValue(new Error('Unavailable'));
    renderPage();
    await screen.findByText('Booking accepted');

    fireEvent.click(screen.getByRole('button', { name: 'Mark as read' }));

    expect(await screen.findByText('Could not mark notification as read')).toBeTruthy();
    expect(screen.getByRole('button', { name: 'Mark as read' })).toBeTruthy();
  });

  it('marks a row read and navigates to its notification target when row text is clicked', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', type: 'NEW_MESSAGE', bookingId: 'booking/a', title: 'New message', message: 'Reply received', read: false },
    ]));
    markNotificationRead.mockResolvedValue({ read: true });
    renderPage();
    const rowText = await screen.findByRole('button', { name: /New message/ });

    fireEvent.click(rowText);

    await waitFor(() => expect(markNotificationRead).toHaveBeenCalledWith('notice-1'));
    await waitFor(() => expect(screen.getByTestId('location').textContent).toBe('/customer/messages/booking%2Fa'));
  });

  it('marks all notifications read, reloads the page, refreshes counts, and disables the action without unread rows', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-1', title: 'First', message: 'New', read: false }]))
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-1', title: 'First', message: 'New', read: true }]));
    markAllNotificationsRead.mockResolvedValue({ updated: 1 });
    unread.notificationCount = 1;
    unread.refresh.mockImplementation(async () => { unread.notificationCount = 0; });
    renderPage();
    await screen.findByText('First');

    fireEvent.click(screen.getByRole('button', { name: 'Mark all as read' }));

    await waitFor(() => expect(markAllNotificationsRead).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(listNotifications).toHaveBeenCalledTimes(2));
    await waitFor(() => expect(unread.refresh).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByRole('button', { name: 'Mark all as read' }).disabled).toBe(true));
  });

  it('changes the page through pagination controls', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-1', title: 'First page', message: 'Message', read: true }], {
        totalElements: 11,
        totalPages: 2,
      }))
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-2', title: 'Second page', message: 'Message', read: true }], {
        page: 1,
        totalElements: 11,
        totalPages: 2,
      }));
    renderPage();
    await screen.findByText('First page');

    fireEvent.click(screen.getByRole('button', { name: '2' }));

    expect(await screen.findByText('Second page')).toBeTruthy();
    expect(listNotifications).toHaveBeenLastCalledWith({ page: 1, size: 10, unread: false });
  });

  it('returns to a valid unread page after reading its final row', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([], { totalElements: 11, totalPages: 2 }))
      .mockResolvedValueOnce(notificationPage([{ id: 'last', title: 'Last unread', message: 'Message', read: false }], {
        page: 1, totalElements: 11, totalPages: 2,
      }))
      .mockResolvedValueOnce(notificationPage([], { page: 1, totalElements: 10, totalPages: 1 }))
      .mockResolvedValueOnce(notificationPage([{ id: 'first', title: 'First unread', message: 'Message', read: false }], {
        page: 0, totalElements: 10, totalPages: 1,
      }));
    unread.notificationCount = 11;
    markNotificationRead.mockResolvedValue({ read: true });
    renderPage();
    await screen.findByText('No notifications yet');
    fireEvent.click(screen.getByRole('button', { name: 'Unread' }));
    await screen.findByRole('button', { name: '2' });
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await screen.findByText('Last unread');

    fireEvent.click(screen.getByRole('button', { name: 'Mark as read' }));

    expect(await screen.findByText('First unread')).toBeTruthy();
    expect(screen.queryByText('You are all caught up')).toBeNull();
  });

  it('marks all unread notifications from a later page and returns to page one', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([], { totalElements: 11, totalPages: 2 }))
      .mockResolvedValueOnce(notificationPage([{ id: 'first', title: 'First unread', message: 'Message', read: false }], {
        totalElements: 11, totalPages: 2,
      }))
      .mockResolvedValueOnce(notificationPage([{ id: 'last', title: 'Last unread', message: 'Message', read: false }], {
        page: 1, totalElements: 11, totalPages: 2,
      }))
      .mockResolvedValueOnce(notificationPage([], { page: 0, totalElements: 0, totalPages: 0 }));
    unread.notificationCount = 11;
    unread.refresh.mockImplementation(async () => { unread.notificationCount = 0; });
    markAllNotificationsRead.mockResolvedValue({ updated: 11 });
    renderPage();
    await screen.findByText('No notifications yet');
    fireEvent.click(screen.getByRole('button', { name: 'Unread' }));
    await screen.findByRole('button', { name: '2' });
    fireEvent.click(screen.getByRole('button', { name: '2' }));
    await screen.findByText('Last unread');

    fireEvent.click(screen.getByRole('button', { name: 'Mark all as read' }));

    expect(await screen.findByText('You are all caught up')).toBeTruthy();
    expect(listNotifications).toHaveBeenLastCalledWith({ page: 0, size: 10, unread: true });
  });

  it('renders notification titles as text rather than markup', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', title: '<b>Safe</b>', message: 'Plain message', read: true },
    ]));
    const { container } = renderPage();

    expect(await screen.findByText('<b>Safe</b>')).toBeTruthy();
    expect(container.querySelector('b')).toBeNull();
  });

  it('switches to Settings tab to show notification preferences and switches back to All', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', title: 'Inbox item', message: 'Plain message', read: true },
    ]));
    getNotificationPreferences.mockResolvedValue({
      userId: 'cust-1',
      preferences: { PAYMENT_SUCCESSFUL: true, REVIEW_INVITATION: false },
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
          type: 'REVIEW_INVITATION',
          label: 'Review invitations',
          description: 'Optional review emails.',
          category: 'REVIEW',
          emailEnabled: false,
          mandatory: false,
          defaultEnabled: false,
        },
      ],
      updatedAt: null,
    });
    renderPage();
    await screen.findByText('Inbox item');

    fireEvent.click(screen.getByRole('button', { name: 'Settings' }));

    expect(await screen.findByRole('heading', { name: 'Always on' })).toBeTruthy();
    expect(screen.getByRole('heading', { name: 'Optional emails' })).toBeTruthy();
    expect(screen.queryByRole('button', { name: 'Mark all as read' })).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'All' }));
    expect(await screen.findByText('Inbox item')).toBeTruthy();
  });
});
