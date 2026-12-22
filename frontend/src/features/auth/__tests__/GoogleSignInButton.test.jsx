// @vitest-environment jsdom
import { describe, it, expect, vi, beforeEach, afterEach } from 'vitest';
import { render, screen, cleanup, fireEvent, waitFor } from '@testing-library/react';
import GoogleSignInButton from '../components/GoogleSignInButton';

describe('GoogleSignInButton', () => {
  const originalGoogle = window.google;

  beforeEach(() => {
    vi.unstubAllEnvs();
    delete window.google;
    document.head.querySelectorAll('script[src*="accounts.google.com/gsi/client"]').forEach((s) => s.remove());
  });

  afterEach(() => {
    cleanup();
    vi.unstubAllEnvs();
    if (originalGoogle === undefined) {
      delete window.google;
    } else {
      window.google = originalGoogle;
    }
  });

  it('renders disabled fallback button when VITE_GOOGLE_CLIENT_ID is missing', () => {
    vi.stubEnv('VITE_GOOGLE_CLIENT_ID', '');
    render(<GoogleSignInButton onCredential={vi.fn()} />);

    const btn = screen.getByRole('button', { name: /continue with google/i });
    expect(btn.disabled).toBe(true);
  });

  it('initializes GIS and invokes onCredential when credential callback fires', () => {
    vi.stubEnv('VITE_GOOGLE_CLIENT_ID', 'test-client-id.apps.googleusercontent.com');
    const initialize = vi.fn();
    const renderButton = vi.fn();
    window.google = {
      accounts: {
        id: {
          initialize,
          renderButton,
        },
      },
    };

    const onCredential = vi.fn();
    render(<GoogleSignInButton onCredential={onCredential} />);

    expect(initialize).toHaveBeenCalledTimes(1);
    const config = initialize.mock.calls[0][0];
    expect(config.client_id).toBe('test-client-id.apps.googleusercontent.com');
    expect(renderButton).toHaveBeenCalledTimes(1);

    config.callback({ credential: 'mock-id-token' });
    expect(onCredential).toHaveBeenCalledWith('mock-id-token');
  });

  it('removes failed script, shows unavailable fallback, and recovers on retry', async () => {
    vi.stubEnv('VITE_GOOGLE_CLIENT_ID', 'test-client-id.apps.googleusercontent.com');
    const onUnavailable = vi.fn();
    render(<GoogleSignInButton onCredential={vi.fn()} onUnavailable={onUnavailable} />);

    const firstScript = document.head.querySelector('script[src*="accounts.google.com/gsi/client"]');
    expect(firstScript).toBeTruthy();

    firstScript.dispatchEvent(new Event('error'));

    await waitFor(() => {
      expect(screen.getByRole('status').textContent).toMatch(/google sign-in is temporarily unavailable\./i);
    });
    expect(screen.getByRole('button', { name: /continue with google/i }).disabled).toBe(true);
    expect(document.head.querySelector('script[src*="accounts.google.com/gsi/client"]')).toBeNull();
    expect(onUnavailable).toHaveBeenCalledTimes(1);

    const initialize = vi.fn();
    const renderButton = vi.fn();
    window.google = {
      accounts: {
        id: {
          initialize,
          renderButton,
        },
      },
    };

    fireEvent.click(screen.getByRole('button', { name: /try again/i }));

    await waitFor(() => {
      expect(initialize).toHaveBeenCalledTimes(1);
    });
  });
});
