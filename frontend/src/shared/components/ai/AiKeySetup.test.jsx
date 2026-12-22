// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { MemoryRouter } from 'react-router-dom';

vi.mock('../../services/aiKeyApi', () => ({
  getAiKeyStatus: vi.fn(),
  saveAiKey: vi.fn(),
  removeAiKey: vi.fn(),
}));

import { removeAiKey, saveAiKey } from '../../services/aiKeyApi';
import { AiKeySetup } from './AiKeySetup';

function renderSetup(props = {}) {
  return render(
    <MemoryRouter>
      <AiKeySetup onChange={vi.fn()} {...props} />
    </MemoryRouter>,
  );
}

describe('AiKeySetup', () => {
  afterEach(() => {
    cleanup();
    vi.clearAllMocks();
  });

  beforeEach(() => {
    saveAiKey.mockResolvedValue({
      configured: true,
      hint: '****abcd',
      updatedAt: '2026-01-01T00:00:00.000Z',
    });
    removeAiKey.mockResolvedValue();
  });

  it('shows sign-in and classic-search options for signed-out visitors', () => {
    renderSetup({ authenticated: false });

    expect(
      screen.getByRole('heading', { name: /sign in to connect your gemini api key/i }),
    ).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Sign in' })).toBeTruthy();
    expect(screen.getByRole('link', { name: 'Use classic search' })).toBeTruthy();
  });

  it('saves a trimmed key and reports the new status', async () => {
    const onChange = vi.fn();
    renderSetup({ onChange, configured: false });

    fireEvent.change(screen.getByPlaceholderText(/AIza/), {
      target: { value: '  AIzaExampleKeyForTesting1234567890  ' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save key' }));

    await waitFor(() => {
      expect(saveAiKey).toHaveBeenCalledWith('AIzaExampleKeyForTesting1234567890');
      expect(onChange).toHaveBeenCalledWith({
        configured: true,
        hint: '****abcd',
        updatedAt: '2026-01-01T00:00:00.000Z',
      });
    });
    expect(screen.getByRole('status').textContent).toMatch(/key saved/i);
  });

  it('removes a configured key', async () => {
    const onChange = vi.fn();
    renderSetup({ onChange, configured: true, hint: '****abcd' });

    fireEvent.click(screen.getByRole('button', { name: 'Remove' }));

    await waitFor(() => {
      expect(removeAiKey).toHaveBeenCalledTimes(1);
      expect(onChange).toHaveBeenCalledWith({
        configured: false,
        hint: null,
        updatedAt: null,
      });
    });
  });
});
