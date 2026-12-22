import { useEffect, useRef, useState } from 'react';

import Button from '../../../shared/components/forms/Button';
import Checkbox from '../../../shared/components/forms/Checkbox';

export const GOOGLE_SIGNUP_POLICY_VERSION = '1.0';

export default function GoogleFinishSignUp({
  initialRole = 'CUSTOMER',
  loading = false,
  onSubmit,
  onCancel,
}) {
  const [role, setRole] = useState(initialRole || '');
  const [acceptedTerms, setAcceptedTerms] = useState(false);
  const [errors, setErrors] = useState({});
  const headingRef = useRef(null);

  useEffect(() => {
    headingRef.current?.focus();
  }, []);

  const handleSubmit = (e) => {
    e.preventDefault();
    const nextErrors = {};

    if (role !== 'CUSTOMER' && role !== 'PROVIDER') {
      nextErrors.role = 'Please select an account type.';
    }
    if (!acceptedTerms) {
      nextErrors.acceptedTerms = 'Please accept the Terms of Service and Privacy Policy.';
    }

    setErrors(nextErrors);
    if (Object.keys(nextErrors).length > 0) {
      return;
    }

    onSubmit({
      role,
      acceptedTerms: true,
      policyVersion: GOOGLE_SIGNUP_POLICY_VERSION,
    });
  };

  return (
    <form className="auth-form" onSubmit={handleSubmit} noValidate data-testid="google-finish-signup">
      <h2 ref={headingRef} tabIndex={-1} className="auth-card__title" style={{ fontSize: '1.125rem', marginBottom: '4px' }}>
        Finish signing up with Google
      </h2>
      <p className="auth-card__description" style={{ marginBottom: '12px' }}>
        Choose your account type and accept the terms to finish creating your account.
      </p>

      <div>
        <p className="auth-role-selector__label">Account type</p>
        <div className="auth-role-selector">
          <button
            type="button"
            className={`auth-role-card${role === 'CUSTOMER' ? ' auth-role-card--selected' : ''}`}
            onClick={() => setRole('CUSTOMER')}
            aria-pressed={role === 'CUSTOMER'}
            disabled={loading}
          >
            <div className="auth-role-card__info">
              <span className="auth-role-card__title">Customer</span>
            </div>
          </button>

          <button
            type="button"
            className={`auth-role-card${role === 'PROVIDER' ? ' auth-role-card--selected' : ''}`}
            onClick={() => setRole('PROVIDER')}
            aria-pressed={role === 'PROVIDER'}
            disabled={loading}
          >
            <div className="auth-role-card__info">
              <span className="auth-role-card__title">Service Provider</span>
            </div>
          </button>
        </div>
        {errors.role && (
          <p className="auth-field-hint" style={{ color: '#b91c1c', marginTop: '6px' }}>
            {errors.role}
          </p>
        )}
      </div>

      <div style={{ marginTop: '12px' }}>
        <Checkbox
          label={
            <>
              I agree to the{' '}
              <a href="/terms" target="_blank" rel="noopener noreferrer">
                Terms of Service
              </a>{' '}
              and{' '}
              <a href="/privacy" target="_blank" rel="noopener noreferrer">
                Privacy Policy
              </a>
            </>
          }
          checked={acceptedTerms}
          onChange={(e) => setAcceptedTerms(e.target.checked)}
          error={errors.acceptedTerms}
          disabled={loading}
        />
      </div>

      <div className="auth-form__actions" style={{ display: 'flex', gap: '12px', marginTop: '16px' }}>
        <Button
          type="button"
          variant="secondary"
          onClick={onCancel}
          disabled={loading}
          style={{ flex: 1 }}
        >
          Cancel
        </Button>
        <Button
          type="submit"
          variant="primary"
          loading={loading}
          disabled={loading}
          style={{ flex: 1 }}
        >
          Continue
        </Button>
      </div>
    </form>
  );
}
