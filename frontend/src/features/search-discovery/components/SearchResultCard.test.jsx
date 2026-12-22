// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';

import SearchResultCard from './SearchResultCard.jsx';

const baseItem = {
  id: 'provider-1',
  providerId: 'provider-1',
  name: 'Maya Home Care',
  image: 'maya.png',
  description: 'Reliable home cleaning.',
};

function renderCard(props = {}) {
  return render(
    <MemoryRouter>
      <SearchResultCard item={baseItem} {...props} />
    </MemoryRouter>,
  );
}

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

describe('SearchResultCard favourites', () => {
  it('toggles a provider favourite when the result has no listing id', () => {
    const onToggleFavourite = vi.fn();
    const isFavourited = vi.fn(() => false);
    renderCard({ isFavourited, onToggleFavourite });

    fireEvent.click(screen.getByRole('button', { name: /save maya home care to favorites/i }));

    expect(isFavourited).toHaveBeenCalledWith('PROVIDER', 'provider-1');
    expect(onToggleFavourite).toHaveBeenCalledWith('PROVIDER', 'provider-1');
  });

  it('toggles a listing favourite when a listing id is present', () => {
    const onToggleFavourite = vi.fn();
    const isFavourited = vi.fn(() => true);
    render(
      <MemoryRouter>
        <SearchResultCard
          item={{ ...baseItem, listingId: 'listing-1' }}
          isFavourited={isFavourited}
          onToggleFavourite={onToggleFavourite}
        />
      </MemoryRouter>,
    );

    const button = screen.getByRole('button', {
      name: /remove maya home care from favorites/i,
    });
    expect(button.getAttribute('aria-pressed')).toBe('true');
    fireEvent.click(button);

    expect(isFavourited).toHaveBeenCalledWith('LISTING', 'listing-1');
    expect(onToggleFavourite).toHaveBeenCalledWith('LISTING', 'listing-1');
  });

  it('hides the heart for roles that cannot favourite', () => {
    renderCard({ showFavourite: false });

    expect(screen.queryByRole('button', { name: /favorites/i })).toBeNull();
  });

  it('disables the heart when the favourite type is unavailable', () => {
    renderCard({ isFavouriteTypeAvailable: () => false });

    expect(
      screen.getByRole('button', { name: /save maya home care to favorites/i }).disabled,
    ).toBe(true);
  });

  it('keeps guest-like hearts clickable when availability reports ready', () => {
    const onToggleFavourite = vi.fn();
    renderCard({
      isFavouriteTypeAvailable: () => true,
      onToggleFavourite,
    });

    const heart = screen.getByRole('button', { name: /save maya home care to favorites/i });
    expect(heart.disabled).toBe(false);
    fireEvent.click(heart);

    expect(onToggleFavourite).toHaveBeenCalledWith('PROVIDER', 'provider-1');
  });

  it('notifies the parent when the profile link is clicked', () => {
    const onProfileClick = vi.fn();
    renderCard({ onProfileClick });

    fireEvent.click(screen.getByRole('link', { name: /view profile for maya home care/i }));

    expect(onProfileClick).toHaveBeenCalledWith(baseItem);
  });
});
