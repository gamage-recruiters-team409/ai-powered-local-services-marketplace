// @vitest-environment jsdom
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';

vi.mock('../../auth', () => ({
  useAuth: () => ({ user: { id: 'cust-1', role: 'CUSTOMER' }, isAuthenticated: true }),
}));
vi.mock('../hooks/useRealtimeStatus', () => ({
  useRealtimeStatus: () => ({ globalBannerMounted: true }),
}));
vi.mock('../services/messagingApi', () => ({
  lookupConversation: vi.fn(),
  fetchPublicListingSummary: vi.fn(),
  fetchPublicProviderSummary: vi.fn(),
  startConversation: vi.fn(),
}));

import {
  fetchPublicListingSummary,
  fetchPublicProviderSummary,
  lookupConversation,
  startConversation,
} from '../services/messagingApi';
import { NewConversationPage } from './NewConversationPage';

function LocationProbe() {
  return <p data-testid="location">{useLocation().pathname}</p>;
}

function renderNewPage(initialUrl) {
  return render(
    <MemoryRouter initialEntries={[initialUrl]}>
      <Routes>
        <Route path="/customer/messages/new" element={<NewConversationPage />} />
        <Route
          path="/customer/messages/conversations/:conversationId"
          element={<LocationProbe />}
        />
        <Route path="/customer/messages/:bookingId" element={<LocationProbe />} />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.clearAllMocks();
  lookupConversation.mockResolvedValue({ exists: false, conversation: null });
  fetchPublicListingSummary.mockResolvedValue({
    id: 'listing-1',
    providerId: 'prov-1',
    title: 'Sink Repair',
    basePrice: 3500,
    pricingModel: 'FIXED',
    baseCity: 'Colombo',
  });
  fetchPublicProviderSummary.mockResolvedValue({
    providerId: 'prov-1',
    name: 'Kamal Perera',
    isVerified: true,
  });
});

afterEach(cleanup);

describe('NewConversationPage', () => {
  it('redirects immediately if an existing active conversation already exists', async () => {
    lookupConversation.mockResolvedValue({
      exists: true,
      conversation: { id: 'conv-existing', bookingId: null },
    });

    renderNewPage('/customer/messages/new?listingId=listing-1');

    await waitFor(() => {
      expect(screen.getByTestId('location').textContent).toBe('/customer/messages/conversations/conv-existing');
    });
    expect(startConversation).not.toHaveBeenCalled();
  });

  it('shows listing card, notices, starter chips, and navigates after first message is sent', async () => {
    let resolveStart;
    startConversation.mockImplementation(() => new Promise((resolve) => { resolveStart = resolve; }));

    renderNewPage('/customer/messages/new?listingId=listing-1');

    expect(await screen.findByText('Sink Repair')).toBeTruthy();
    expect(screen.getByText(/Phone numbers and emails are hidden/)).toBeTruthy();
    expect(screen.getByText(/expire automatically after 7 days/i)).toBeTruthy();

    fireEvent.click(screen.getByRole('button', { name: 'Hi, is this service available this week?' }));
    const input = screen.getByLabelText('Message');
    expect(input.value).toBe('Hi, is this service available this week?');
    expect(screen.getByText('40/2000')).toBeTruthy();

    const sendButton = screen.getByRole('button', { name: 'Send' });
    fireEvent.click(sendButton);
    fireEvent.click(sendButton);

    expect(startConversation).toHaveBeenCalledTimes(1);
    expect(startConversation).toHaveBeenCalledWith({
      listingId: 'listing-1',
      providerId: 'prov-1',
      body: 'Hi, is this service available this week?',
    });

    await act(async () => {
      resolveStart({
        conversation: { id: 'conv-created', bookingId: null },
        message: { id: 'm1', body: 'Hi, is this service available this week?' },
      });
    });

    await waitFor(() => {
      expect(screen.getByTestId('location').textContent).toBe('/customer/messages/conversations/conv-created');
    });
  });

  it('stays usable if public listing summary fails and surfaces API send errors', async () => {
    fetchPublicListingSummary.mockResolvedValue(null);
    fetchPublicProviderSummary.mockResolvedValue(null);
    startConversation.mockRejectedValue(new Error('Provider is not verified yet.'));

    renderNewPage('/customer/messages/new?listingId=listing-1');

    const input = await screen.findByLabelText('Message');
    fireEvent.change(input, { target: { value: 'Hello provider' } });
    fireEvent.click(screen.getByRole('button', { name: 'Send' }));

    expect((await screen.findByRole('alert')).textContent).toContain('Provider is not verified yet.');
  });
});
