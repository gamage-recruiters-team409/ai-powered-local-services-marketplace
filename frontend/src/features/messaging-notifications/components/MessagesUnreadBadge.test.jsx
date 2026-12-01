// @vitest-environment jsdom
import { cleanup, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';

const unread = vi.hoisted(() => ({ state: {} }));

vi.mock('../hooks/useUnreadCounts', () => ({
  useUnreadCounts: () => unread.state,
  formatBadgeCount: (count, capped) => {
    if (!count) return '';
    if (count > 99) return '99+';
    return capped ? `${count}+` : String(count);
  },
}));

import { MessagesUnreadBadge } from './MessagesUnreadBadge';

afterEach(() => {
  cleanup();
});

describe('MessagesUnreadBadge', () => {
  it('renders nothing when counts are not ready or are zero', () => {
    unread.state = { ready: false, messageCount: 3, messageCountCapped: false };
    const { container, rerender } = render(<MessagesUnreadBadge />);
    expect(container.textContent).toBe('');

    unread.state = { ready: true, messageCount: 0, messageCountCapped: false };
    rerender(<MessagesUnreadBadge />);
    expect(container.textContent).toBe('');
  });

  it('shows the unread message notification count', () => {
    unread.state = { ready: true, messageCount: 3, messageCountCapped: false };
    render(<MessagesUnreadBadge />);

    expect(screen.getByLabelText('3 unread message notifications').textContent).toBe('3');
  });

  it('shows a capped count with a plus suffix', () => {
    unread.state = { ready: true, messageCount: 5, messageCountCapped: true };
    render(<MessagesUnreadBadge />);

    expect(screen.getByLabelText('5 unread message notifications').textContent).toBe('5+');
  });

  it('caps counts above ninety-nine', () => {
    unread.state = { ready: true, messageCount: 100, messageCountCapped: true };
    render(<MessagesUnreadBadge />);

    expect(screen.getByLabelText('100 unread message notifications').textContent).toBe('99+');
  });
});
