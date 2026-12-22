// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { createMemoryRouter, RouterProvider } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ current: null }));
const unread = vi.hoisted(() => ({
  notificationCount: 4,
  messageCount: 2,
  messageCountCapped: false,
  ready: true,
  refresh: vi.fn(),
}));

vi.mock('../../auth/hooks/useAuth', () => ({
  useAuth: () => auth.current,
  default: () => auth.current,
}));

vi.mock('../../auth', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    useAuth: () => auth.current,
  };
});

vi.mock('../hooks/useUnreadCounts', () => ({
  useUnreadCounts: () => unread,
  formatBadgeCount: (count) => (count > 99 ? '99+' : count ? String(count) : ''),
}));

vi.mock('../services/messagingApi', () => ({
  getConversation: vi.fn(),
  listConversationMessages: vi.fn(),
  listConversations: vi.fn(),
  listMessages: vi.fn(),
  pollConversationMessages: vi.fn(),
  pollMessages: vi.fn(),
  sendBookingAttachment: vi.fn(),
  sendConversationAttachment: vi.fn(),
  sendConversationMessage: vi.fn(),
  sendMessage: vi.fn(),
  reportMessage: vi.fn(),
}));

vi.mock('../services/notificationsApi', () => ({
  listNotifications: vi.fn(),
  markNotificationRead: vi.fn(),
  markAllNotificationsRead: vi.fn(),
}));

vi.mock('../services/bookingContextApi', async (importOriginal) => {
  const actual = await importOriginal();
  return {
    ...actual,
    getConversationBookingContext: vi.fn(),
  };
});

vi.mock('../services/notificationPreferencesApi', () => ({
  getNotificationPreferences: vi.fn(),
  updateNotificationPreferences: vi.fn(),
}));

import { ToastProvider } from '../../../shared/components/feedback';
import { router as appRouter } from '../../../routes/router';
import { getConversationBookingContext } from '../services/bookingContextApi';
import {
  getConversation,
  listConversationMessages,
  listConversations,
  listMessages,
  pollConversationMessages,
  pollMessages,
  reportMessage,
} from '../services/messagingApi';
import { getNotificationPreferences } from '../services/notificationPreferencesApi';
import { listNotifications, markNotificationRead } from '../services/notificationsApi';
import { providerMessagingRoutes } from '../routes/providerMessagingRoutes';

function signedIn({ role = 'PROVIDER', mustChangePassword = false } = {}) {
  return {
    user: { id: 'prov-1', name: 'Nimal Perera', email: 'nimal@example.com', role },
    isLoading: false,
    isAuthenticated: true,
    mustChangePassword,
    hasRole: (roles) => (Array.isArray(roles) ? roles.includes(role) : roles === role),
    logout: vi.fn().mockResolvedValue(undefined),
  };
}

function renderProviderRoute(initialPath) {
  const memoryRouter = createMemoryRouter(
    [
      providerMessagingRoutes,
      { path: '/provider/bookings/:bookingId', element: <p>Provider booking detail view</p> },
      { path: '/provider/bookings', element: <p>Provider bookings list</p> },
      { path: '/login', element: <p>Login page</p> },
      { path: '/change-password', element: <p>Change password page</p> },
      { path: '/', element: <p>Home page</p> },
    ],
    { initialEntries: [initialPath] },
  );

  render(
    <ToastProvider>
      <RouterProvider router={memoryRouter} />
    </ToastProvider>,
  );

  return memoryRouter;
}

function collectPaths(routes, acc = []) {
  routes.forEach((route) => {
    if (route.path) acc.push(route.path);
    if (route.children) collectPaths(route.children, acc);
  });
  return acc;
}

describe('providerMessagingRoutes & provider pages', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    auth.current = signedIn();
    unread.notificationCount = 4;
    unread.messageCount = 2;
    listConversations.mockResolvedValue({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 });
    listMessages.mockResolvedValue({ content: [], page: 0, size: 50, totalElements: 0, totalPages: 0 });
    pollMessages.mockResolvedValue({ content: [], hasMore: false, nextSince: null, nextMessageId: null });
    listNotifications.mockResolvedValue({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 });
    getConversationBookingContext.mockResolvedValue(null);
    Element.prototype.scrollTo = vi.fn();
  });

  afterEach(() => {
    cleanup();
  });

  it('registers provider messaging and notification routes in the shared router', () => {
    const paths = collectPaths(appRouter.routes);
    expect(paths).toContain('/provider/messages');
    expect(paths).toContain('/provider/messages/:bookingId');
    expect(paths).toContain('/provider/notifications');
  });

  it('protects provider routes with RequireAuth, RequirePasswordChanged, and RequireRole(PROVIDER)', () => {
    auth.current = {
      user: null,
      isLoading: false,
      isAuthenticated: false,
      mustChangePassword: false,
      hasRole: () => false,
      logout: vi.fn(),
    };
    renderProviderRoute('/provider/messages');
    expect(screen.getByText('Login page')).toBeTruthy();
    cleanup();

    auth.current = signedIn({ mustChangePassword: true });
    renderProviderRoute('/provider/notifications');
    expect(screen.getByText('Change password page')).toBeTruthy();
    cleanup();

    auth.current = signedIn({ role: 'CUSTOMER' });
    renderProviderRoute('/provider/messages/b-1');
    expect(screen.getByText('Home page')).toBeTruthy();
  });

  it('renders NotificationBell and Messages unread badges in the provider header and mobile nav', async () => {
    renderProviderRoute('/provider/messages');

    expect(await screen.findByRole('heading', { level: 1, name: 'Messages' })).toBeTruthy();
    const header = screen.getByRole('banner');
    const headerMessagesLink = within(header).getByRole('link', { name: 'Messages, 2 unread' });
    expect(headerMessagesLink.getAttribute('href')).toBe('/provider/messages');
    expect(within(headerMessagesLink).getByText('2')).toBeTruthy();

    const bellButton = within(header).getByRole('button', { name: 'Notifications, 4 unread' });
    expect(within(bellButton).getByText('4')).toBeTruthy();

    const bottomNav = screen.getByRole('navigation', { name: 'Provider mobile navigation' });
    const mobileMessages = within(bottomNav).getByRole('link', { name: 'Messages' });
    expect(within(mobileMessages).getByText('2')).toBeTruthy();
  });

  it('renders ConversationsPage with provider base paths and empty/error states', async () => {
    listConversations
      .mockRejectedValueOnce(new Error('Conversations offline'))
      .mockResolvedValueOnce({ content: [], page: 0, size: 10, totalElements: 0, totalPages: 0 })
      .mockResolvedValueOnce({
        content: [{ id: 'c1', bookingId: 'booking-1234', lastMessageAt: new Date().toISOString() }],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
      });

    renderProviderRoute('/provider/messages');
    expect((await screen.findByRole('alert')).textContent).toContain('Conversations offline');

    fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('No conversations yet')).toBeTruthy();
    expect(screen.getByRole('link', { name: 'View bookings' }).getAttribute('href')).toBe('/provider/bookings');

    cleanup();
    renderProviderRoute('/provider/messages');
    const rowLink = await screen.findByRole('link', { name: /Booking #BK-1234/ });
    expect(rowLink.getAttribute('href')).toBe('/provider/messages/booking-1234');
  });

  it('renders ConversationPage for providers with booking context card, View booking link, pre-confirmation notice, and report action', async () => {
    getConversationBookingContext.mockResolvedValue({
      id: 'booking-77',
      ref: 'BK-77',
      status: 'PENDING_PROVIDER',
      serviceTitle: 'Deep House Cleaning',
      localDate: '2026-12-05',
      localStart: '09:00',
      localEnd: '11:00',
      address: { district: 'Colombo' },
      customerName: 'Saman K.',
    });
    listMessages.mockResolvedValue({
      content: [
        {
          id: 'msg-1',
          conversationId: 'conv-77',
          senderId: 'cust-1',
          body: 'Hi, is morning available? [contact hidden]',
          status: 'VISIBLE',
          createdAt: '2026-12-02T10:00:00Z',
        },
      ],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    reportMessage.mockResolvedValue(undefined);

    renderProviderRoute('/provider/messages/booking-77');

    expect(await screen.findByText('Deep House Cleaning')).toBeTruthy();
    expect(screen.getByText('Customer: Saman K.')).toBeTruthy();
    expect(screen.getByText('2026-12-05 · 09:00–11:00')).toBeTruthy();
    expect(screen.getByText('Colombo')).toBeTruthy();
    expect(screen.getByText('Phone numbers and emails are hidden until your booking is confirmed.')).toBeTruthy();

    expect(screen.getByRole('link', { name: 'Back to messages' }).getAttribute('href')).toBe('/provider/messages');
    expect(screen.getByRole('link', { name: 'View booking' }).getAttribute('href')).toBe('/provider/bookings/booking-77');

    fireEvent.click(screen.getByRole('button', { name: 'Report message' }));
    fireEvent.click(screen.getByRole('button', { name: 'Report', exact: true }));
    await waitFor(() => expect(reportMessage).toHaveBeenCalledWith('msg-1'));
    expect(await screen.findByText('Message reported. A moderator will review it.')).toBeTruthy();
  });

  it('reuses NotificationsPage for providers with provider links and the Settings tab', async () => {
    listNotifications.mockResolvedValue({
      content: [
        {
          id: 'n-p1',
          type: 'NEW_MESSAGE',
          bookingId: 'booking-55',
          title: 'New message',
          message: 'Customer replied',
          read: false,
          createdAt: '2026-12-02T10:00:00Z',
        },
      ],
      page: 0,
      size: 10,
      totalElements: 1,
      totalPages: 1,
    });
    markNotificationRead.mockResolvedValue({ read: true });
    getNotificationPreferences.mockResolvedValue({
      userId: 'prov-1',
      preferences: { PAYMENT_SUCCESSFUL: true, BOOKING_RESPONSE_REMINDER: true },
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
          description: 'Reminders for pending requests.',
          category: 'BOOKING',
          emailEnabled: true,
          mandatory: false,
          defaultEnabled: true,
        },
      ],
      updatedAt: null,
    });

    const router = renderProviderRoute('/provider/notifications');
    expect(await screen.findByText('Customer replied')).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Settings' }));
    expect(await screen.findByRole('heading', { name: 'Always on' })).toBeTruthy();
    expect(screen.getByRole('heading', { name: 'Optional emails' })).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'All' }));
    const row = await screen.findByRole('button', { name: /Customer replied/ });
    fireEvent.click(row);

    await waitFor(() => expect(markNotificationRead).toHaveBeenCalledWith('n-p1'));
    await waitFor(() => expect(router.state.location.pathname).toBe('/provider/messages/booking-55'));
  });

  it('allows a provider to open a pre-booking conversation route by conversationId', async () => {
    auth.current = signedIn({ role: 'PROVIDER' });
    getConversation.mockResolvedValue({
      id: 'conv-pre-9',
      bookingId: null,
      otherParticipantName: 'Amaya Customer',
      contextLabel: 'Home Cleaning',
      contactVisible: false,
    });
    listConversationMessages.mockResolvedValue({
      content: [{ id: 'm1', conversationId: 'conv-pre-9', senderId: 'cust-1', body: 'Is Saturday free?', status: 'VISIBLE', createdAt: '2026-12-02T10:00:00Z' }],
      page: 0,
      size: 50,
      totalElements: 1,
      totalPages: 1,
    });
    pollConversationMessages.mockResolvedValue({ content: [], hasMore: false, nextSince: null, nextMessageId: null });
    listNotifications.mockResolvedValue({ content: [], page: 0, size: 50, totalPages: 1 });

    renderProviderRoute('/provider/messages/conversations/conv-pre-9');

    expect(await screen.findByText('Is Saturday free?')).toBeTruthy();
    expect(await screen.findByText('Home Cleaning')).toBeTruthy();
  });
});
