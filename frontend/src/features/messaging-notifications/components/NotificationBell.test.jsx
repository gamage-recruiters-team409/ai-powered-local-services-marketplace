// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const unread = vi.hoisted(() => ({ state: {}, refresh: vi.fn() }));

vi.mock('../hooks/useUnreadCounts', () => ({
  useUnreadCounts: () => ({ ...unread.state, refresh: unread.refresh }),
  formatBadgeCount: (count) => (count > 99 ? '99+' : count ? String(count) : ''),
}));

vi.mock('../services/notificationsApi', () => ({
  listNotifications: vi.fn(),
  markAllNotificationsRead: vi.fn(),
  markNotificationRead: vi.fn(),
}));

import {
  listNotifications,
  markAllNotificationsRead,
  markNotificationRead,
} from '../services/notificationsApi';
import { NotificationBell } from './NotificationBell';

function LocationDisplay() {
  return <p data-testid="location">{useLocation().pathname}</p>;
}

function notificationPage(content) {
  return { content, page: 0, size: 5, totalElements: content.length, totalPages: 1 };
}

function renderBell() {
  return render(
    <MemoryRouter initialEntries={['/customer']}>
      <NotificationBell />
      <LocationDisplay />
    </MemoryRouter>,
  );
}

function openBell() {
  fireEvent.click(screen.getByRole('button', { name: /Notifications,/ }));
}

beforeEach(() => {
  vi.clearAllMocks();
  unread.state = { notificationCount: 3 };
});

afterEach(() => {
  cleanup();
});

describe('NotificationBell', () => {
  it('shows the unread badge count', () => {
    renderBell();

    expect(screen.getByRole('button', { name: 'Notifications, 3 unread' }).textContent).toBe('3');
  });

  it('opens the dropdown and loads five notifications', async () => {
    listNotifications.mockResolvedValue(notificationPage([{ id: '1', title: 'First', message: 'Message', read: false }]));
    renderBell();

    openBell();

    expect(screen.getByRole('dialog', { name: 'Notifications' })).toBeTruthy();
    await waitFor(() => expect(listNotifications).toHaveBeenCalledWith({ page: 0, size: 5 }));
    expect(screen.getByText('First')).toBeTruthy();
  });

  it('shows loading, empty, and error states with Retry', async () => {
    let resolveRequest;
    listNotifications.mockImplementationOnce(() => new Promise((resolve) => { resolveRequest = resolve; }));
    renderBell();
    openBell();
    expect(screen.getByRole('status', { name: 'Loading notifications' })).toBeTruthy();

    await act(async () => {
      resolveRequest(notificationPage([]));
    });
    expect(await screen.findByText('No notifications yet')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: /Notifications,/ }));
    listNotifications.mockRejectedValueOnce(new Error('Unavailable'));
    openBell();
    expect((await screen.findByRole('alert')).textContent).toContain('Unable to load notifications.');
    listNotifications.mockResolvedValueOnce(notificationPage([]));
    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(listNotifications).toHaveBeenCalledTimes(3));
    expect(await screen.findByText('No notifications yet')).toBeTruthy();
  });

  it('marks an unread item read, refreshes counts, and navigates to its target', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', type: 'NEW_MESSAGE', bookingId: 'booking/a', title: 'Message', message: 'New', read: false },
    ]));
    markNotificationRead.mockResolvedValue({ read: true });
    renderBell();
    openBell();
    await screen.findByRole('dialog', { name: 'Notifications' });

    fireEvent.click(await screen.findByRole('button', { name: /Message/ }));

    await waitFor(() => expect(markNotificationRead).toHaveBeenCalledWith('notice-1'));
    await waitFor(() => expect(unread.refresh).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(screen.getByTestId('location').textContent).toBe('/customer/messages/booking%2Fa'));
  });

  it('does not mark a read item before navigating', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-2', type: 'BOOKING_CONFIRMED', bookingId: 'booking-1', title: 'Booked', message: 'Confirmed', read: true },
    ]));
    renderBell();
    openBell();
    await screen.findByRole('dialog', { name: 'Notifications' });

    fireEvent.click(await screen.findByRole('button', { name: /Booked/ }));

    await waitFor(() => expect(screen.getByTestId('location').textContent).toBe('/customer/bookings'));
    expect(markNotificationRead).not.toHaveBeenCalled();
  });

  it('marks all notifications read and reloads the preview', async () => {
    listNotifications
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-1', title: 'First', message: 'New', read: false }]))
      .mockResolvedValueOnce(notificationPage([{ id: 'notice-1', title: 'First', message: 'New', read: true }]));
    markAllNotificationsRead.mockResolvedValue({ updated: 1 });
    renderBell();
    openBell();
    await screen.findByText('First');

    fireEvent.click(screen.getByRole('button', { name: 'Mark all as read' }));

    await waitFor(() => expect(markAllNotificationsRead).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(listNotifications).toHaveBeenCalledTimes(2));
    expect(unread.refresh).toHaveBeenCalledTimes(1);
  });

  it('keeps mark all available when the preview has no unread rows but unread totals remain', async () => {
    unread.state = { notificationCount: 4 };
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-1', title: 'Read preview', message: 'Old', read: true },
    ]));
    renderBell();
    openBell();
    await screen.findByText('Read preview');

    expect(screen.getByRole('button', { name: 'Mark all as read' }).disabled).toBe(false);
  });

  it('closes on Escape and returns focus to the bell button', async () => {
    listNotifications.mockResolvedValue(notificationPage([]));
    renderBell();
    const button = screen.getByRole('button', { name: /Notifications,/ });
    fireEvent.click(button);
    await screen.findByRole('dialog', { name: 'Notifications' });

    fireEvent.keyDown(document, { key: 'Escape' });

    expect(screen.queryByRole('dialog', { name: 'Notifications' })).toBeNull();
    expect(document.activeElement).toBe(button);
  });

  it('closes when clicking outside the bell', async () => {
    listNotifications.mockResolvedValue(notificationPage([]));
    renderBell();
    openBell();
    await screen.findByRole('dialog', { name: 'Notifications' });

    fireEvent.pointerDown(document.body);

    expect(screen.queryByRole('dialog', { name: 'Notifications' })).toBeNull();
  });

  it('renders notification text literally rather than as markup', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-3', title: '<b>Safe</b>', message: 'Plain <i>text</i>', read: true },
    ]));
    const { container } = renderBell();
    openBell();

    expect(await screen.findByText('<b>Safe</b>')).toBeTruthy();
    expect(screen.getByText('Plain <i>text</i>')).toBeTruthy();
    expect(container.querySelector('b')).toBeNull();
    expect(container.querySelector('i')).toBeNull();
  });

  it('targets provider notification and message routes when role is PROVIDER', async () => {
    listNotifications.mockResolvedValue(notificationPage([
      { id: 'notice-p1', type: 'NEW_MESSAGE', bookingId: 'booking-9', title: 'Msg', message: 'Hi provider', read: true },
    ]));
    render(
      <MemoryRouter initialEntries={['/provider/bookings']}>
        <NotificationBell role="PROVIDER" />
        <LocationDisplay />
      </MemoryRouter>,
    );
    openBell();
    await screen.findByRole('dialog', { name: 'Notifications' });

    expect(screen.getByRole('link', { name: 'View all notifications' }).getAttribute('href')).toBe('/provider/notifications');
    fireEvent.click(screen.getByRole('button', { name: /Msg/ }));
    await waitFor(() => expect(screen.getByTestId('location').textContent).toBe('/provider/messages/booking-9'));
  });
});
