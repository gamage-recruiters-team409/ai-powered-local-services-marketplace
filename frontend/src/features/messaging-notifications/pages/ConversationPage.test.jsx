// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ user: { id: 'me' } }));
const unread = vi.hoisted(() => ({ refresh: vi.fn() }));
vi.mock('../../auth', () => ({ useAuth: () => auth }));
vi.mock('../hooks/useUnreadCounts', () => ({ useUnreadCounts: () => unread }));
vi.mock('../services/messagingApi', () => ({ listMessages: vi.fn(), pollMessages: vi.fn(), sendMessage: vi.fn() }));
vi.mock('../services/notificationsApi', () => ({ listNotifications: vi.fn(), markNotificationRead: vi.fn() }));
import { ToastProvider } from '../../../shared/components/feedback';
import { listMessages, pollMessages, sendMessage } from '../services/messagingApi';
import { listNotifications, markNotificationRead } from '../services/notificationsApi';
import ConversationPage from './ConversationPage';

function messagePage(content) { return { content, page: 0, size: 50, totalElements: content.length, totalPages: 1 }; }
function renderPage() { return render(<MemoryRouter initialEntries={['/customer/messages/booking-1']}><ToastProvider><Routes><Route path="/customer/messages/:bookingId" element={<ConversationPage />} /></Routes></ToastProvider></MemoryRouter>); }
beforeEach(() => { vi.clearAllMocks(); pollMessages.mockResolvedValue({ content: [], hasMore: false, nextSince: null, nextMessageId: null }); listNotifications.mockResolvedValue({ content: [] }); Element.prototype.scrollTo = vi.fn(); });
afterEach(() => { cleanup(); vi.useRealTimers(); });

describe('ConversationPage', () => {
  it('shows my and their bubbles, hidden placeholders, and the masking notice', async () => {
    listMessages.mockResolvedValue(messagePage([{ id: '1', conversationId: 'c1', senderId: 'other', body: 'Hello', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z' }, { id: '2', conversationId: 'c1', senderId: 'me', body: 'Reply', status: 'VISIBLE', createdAt: '2026-01-01T11:00:00Z' }, { id: '3', conversationId: 'c1', senderId: 'other', body: null, status: 'HIDDEN', createdAt: '2026-01-01T12:00:00Z' }]));
    renderPage();
    expect(await screen.findByText('Hello')).toBeTruthy(); expect(screen.getByText('Reply')).toBeTruthy(); expect(screen.getByText('This message was removed by a moderator.')).toBeTruthy(); expect(screen.getByText('Phone numbers and emails are hidden until your booking is confirmed.')).toBeTruthy();
  });
  it('renders message bodies as text instead of markup', async () => {
    listMessages.mockResolvedValue(messagePage([{ id: '1', conversationId: 'c1', senderId: 'other', body: '<b>Safe</b>', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z' }]));
    const { container } = renderPage(); expect(await screen.findByText('<b>Safe</b>')).toBeTruthy(); expect(container.querySelector('b')).toBeNull();
  });
  it('disables Send when blank and sends on Enter but not Shift+Enter', async () => {
    listMessages.mockResolvedValue(messagePage([])); sendMessage.mockResolvedValue({ id: '1', senderId: 'me', body: 'Hello', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z' }); renderPage();
    const input = await screen.findByLabelText('Message'); const send = screen.getByRole('button', { name: 'Send' }); expect(send.disabled).toBe(true);
    fireEvent.change(input, { target: { value: 'Hello' } }); fireEvent.keyDown(input, { key: 'Enter' }); await waitFor(() => expect(sendMessage).toHaveBeenCalledWith('booking-1', 'Hello'));
    fireEvent.change(input, { target: { value: 'Line' } }); fireEvent.keyDown(input, { key: 'Enter', shiftKey: true }); expect(sendMessage).toHaveBeenCalledTimes(1);
  });
  it('shows the counter at two thousand characters', async () => { listMessages.mockResolvedValue(messagePage([])); renderPage(); const input = await screen.findByLabelText('Message'); fireEvent.change(input, { target: { value: 'x'.repeat(2000) } }); expect(screen.getByText('2000/2000')).toBeTruthy(); });
  it('shows the not-available state for a forbidden conversation', async () => { listMessages.mockRejectedValue({ status: 403 }); renderPage(); expect(await screen.findByText(/This conversation is not available/)).toBeTruthy(); });
  it('marks matching message notifications read and refreshes once', async () => { listMessages.mockResolvedValue(messagePage([{ id: '1', conversationId: 'c1', senderId: 'other', body: 'Hello', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z' }])); listNotifications.mockResolvedValue({ content: [{ id: 'n1', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }] }); markNotificationRead.mockResolvedValue({}); renderPage(); await screen.findByText('Hello'); await waitFor(() => expect(markNotificationRead).toHaveBeenCalledWith('n1')); await waitFor(() => expect(unread.refresh).toHaveBeenCalledTimes(1)); });
  it('shows an error toast when loading older messages fails without unhandled rejection', async () => {
    listMessages.mockResolvedValueOnce({ ...messagePage([{ id: 'new', conversationId: 'c1', senderId: 'other', body: 'Latest', status: 'VISIBLE', createdAt: '2026-01-01T11:00:00Z' }]), totalPages: 2 }).mockRejectedValueOnce(new Error('offline'));
    renderPage();
    await screen.findByText('Latest');
    fireEvent.click(screen.getByRole('button', { name: 'Load older messages' }));
    expect(await screen.findByText('Could not load older messages')).toBeTruthy();
    expect(screen.getByText('Latest')).toBeTruthy();
  });
  it('runs the notification-read sweep once when later polling adds messages', async () => {
    vi.useFakeTimers({ shouldAdvanceTime: true });
    listMessages.mockResolvedValue(messagePage([{ id: '1', conversationId: 'c1', senderId: 'other', body: 'First', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z' }]));
    listNotifications.mockResolvedValue({ content: [{ id: 'n1', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }] });
    markNotificationRead.mockResolvedValue({});
    pollMessages.mockResolvedValueOnce({ content: [], hasMore: false, nextSince: null, nextMessageId: null }).mockResolvedValueOnce({ content: [{ id: '2', conversationId: 'c1', senderId: 'other', body: 'Later', status: 'VISIBLE', createdAt: '2026-01-01T11:00:00Z' }], hasMore: false, nextSince: '2026-01-01T11:00:00Z', nextMessageId: '2' });
    renderPage();
    await screen.findByText('First');
    await waitFor(() => expect(unread.refresh).toHaveBeenCalledTimes(1));
    await act(async () => { vi.advanceTimersByTime(5000); });
    expect(await screen.findByText('Later')).toBeTruthy();
    expect(listNotifications).toHaveBeenCalledTimes(1);
    expect(unread.refresh).toHaveBeenCalledTimes(1);
  });
});
