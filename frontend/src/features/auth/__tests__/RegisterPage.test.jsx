// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as useAuthModule from '../hooks/useAuth';
import RegisterPage from '../pages/RegisterPage';

vi.mock('../hooks/useAuth');

describe('RegisterPage', () => {
  const mockRegister = vi.fn();
  const mockLoginWithGoogle = vi.fn();

  beforeEach(() => {
    vi.clearAllMocks();
    mockRegister.mockReset();
    mockLoginWithGoogle.mockReset();
    useAuthModule.useAuth.mockReturnValue({
      register: mockRegister,
      loginWithGoogle: mockLoginWithGoogle,
    });
  });

  afterEach(() => {
    cleanup();
    vi.unstubAllEnvs();
    delete window.google;
  });

  it('renders registration form fields and allows role selection', () => {
    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    expect(screen.getByRole('heading', { name: /create your account/i })).toBeTruthy();
    expect(screen.getByPlaceholderText(/enter your full name/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/name@example\.lk/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/77 123 4567/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/create a password/i)).toBeTruthy();
    expect(screen.getByRole('checkbox')).toBeTruthy();

    const providerCard = screen.getByRole('button', { name: /provider/i });
    fireEvent.click(providerCard);
    expect(providerCard.getAttribute('aria-pressed')).toBe('true');
  });

  it('validates client-side constraints when submitted empty', async () => {
    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    fireEvent.click(screen.getByRole('button', { name: /create account/i }));

    await waitFor(() => {
      expect(screen.getByText(/please enter your full name/i)).toBeTruthy();
      expect(screen.getByText(/please enter your email address/i)).toBeTruthy();
      expect(screen.getByText(/please enter your phone number/i)).toBeTruthy();
    });
    expect(mockRegister).not.toHaveBeenCalled();
  });

  it('submits valid registration data', async () => {
    mockRegister.mockResolvedValueOnce({ id: 'u1' });

    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    fireEvent.change(screen.getByPlaceholderText(/enter your full name/i), {
      target: { value: 'Kasun Perera' },
    });
    fireEvent.change(screen.getByPlaceholderText(/name@example\.lk/i), {
      target: { value: 'kasun@example.lk' },
    });
    fireEvent.change(screen.getByPlaceholderText(/77 123 4567/i), {
      target: { value: '771234567' },
    });
    fireEvent.change(screen.getByPlaceholderText(/create a password/i), {
      target: { value: 'ValidPass123!' },
    });
    fireEvent.click(screen.getByRole('checkbox'));

    fireEvent.click(screen.getByRole('button', { name: /create account/i }));

    await waitFor(() => {
      expect(mockRegister).toHaveBeenCalledWith(
        expect.objectContaining({
          name: 'Kasun Perera',
          email: 'kasun@example.lk',
          phone: '+94771234567',
          role: 'CUSTOMER',
          acceptedTerms: true,
          policyVersion: '1.0',
        })
      );
    });
  });

  it('validates name format on blur and rejects digits', async () => {
    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    const nameInput = screen.getByPlaceholderText(/enter your full name/i);
    fireEvent.change(nameInput, { target: { value: 'kalana test 14444' } });
    fireEvent.blur(nameInput);

    await waitFor(() => {
      expect(
        screen.getByText(/full name can only contain letters, spaces, apostrophes, hyphens and dots/i)
      ).toBeTruthy();
    });
  });

  it('normalizes multiple spaces in name when submitting valid form', async () => {
    mockRegister.mockResolvedValueOnce({ id: 'u2' });

    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    fireEvent.change(screen.getByPlaceholderText(/enter your full name/i), {
      target: { value: '  Kasun    Marie   Perera  ' },
    });
    fireEvent.change(screen.getByPlaceholderText(/name@example\.lk/i), {
      target: { value: 'kasun@example.lk' },
    });
    fireEvent.change(screen.getByPlaceholderText(/77 123 4567/i), {
      target: { value: '771234567' },
    });
    fireEvent.change(screen.getByPlaceholderText(/create a password/i), {
      target: { value: 'ValidPass123!' },
    });
    fireEvent.click(screen.getByRole('checkbox'));

    fireEvent.click(screen.getByRole('button', { name: /create account/i }));

    await waitFor(() => {
      expect(mockRegister).toHaveBeenCalledWith(
        expect.objectContaining({
          name: 'Kasun Marie Perera',
        })
      );
    });
  });

  it('displays validation error when full name exceeds 100 characters instead of silently truncating', async () => {
    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    const nameInput = screen.getByPlaceholderText(/enter your full name/i);
    expect(nameInput.getAttribute('maxlength')).toBeNull();

    const longName = 'Kasun ' + 'A'.repeat(96); // 102 chars
    fireEvent.change(nameInput, { target: { value: longName } });
    fireEvent.blur(nameInput);

    await waitFor(() => {
      expect(screen.getByText(/full name must be 100 characters or fewer/i)).toBeTruthy();
    });
  });

  it('sends preselected role and acceptedTerms on Google sign-up when already checked', async () => {
    vi.stubEnv('VITE_GOOGLE_CLIENT_ID', 'test-client-id');
    let gisCallback;
    window.google = {
      accounts: {
        id: {
          initialize: (cfg) => {
            gisCallback = cfg.callback;
          },
          renderButton: vi.fn(),
        },
      },
    };

    mockLoginWithGoogle.mockResolvedValue({ user: { id: 'u2', role: 'PROVIDER' } });

    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    fireEvent.click(screen.getByRole('button', { name: /provider/i }));
    fireEvent.click(screen.getByRole('checkbox'));

    gisCallback({ credential: 'google-reg-token' });

    await waitFor(() => {
      expect(mockLoginWithGoogle).toHaveBeenCalledTimes(1);
      expect(mockLoginWithGoogle).toHaveBeenCalledWith({
        idToken: 'google-reg-token',
        role: 'PROVIDER',
        acceptedTerms: true,
        policyVersion: '1.0',
      });
    });
  });

  it('shows friendly error when Google sign-up returns GOOGLE_EMAIL_NOT_AUTHORITATIVE', async () => {
    vi.stubEnv('VITE_GOOGLE_CLIENT_ID', 'test-client-id');
    let gisCallback;
    window.google = {
      accounts: {
        id: {
          initialize: (cfg) => {
            gisCallback = cfg.callback;
          },
          renderButton: vi.fn(),
        },
      },
    };

    mockLoginWithGoogle.mockRejectedValue({
      code: 'GOOGLE_EMAIL_NOT_AUTHORITATIVE',
      status: 403,
      message: 'Not authoritative',
    });

    render(
      <MemoryRouter>
        <RegisterPage />
      </MemoryRouter>
    );

    gisCallback({ credential: 'google-nonauth-token' });

    await waitFor(() => {
      expect(mockLoginWithGoogle).toHaveBeenCalledTimes(1);
      expect(screen.getByText(/google can't confirm ownership of this email address\./i)).toBeTruthy();
    });
  });
});
