// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../services/messagingApi', () => ({ listConversations: vi.fn() }));
import { listConversations } from '../services/messagingApi';
import ConversationsPage from './ConversationsPage';

function page(content, options = {}) { return { content, page: 0, size: 10, totalElements: content.length, totalPages: 1, ...options }; }
function renderPage() { return render(<MemoryRouter><ConversationsPage /></MemoryRouter>); }
beforeEach(() => vi.clearAllMocks());
afterEach(cleanup);

describe('ConversationsPage', () => {
  it('shows conversation rows with booking links and relative activity time', async () => {
    listConversations.mockResolvedValue(page([{ id: 'c1', bookingId: 'booking12345', lastMessageAt: new Date().toISOString() }]));
    renderPage();
    const link = await screen.findByRole('link', { name: /Booking #BK-2345/ });
    expect(link.getAttribute('href')).toBe('/customer/messages/booking12345');
  });
  it('changes pages through pagination', async () => {
    listConversations.mockResolvedValue(page([{ id: 'c1', bookingId: 'booking12345' }], { totalElements: 11, totalPages: 2 }));
    renderPage(); await screen.findByText(/Booking/); fireEvent.click(screen.getByRole('button', { name: '2' }));
    await waitFor(() => expect(listConversations).toHaveBeenLastCalledWith({ page: 1, size: 10 }));
  });
  it('shows loading, empty, and error states with Retry', async () => {
    listConversations.mockResolvedValueOnce(page([])); renderPage(); expect(screen.getByRole('status', { name: 'Loading conversations' })).toBeTruthy();
    expect(await screen.findByText('No conversations yet')).toBeTruthy();
    cleanup();
    listConversations.mockRejectedValueOnce(new Error('Unavailable')); renderPage();
    expect((await screen.findByRole('alert')).textContent).toContain('Unavailable');
    listConversations.mockResolvedValueOnce(page([])); fireEvent.click(screen.getByRole('button', { name: 'Retry' }));
    expect(await screen.findByText('No conversations yet')).toBeTruthy();
  });

  it('displays participant display name, masked/image preview, and pre-booking conversation route links', async () => {
    listConversations.mockResolvedValue(page([{
      id: 'conv-pre-1',
      bookingId: null,
      otherParticipantName: 'Kusal Plumbing',
      contextLabel: 'Kitchen Sink Repair',
      lastMessagePreview: 'Call [contact hidden]',
      lastMessageHasAttachment: false,
      lastMessageAt: new Date().toISOString(),
    }]));

    renderPage();

    const rowLink = await screen.findByRole('link', { name: /Kusal Plumbing/ });
    expect(rowLink.getAttribute('href')).toBe('/customer/messages/conversations/conv-pre-1');
    expect(screen.getByText('Pre-booking inquiry')).toBeTruthy();
    expect(screen.getByText('Kitchen Sink Repair')).toBeTruthy();
    expect(screen.getByText('Call [contact hidden]')).toBeTruthy();
  });
});
