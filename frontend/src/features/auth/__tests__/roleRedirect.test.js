// @vitest-environment jsdom
import { afterEach, describe, expect, it } from 'vitest';
import { cleanup } from '@testing-library/react';
import {
  DEFAULT_ADMIN_HOME,
  DEFAULT_CUSTOMER_HOME,
  DEFAULT_PROVIDER_HOME,
  getRoleHomePath,
  resolvePostLoginRedirect,
} from '../utils/roleRedirect';

describe('roleRedirect', () => {
  afterEach(() => {
    cleanup();
  });

  it('directs every admin role to /admin', () => {
    expect(getRoleHomePath('ADMIN')).toBe(DEFAULT_ADMIN_HOME);
    expect(getRoleHomePath('SUPER_ADMIN')).toBe(DEFAULT_ADMIN_HOME);
    expect(getRoleHomePath('SUPPORT_ADMIN')).toBe(DEFAULT_ADMIN_HOME);
    expect(getRoleHomePath('MODERATOR')).toBe(DEFAULT_ADMIN_HOME);
    expect(getRoleHomePath('FINANCE_ADMIN')).toBe(DEFAULT_ADMIN_HOME);
  });

  it('directs PROVIDER to /provider/profile', () => {
    expect(getRoleHomePath('PROVIDER')).toBe(DEFAULT_PROVIDER_HOME);
  });

  it('directs CUSTOMER to /', () => {
    expect(getRoleHomePath('CUSTOMER')).toBe(DEFAULT_CUSTOMER_HOME);
  });

  it('directs unknown role or null/undefined to safe fallback /', () => {
    expect(getRoleHomePath(null)).toBe(DEFAULT_CUSTOMER_HOME);
    expect(getRoleHomePath(undefined)).toBe(DEFAULT_CUSTOMER_HOME);
    expect(getRoleHomePath('UNKNOWN_ROLE')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(getRoleHomePath('')).toBe(DEFAULT_CUSTOMER_HOME);
  });

  it('resolves state.from when safe and role-permitted', () => {
    const customer = { role: 'CUSTOMER' };
    expect(resolvePostLoginRedirect(customer, '/search?q=plumber')).toBe('/search?q=plumber');

    const provider = { role: 'PROVIDER' };
    expect(resolvePostLoginRedirect(provider, '/provider/earnings')).toBe('/provider/earnings');
    expect(resolvePostLoginRedirect(provider, '/provider/verification')).toBe('/provider/verification');
    expect(resolvePostLoginRedirect(provider, '/provider/disputes')).toBe('/provider/disputes');
  });

  it('prevents PROVIDER from being redirected to /customer/* or /admin/*', () => {
    const provider = { role: 'PROVIDER' };
    expect(resolvePostLoginRedirect(provider, '/customer/profile')).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, '/customer/payments')).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, '/admin/disputes')).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, '/admin')).toBe(DEFAULT_PROVIDER_HOME);
  });

  it('prevents CUSTOMER from being redirected to /provider/* or /admin/*', () => {
    const customer = { role: 'CUSTOMER' };
    expect(resolvePostLoginRedirect(customer, '/provider/profile')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/provider/earnings')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/admin/disputes')).toBe(DEFAULT_CUSTOMER_HOME);
  });

  it('falls back to role home when state.from points to an auth page', () => {
    const customer = { role: 'CUSTOMER' };
    expect(resolvePostLoginRedirect(customer, '/login')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/register')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/forgot-password')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/reset-password')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/verify-email')).toBe(DEFAULT_CUSTOMER_HOME);
    expect(resolvePostLoginRedirect(customer, '/check-email')).toBe(DEFAULT_CUSTOMER_HOME);

    const provider = { role: 'PROVIDER' };
    expect(resolvePostLoginRedirect(provider, '/login')).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, '/register')).toBe(DEFAULT_PROVIDER_HOME);

    const admin = { role: 'ADMIN' };
    expect(resolvePostLoginRedirect(admin, '/login')).toBe(DEFAULT_ADMIN_HOME);
  });

  it('falls back to role home when state.from is missing or invalid', () => {
    const provider = { role: 'PROVIDER' };
    expect(resolvePostLoginRedirect(provider, null)).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, undefined)).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, '')).toBe(DEFAULT_PROVIDER_HOME);
    expect(resolvePostLoginRedirect(provider, 'https://external-malicious.com')).toBe(DEFAULT_PROVIDER_HOME);
  });
});
