// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it } from 'vitest';

import { MessageProviderButton } from './MessageProviderButton';

afterEach(cleanup);

describe('MessageProviderButton', () => {
  it('links to NewConversationPage with listingId and providerId query parameters', () => {
    render(
      <MemoryRouter>
        <MessageProviderButton listingId="listing-1" providerId="prov-1" />
      </MemoryRouter>,
    );

    const link = screen.getByRole('link', { name: 'Message provider' });
    expect(link.getAttribute('href')).toBe('/customer/messages/new?listingId=listing-1&providerId=prov-1');
  });

  it('renders a disabled button when neither listingId nor providerId is supplied', () => {
    render(
      <MemoryRouter>
        <MessageProviderButton />
      </MemoryRouter>,
    );

    const button = screen.getByRole('button', { name: 'Message provider' });
    expect(button.disabled).toBe(true);
  });
});
