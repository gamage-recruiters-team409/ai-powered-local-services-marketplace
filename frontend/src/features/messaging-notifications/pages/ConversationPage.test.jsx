// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

const auth = vi.hoisted(() => ({ user: { id: 'me' } }));
const unread = vi.hoisted(() => {
  const refresh = vi.fn();
  return { refresh };
});
vi.mock('../../auth', () => ({ useAuth: () => auth }));
vi.mock('../hooks/useUnreadCounts', () => ({ useUnreadCounts: () => unread }));
vi.mock('../services/messagingApi', () => ({
  getAttachmentDeliveryUrl: vi.fn(),
  getConversation: vi.fn(),
  listConversationMessages: vi.fn(),
  listMessages: vi.fn(),
  pollConversationMessages: vi.fn(),
  pollMessages: vi.fn(),
  reportMessage: vi.fn(),
  sendBookingAttachment: vi.fn(),
  sendConversationAttachment: vi.fn(),
  sendConversationMessage: vi.fn(),
  sendMessage: vi.fn(),
}));
vi.mock('../services/notificationsApi', () => ({ listNotifications: vi.fn(), markNotificationRead: vi.fn() }));
import { ToastProvider } from '../../../shared/components/feedback';
import {
  getAttachmentDeliveryUrl,
  getConversation,
  listConversationMessages,
  listMessages,
  pollConversationMessages,
  pollMessages,
  reportMessage,
  sendBookingAttachment,
  sendMessage,
} from '../services/messagingApi';
import { listNotifications, markNotificationRead } from '../services/notificationsApi';
import ConversationPage from './ConversationPage';

function messagePage(content) { return { content, page: 0, size: 50, totalElements: content.length, totalPages: 1 }; }
function renderPage() { return render(<MemoryRouter initialEntries={['/customer/messages/booking-1']}><ToastProvider><Routes><Route path="/customer/messages/:bookingId" element={<ConversationPage />} /></Routes></ToastProvider></MemoryRouter>); }
function setVisibility(value) { Object.defineProperty(document, 'visibilityState', { configurable: true, value }); }
function incomingMessage(id, createdAt) { return { id, conversationId: 'c1', senderId: 'other', body: id, status: 'VISIBLE', createdAt }; }
async function flushPromises() { await act(async () => { await Promise.resolve(); await Promise.resolve(); }); }
beforeEach(() => { vi.resetAllMocks(); setVisibility('visible'); pollMessages.mockResolvedValue({ content: [], hasMore: false, nextSince: null, nextMessageId: null }); listNotifications.mockResolvedValue({ content: [] }); Element.prototype.scrollTo = vi.fn(); });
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
  it('rep1Show', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    renderPage();
    expect(await screen.findByRole('button', { name: 'Report message' })).toBeTruthy();
  });
  it('rep2Mine', async () => {
    listMessages.mockResolvedValue(messagePage([{ ...incomingMessage('mine-1', '2026-01-01T10:00:00Z'), senderId: 'me' }]));
    renderPage();
    await screen.findByText('mine-1');
    expect(screen.queryByRole('button', { name: 'Report message' })).toBeNull();
  });
  it('rep3Hidden', async () => {
    listMessages.mockResolvedValue(messagePage([{ ...incomingMessage('hidden-1', '2026-01-01T10:00:00Z'), status: 'HIDDEN' }]));
    renderPage();
    await screen.findByText('This message was removed by a moderator.');
    expect(screen.queryByRole('button', { name: 'Report message' })).toBeNull();
  });
  it('rep4Ok', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    reportMessage.mockResolvedValue(undefined);
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: 'Report message' }));
    fireEvent.click(screen.getByRole('button', { name: 'Report', exact: true }));
    await waitFor(() => expect(reportMessage).toHaveBeenCalledWith('other-1'));
    expect(await screen.findByText('Message reported. A moderator will review it.')).toBeTruthy();
    expect(screen.queryByRole('dialog')).toBeNull();
  });
  it('rep5Fail', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    reportMessage.mockRejectedValue(new Error('offline'));
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: 'Report message' }));
    fireEvent.click(screen.getByRole('button', { name: 'Report', exact: true }));
    expect(await screen.findByText('Could not report this message. Please try again.')).toBeTruthy();
    expect(screen.queryByRole('dialog')).toBeNull();
  });
  it('rep5bAlreadyReported', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    reportMessage.mockRejectedValue(Object.assign(new Error('You already have an open report on this content'), {
      code: 'MODERATION_ALREADY_REPORTED',
      status: 409,
    }));
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: 'Report message' }));
    fireEvent.click(screen.getByRole('button', { name: 'Report', exact: true }));
    expect(await screen.findByText('You have already reported this message. A moderator will review it.')).toBeTruthy();
    expect(screen.queryByText('Could not report this message. Please try again.')).toBeNull();
    expect(screen.queryByRole('dialog')).toBeNull();
  });
  it('rep5cAxiosAlreadyReported', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    reportMessage.mockRejectedValue({
      response: { data: { error: 'MODERATION_ALREADY_REPORTED' } },
    });
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: 'Report message' }));
    fireEvent.click(screen.getByRole('button', { name: 'Report', exact: true }));
    expect(await screen.findByText('You have already reported this message. A moderator will review it.')).toBeTruthy();
    expect(screen.queryByText('Could not report this message. Please try again.')).toBeNull();
    expect(screen.queryByRole('dialog')).toBeNull();
  });
  it('rep6Dbl', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    let resolveReport;
    reportMessage.mockImplementation(() => new Promise((resolve) => { resolveReport = resolve; }));
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: 'Report message' }));
    const confirm = screen.getByRole('button', { name: 'Report', exact: true });
    fireEvent.click(confirm);
    fireEvent.click(confirm);
    expect(reportMessage).toHaveBeenCalledTimes(1);
    await act(async () => { resolveReport(); });
  });
  it('rep7Cancel', async () => {
    listMessages.mockResolvedValue(messagePage([incomingMessage('other-1', '2026-01-01T10:00:00Z')]));
    renderPage();
    fireEvent.click(await screen.findByRole('button', { name: 'Report message' }));
    fireEvent.click(screen.getByRole('button', { name: 'Cancel', exact: true }));
    expect(screen.queryByRole('dialog')).toBeNull();
    expect(reportMessage).not.toHaveBeenCalled();
  });
  it('runs the notification-read sweep 1500 ms after the first load and refreshes', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications.mockResolvedValue({ content: [{ id: 'n1', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }] });
    markNotificationRead.mockResolvedValue({});
    renderPage();
    await flushPromises();
    expect(screen.getByText('first')).toBeTruthy();
    expect(listNotifications).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1499); });
    expect(listNotifications).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1); });
    expect(markNotificationRead).toHaveBeenCalledWith('n1');
    expect(unread.refresh).toHaveBeenCalledTimes(1);
  });
  it('shows an error toast when loading older messages fails without unhandled rejection', async () => {
    listMessages.mockResolvedValueOnce({ ...messagePage([{ id: 'new', conversationId: 'c1', senderId: 'other', body: 'Latest', status: 'VISIBLE', createdAt: '2026-01-01T11:00:00Z' }]), totalPages: 2 }).mockRejectedValueOnce(new Error('offline'));
    renderPage();
    await screen.findByText('Latest');
    fireEvent.click(screen.getByRole('button', { name: 'Load older messages' }));
    expect(await screen.findByText('Could not load older messages')).toBeTruthy();
    expect(screen.getByText('Latest')).toBeTruthy();
  });
  it('runs another notification-read sweep when polling adds a new incoming message', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications
      .mockResolvedValueOnce({ content: [{ id: 'n1', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }] })
      .mockResolvedValueOnce({ content: [{ id: 'n2', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }] });
    markNotificationRead.mockResolvedValue({});
    pollMessages.mockResolvedValueOnce({ content: [], hasMore: false, nextSince: null, nextMessageId: null }).mockResolvedValueOnce({ content: [incomingMessage('later', '2026-01-01T11:00:00Z')], hasMore: false, nextSince: '2026-01-01T11:00:00Z', nextMessageId: 'later' });
    renderPage();
    await flushPromises();
    expect(screen.getByText('first')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(unread.refresh).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(screen.getByText('later')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).toHaveBeenCalledWith('n2');
    expect(unread.refresh).toHaveBeenCalledTimes(2);
  });
  it('does not schedule another sweep for my own sent message', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications.mockResolvedValue({ content: [{ id: 'n1', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }], totalPages: 1 });
    markNotificationRead.mockResolvedValue({});
    sendMessage.mockResolvedValue({ id: 'mine', conversationId: 'c1', senderId: 'me', body: 'Mine', status: 'VISIBLE', createdAt: '2026-01-01T11:00:00Z' });
    renderPage();
    await flushPromises();
    expect(screen.getByText('first')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(listNotifications).toHaveBeenCalledTimes(1);
    fireEvent.change(screen.getByLabelText('Message'), { target: { value: 'Mine' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send' }));
    await flushPromises();
    expect(sendMessage).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(listNotifications).toHaveBeenCalledTimes(1);
  });
  it('stops retrying cleanup after no matching notification appears', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications.mockResolvedValue({ content: [] });
    renderPage();
    await flushPromises();
    expect(screen.getByText('first')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(listNotifications).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(4500); });
    expect(listNotifications).toHaveBeenCalledTimes(4);
    await act(async () => { await vi.advanceTimersByTimeAsync(5000); });
    expect(listNotifications).toHaveBeenCalledTimes(4);
  });
  it('waits for a hidden tab to become visible before scheduling the sweep', async () => {
    vi.useFakeTimers();
    setVisibility('hidden');
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications.mockResolvedValue({ content: [] });
    renderPage();
    await flushPromises();
    expect(screen.getByText('first')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(listNotifications).not.toHaveBeenCalled();
    setVisibility('visible');
    await act(async () => { document.dispatchEvent(new Event('visibilitychange')); await vi.advanceTimersByTimeAsync(1500); });
    expect(listNotifications).toHaveBeenCalledTimes(1);
  });
  it('swallows failed notification cleanup requests without showing an error', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications.mockRejectedValue(new Error('Unavailable'));
    renderPage();
    await flushPromises();
    expect(screen.getByText('first')).toBeTruthy();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(listNotifications).toHaveBeenCalledTimes(1);
    expect(screen.queryByRole('alert')).toBeNull();
  });
  it('reads matching notifications beyond the first unread page only', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications
      .mockResolvedValueOnce({ content: [{ id: 'other-page-one', type: 'NEW_MESSAGE', data: { conversationId: 'other' } }], totalPages: 2 })
      .mockResolvedValueOnce({ content: [{ id: 'match-page-two', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }], totalPages: 2 });
    markNotificationRead.mockResolvedValue({});
    renderPage();
    await flushPromises();

    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });

    expect(listNotifications).toHaveBeenCalledWith({ page: 0, size: 50, unread: true });
    expect(listNotifications).toHaveBeenCalledWith({ page: 1, size: 50, unread: true });
    expect(markNotificationRead).toHaveBeenCalledWith('match-page-two');
    expect(markNotificationRead).not.toHaveBeenCalledWith('other-page-one');
  });
  it('retries a transient notification read failure without another incoming message', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications.mockResolvedValue({ content: [{ id: 'retry-me', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }], totalPages: 1 });
    markNotificationRead.mockRejectedValueOnce(new Error('temporary')).mockResolvedValueOnce({});
    renderPage();
    await flushPromises();

    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).toHaveBeenCalledTimes(2);
    expect(unread.refresh).toHaveBeenCalledTimes(2);
  });
  it('retries outgoing-only cleanup after a transient read failure', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([{
      id: 'outgoing', conversationId: 'c1', senderId: 'me', body: 'Sent', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z',
    }]));
    listNotifications.mockResolvedValue({ content: [{ id: 'older-incoming', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }], totalPages: 1 });
    markNotificationRead.mockRejectedValueOnce(new Error('temporary')).mockResolvedValueOnce({});
    renderPage();
    await flushPromises();

    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).toHaveBeenCalledTimes(1);
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).toHaveBeenCalledTimes(2);
    expect(markNotificationRead).toHaveBeenLastCalledWith('older-incoming');
  });
  it('retries cleanup when the matching notification is created after the message', async () => {
    vi.useFakeTimers();
    listMessages.mockResolvedValue(messagePage([incomingMessage('first', '2026-01-01T10:00:00Z')]));
    listNotifications
      .mockResolvedValueOnce({ content: [], totalPages: 0 })
      .mockResolvedValueOnce({ content: [{ id: 'late', type: 'NEW_MESSAGE', data: { conversationId: 'c1' } }], totalPages: 1 });
    markNotificationRead.mockResolvedValue({});
    renderPage();
    await flushPromises();

    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).not.toHaveBeenCalled();
    await act(async () => { await vi.advanceTimersByTimeAsync(1500); });
    expect(markNotificationRead).toHaveBeenCalledWith('late');
  });

  it('renders image attachments cleanly, strips hidden message attachments, and shows Booking created marker without Report button', async () => {
    getAttachmentDeliveryUrl.mockResolvedValue({ url: 'https://res.cloudinary.com/demo/signed-leak.jpg' });
    listMessages.mockResolvedValue(messagePage([
      {
        id: 'm-img',
        conversationId: 'c1',
        senderId: 'other',
        body: 'Here is the leak',
        status: 'VISIBLE',
        messageType: 'USER',
        attachments: [{ id: 'a1', url: '/api/v1/messages/m-img/attachments/a1', fileName: 'leak.jpg', contentType: 'image/jpeg', sizeBytes: 1200 }],
        createdAt: '2026-01-01T10:00:00Z',
      },
      {
        id: 'm-sys',
        conversationId: 'c1',
        senderId: 'SYSTEM',
        body: 'Booking created',
        status: 'VISIBLE',
        messageType: 'SYSTEM',
        createdAt: '2026-01-01T10:05:00Z',
      },
      {
        id: 'm-hidden-img',
        conversationId: 'c1',
        senderId: 'other',
        body: null,
        status: 'HIDDEN',
        messageType: 'USER',
        attachments: [{ id: 'a2', url: '/api/v1/messages/m-hidden-img/attachments/a2', fileName: 'secret.jpg', contentType: 'image/jpeg', sizeBytes: 1200 }],
        createdAt: '2026-01-01T10:10:00Z',
      },
    ]));

    renderPage();

    const img = await screen.findByAltText('Attachment: leak.jpg');
    expect(img.getAttribute('src')).toBe('https://res.cloudinary.com/demo/signed-leak.jpg');
    expect(getAttachmentDeliveryUrl).toHaveBeenCalledWith('m-img', 'a1');
    expect(screen.getByText('Booking created')).toBeTruthy();
    expect(screen.queryByAltText('Attachment: secret.jpg')).toBeNull();
    expect(screen.getAllByRole('button', { name: 'Report message' })).toHaveLength(1);
  });

  it('supports pre-booking conversation mode without bookingId and opens image attachment modal', async () => {
    URL.createObjectURL = vi.fn(() => 'blob:chat-img');
    URL.revokeObjectURL = vi.fn();
    getConversation.mockResolvedValue({
      id: 'conv-pre',
      bookingId: null,
      otherParticipantName: 'Kusal Plumbing',
      contextLabel: 'Pipe Replacement',
      contactVisible: false,
    });
    listConversationMessages.mockResolvedValue(messagePage([
      { id: 'm1', conversationId: 'conv-pre', senderId: 'me', body: 'Initial inquiry', status: 'VISIBLE', createdAt: '2026-01-01T10:00:00Z' },
    ]));
    pollConversationMessages.mockResolvedValue({ content: [], hasMore: false, nextSince: null, nextMessageId: null });
    sendBookingAttachment.mockResolvedValue({ id: 'm-att', senderId: 'me', attachments: [] });

    render(
      <MemoryRouter initialEntries={['/customer/messages/conversations/conv-pre']}>
        <ToastProvider>
          <Routes>
            <Route path="/customer/messages/conversations/:conversationId" element={<ConversationPage mode="conversation" />} />
          </Routes>
        </ToastProvider>
      </MemoryRouter>,
    );

    expect(await screen.findByText('Initial inquiry')).toBeTruthy();
    expect(await screen.findByText('Pipe Replacement')).toBeTruthy();
    expect(screen.queryByRole('link', { name: 'View booking' })).toBeNull();

    fireEvent.click(screen.getByRole('button', { name: 'Attach image' }));
    expect(screen.getByRole('dialog', { name: 'Send image attachment' })).toBeTruthy();
  });
});
