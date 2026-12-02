// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import * as useAuthModule from '../hooks/useAuth';
import LoginPage from '../pages/LoginPage';

vi.mock('../hooks/useAuth');
vi.mock('../api/authApi');

describe('LoginPage', () => {
  const mockLogin = vi.fn();
  const mockLoginWithGoogle = vi.fn();

  beforeEach(() => {
    vi.clearAllMocks();
    mockLogin.mockReset();
    mockLoginWithGoogle.mockReset();
    useAuthModule.useAuth.mockReturnValue({
      login: mockLogin,
      loginWithGoogle: mockLoginWithGoogle,
      isAuthenticated: false,
      isLoading: false,
    });
  });

  afterEach(() => {
    cleanup();
    vi.unstubAllEnvs();
    delete window.google;
  });

  it('renders login form with email, password fields and buttons', () => {
    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    expect(screen.getByRole('heading', { name: /log in/i })).toBeTruthy();
    expect(screen.getByPlaceholderText(/e\.g\. kasun@example\.lk/i)).toBeTruthy();
    expect(screen.getByPlaceholderText(/enter your password/i)).toBeTruthy();
    expect(screen.getByRole('button', { name: /log in/i })).toBeTruthy();
    expect(screen.getByRole('link', { name: /forgot password\?/i })).toBeTruthy();
    expect(screen.getByRole('link', { name: /create an account/i })).toBeTruthy();
  });

  it('validates email on submit', async () => {
    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    fireEvent.click(screen.getByRole('button', { name: /log in/i }));

    await waitFor(() => {
      expect(screen.getByText(/please enter your email address/i)).toBeTruthy();
    });
    expect(mockLogin).not.toHaveBeenCalled();
  });

  it('shows bad credentials error alert on failed login', async () => {
    mockLogin.mockRejectedValueOnce({
      code: 'BAD_CREDENTIALS',
      message: 'Bad credentials',
    });

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    fireEvent.change(screen.getByPlaceholderText(/e\.g\. kasun@example\.lk/i), {
      target: { value: 'kasun@example.lk' },
    });
    fireEvent.change(screen.getByPlaceholderText(/enter your password/i), {
      target: { value: 'WrongPass123!' },
    });

    fireEvent.click(screen.getByRole('button', { name: /log in/i }));

    await waitFor(() => {
      expect(screen.getByText(/incorrect email or password/i)).toBeTruthy();
    });
  });

  it('shows account locked alert on ACCOUNT_LOCKED code', async () => {
    mockLogin.mockRejectedValueOnce({
      code: 'ACCOUNT_LOCKED',
      message: 'Account locked',
    });

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    fireEvent.change(screen.getByPlaceholderText(/e\.g\. kasun@example\.lk/i), {
      target: { value: 'kasun@example.lk' },
    });
    fireEvent.change(screen.getByPlaceholderText(/enter your password/i), {
      target: { value: 'WrongPass123!' },
    });

    fireEvent.click(screen.getByRole('button', { name: /log in/i }));

    await waitFor(() => {
      expect(screen.getByText(/account temporarily locked/i)).toBeTruthy();
    });
  });

  it('shows unverified warning with resend option on EMAIL_NOT_VERIFIED', async () => {
    mockLogin.mockRejectedValueOnce({
      code: 'EMAIL_NOT_VERIFIED',
      message: 'Email not verified',
    });

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    fireEvent.change(screen.getByPlaceholderText(/e\.g\. kasun@example\.lk/i), {
      target: { value: 'kasun@example.lk' },
    });
    fireEvent.change(screen.getByPlaceholderText(/enter your password/i), {
      target: { value: 'Pass123!' },
    });

    fireEvent.click(screen.getByRole('button', { name: /log in/i }));

    await waitFor(() => {
      expect(screen.getByText(/your email is not verified yet/i)).toBeTruthy();
      expect(screen.getByRole('button', { name: /resend verification email/i })).toBeTruthy();
    });
  });

  it('handles Google sign-in returning user and new-user signup completion', async () => {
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

    mockLoginWithGoogle
      .mockRejectedValueOnce({ code: 'GOOGLE_SIGNUP_REQUIRED', status: 409 })
      .mockResolvedValueOnce({ user: { id: 'u1', role: 'PROVIDER' } });

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    gisCallback({ credential: 'google-id-token-123' });

    await waitFor(() => {
      expect(screen.getByText(/finish signing up with google/i)).toBeTruthy();
    });

    fireEvent.click(screen.getByRole('button', { name: /provider/i }));
    fireEvent.click(screen.getByRole('checkbox'));
    fireEvent.click(screen.getByRole('button', { name: /^continue$/i }));

    await waitFor(() => {
      expect(mockLoginWithGoogle).toHaveBeenLastCalledWith({
        idToken: 'google-id-token-123',
        role: 'PROVIDER',
        acceptedTerms: true,
        policyVersion: '1.0',
      });
    });

    vi.unstubAllEnvs();
    delete window.google;
  });

  it('shows friendly error when Google sign-in returns GOOGLE_SIGN_IN_NOT_ALLOWED', async () => {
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
      code: 'GOOGLE_SIGN_IN_NOT_ALLOWED',
      status: 403,
      message: 'Not allowed',
    });

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    gisCallback({ credential: 'admin-token' });

    await waitFor(() => {
      expect(mockLoginWithGoogle).toHaveBeenCalledTimes(1);
      expect(screen.getByText(/administrator accounts must sign in with email and password\./i)).toBeTruthy();
    });
  });

  it.each([
    ['GOOGLE_TOKEN_INVALID', 401, /google sign-in failed\. please try again\./i],
    ['GOOGLE_SIGN_IN_UNAVAILABLE', 503, /google sign-in is temporarily unavailable\. please use email and password\./i],
    ['GOOGLE_EMAIL_NOT_AUTHORITATIVE', 403, /google can't confirm ownership of this email address\./i],
    ['ACCOUNT_CONFLICT', 409, /we couldn't complete sign-in because of an account conflict\. please try again\./i],
  ])('shows friendly error when Google sign-in returns %s', async (code, status, expectedText) => {
    vi.stubEnv('VITE_GOOGLE_CLIENT_ID', 'test-client-id');
    let gisCallback = null;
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
      code,
      status,
      message: 'Error',
    });

    render(
      <MemoryRouter>
        <LoginPage />
      </MemoryRouter>
    );

    gisCallback({ credential: 'token' });

    await waitFor(() => {
      expect(mockLoginWithGoogle).toHaveBeenCalledTimes(1);
      expect(screen.getByText(expectedText)).toBeTruthy();
    });
  });
});
