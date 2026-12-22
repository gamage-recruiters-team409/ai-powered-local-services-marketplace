import { useCallback, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';

import Button from '../../../shared/components/forms/Button';
import Input from '../../../shared/components/forms/Input';
import PasswordInput from '../../../shared/components/forms/PasswordInput';
import Checkbox from '../../../shared/components/forms/Checkbox';
import Alert from '../../../shared/components/feedback/Alert';
import PasswordRules from '../components/PasswordRules';
import GoogleSignInButton from '../components/GoogleSignInButton';
import GoogleFinishSignUp from '../components/GoogleFinishSignUp';
import { useAuth } from '../hooks/useAuth';
import { getErrorMessage } from '../utils/errorMessages';
import { resolvePostLoginRedirect } from '../utils/roleRedirect';
import {
  validateFullName,
  normalizeFullName,
  validateEmail,
  validatePhone,
  validatePassword,
  formatPhoneDigits,
  normalizePhoneForSubmission,
} from '../utils/validators';

const POLICY_VERSION = '1.0';

export default function RegisterPage({ previewState } = {}) {
  const navigate = useNavigate();
  const { register, loginWithGoogle } = useAuth();

  const [role, setRole] = useState('CUSTOMER');
  const [pendingGoogleToken, setPendingGoogleToken] = useState(null);
  const [name, setName] = useState('');
  const [email, setEmail] = useState(() => (previewState === 'error' ? 'name@example.lk' : ''));
  const [phone, setPhone] = useState(() => (previewState === 'error' ? '77 123 4567' : ''));
  const [password, setPassword] = useState('');
  const [acceptedTerms, setAcceptedTerms] = useState(false);

  const [errors, setErrors] = useState(() =>
    previewState === 'error'
      ? {
          email: 'Please enter a valid email address.',
          phone: 'Please enter a valid 9-digit phone number.',
          password:
            'Password must have at least 8 characters, an uppercase letter, a lowercase letter and a digit.',
        }
      : {}
  );
  const [serverError, setServerError] = useState(null);
  const [loading, setLoading] = useState(false);

  const validate = useCallback(() => {
    const newErrors = {};

    const nameErr = validateFullName(name, { requiredMessage: 'Please enter your full name.' });
    if (nameErr) newErrors.name = nameErr;

    const emailErr = validateEmail(email);
    if (emailErr) newErrors.email = emailErr;

    const phoneErr = validatePhone(phone);
    if (phoneErr) newErrors.phone = phoneErr;

    const passwordErr = validatePassword(password);
    if (passwordErr) newErrors.password = passwordErr;

    if (!acceptedTerms) {
      newErrors.acceptedTerms = 'You must agree to the Terms of Service and Privacy Policy.';
    }

    return newErrors;
  }, [name, email, phone, password, acceptedTerms]);

  const handleNameBlur = useCallback(() => {
    const err = validateFullName(name, { requiredMessage: 'Please enter your full name.' });
    setErrors((prev) => ({ ...prev, name: err || undefined }));
  }, [name]);

  const handleSubmit = useCallback(
    async (e) => {
      e.preventDefault();
      setServerError(null);

      const validationErrors = validate();
      setErrors(validationErrors);

      if (Object.keys(validationErrors).length > 0) {
        return;
      }

      setLoading(true);
      try {
        await register({
          name: normalizeFullName(name),
          email: email.trim(),
          phone: normalizePhoneForSubmission(phone),
          password,
          role,
          acceptedTerms: true,
          policyVersion: POLICY_VERSION,
        });

        navigate('/check-email', { state: { email: email.trim() }, replace: true });
      } catch (err) {
        const code = err.code || '';

        // Map field-level errors from backend
        if (err.fieldErrors && typeof err.fieldErrors === 'object') {
          const fieldMap = {};
          for (const [field, msg] of Object.entries(err.fieldErrors)) {
            fieldMap[field] = msg;
          }
          setErrors((prev) => ({ ...prev, ...fieldMap }));
        }

        setServerError({
          code,
          message: getErrorMessage(code, err.message),
        });
      } finally {
        setLoading(false);
      }
    },
    [validate, register, name, email, phone, password, role, navigate]
  );

  const handlePhoneChange = useCallback((e) => {
    setPhone(formatPhoneDigits(e.target.value));
  }, []);

  const handleGoogleCredential = useCallback(
    async (idToken) => {
      setServerError(null);
      setLoading(true);
      try {
        const payload = acceptedTerms
          ? { idToken, role, acceptedTerms: true, policyVersion: POLICY_VERSION }
          : { idToken };
        const result = await loginWithGoogle(payload);
        setPendingGoogleToken(null);
        navigate(resolvePostLoginRedirect(result.user), { replace: true });
      } catch (err) {
        if (err.code === 'GOOGLE_SIGNUP_REQUIRED') {
          setPendingGoogleToken(idToken);
        } else {
          const code = err.code || (err.status === 429 ? 'RATE_LIMITED' : 'GOOGLE_SIGN_IN_ERROR');
          setServerError({
            code,
            message: getErrorMessage(code, err.message),
          });
        }
      } finally {
        setLoading(false);
      }
    },
    [acceptedTerms, role, loginWithGoogle, navigate],
  );

  const handleFinishGoogleSignUp = useCallback(
    async ({ role: selectedRole, acceptedTerms: terms, policyVersion }) => {
      if (!pendingGoogleToken) return;
      setServerError(null);
      setLoading(true);
      try {
        const result = await loginWithGoogle({
          idToken: pendingGoogleToken,
          role: selectedRole,
          acceptedTerms: terms,
          policyVersion,
        });
        setPendingGoogleToken(null);
        navigate(resolvePostLoginRedirect(result.user), { replace: true });
      } catch (err) {
        const code = err.code || (err.status === 429 ? 'RATE_LIMITED' : 'GOOGLE_SIGN_IN_ERROR');
        setServerError({
          code,
          message: getErrorMessage(code, err.message),
        });
      } finally {
        setLoading(false);
      }
    },
    [pendingGoogleToken, loginWithGoogle, navigate],
  );

  const handleCancelGoogleSignUp = useCallback(() => {
    setPendingGoogleToken(null);
    setServerError(null);
  }, []);

  const handleGoogleUnavailable = useCallback(() => {
    setServerError({
      code: 'GOOGLE_SIGN_IN_UNAVAILABLE',
      message: getErrorMessage('GOOGLE_SIGN_IN_UNAVAILABLE'),
    });
  }, []);

  return (
    <div className="auth-card auth-card--wide">
      <div className="auth-card__brand-mark">
        <img src="/logo-with-brand-name.png" alt="F Y X O" className="auth-card__brand-logo" />
      </div>
      <hr className="auth-card__divider" />
      <h1 className="auth-card__title">Create your account</h1>

      <div aria-live="polite">
        {serverError && (
          <Alert variant="error" title={serverError.message} onClose={() => setServerError(null)} />
        )}
      </div>

      <form className="auth-form" onSubmit={handleSubmit} noValidate>
        {/* Role selector */}
        <div>
          <p className="auth-role-selector__label">Account type</p>
          <div className="auth-role-selector">
            <button
              type="button"
              className={`auth-role-card${role === 'CUSTOMER' ? ' auth-role-card--selected' : ''}`}
              onClick={() => setRole('CUSTOMER')}
              aria-pressed={role === 'CUSTOMER'}
            >
              <div className="auth-role-card__info">
                <span className="auth-role-card__title">Customer</span>
                <p>I want to book services</p>
              </div>
              <span className="auth-role-card__radio" aria-hidden="true" />
            </button>
            <button
              type="button"
              className={`auth-role-card${role === 'PROVIDER' ? ' auth-role-card--selected' : ''}`}
              onClick={() => setRole('PROVIDER')}
              aria-pressed={role === 'PROVIDER'}
            >
              <div className="auth-role-card__info">
                <span className="auth-role-card__title">Provider</span>
                <p>I want to offer services</p>
              </div>
              <span className="auth-role-card__radio" aria-hidden="true" />
            </button>
          </div>
        </div>

        {/* Name + Email row */}
        <div className="auth-form__row">
          <Input
            label="Full name"
            placeholder="Enter your full name"
            value={name}
            onChange={(e) => setName(e.target.value)}
            onBlur={handleNameBlur}
            error={errors.name}
            autoComplete="name"
            disabled={loading}
          />
          <Input
            label="Email"
            type="email"
            placeholder="name@example.lk"
            value={email}
            onChange={(e) => setEmail(e.target.value)}
            maxLength={254}
            error={errors.email}
            autoComplete="email"
            disabled={loading}
          />
        </div>

        {/* Phone + Password row */}
        <div className="auth-form__row">
          <div className="shared-field">
            <label className="shared-field__label" htmlFor="register-phone">
              Phone number
            </label>
            <div className={`auth-phone-control${errors.phone ? ' auth-phone-control--error' : ''}`}>
              <span className="auth-phone-control__prefix">+94</span>
              <input
                id="register-phone"
                type="tel"
                placeholder="77 123 4567"
                value={phone}
                onChange={handlePhoneChange}
                autoComplete="tel-national"
                disabled={loading}
                className="auth-phone-control__input"
                aria-invalid={errors.phone ? 'true' : undefined}
                aria-describedby={errors.phone ? 'register-phone-error' : undefined}
              />
            </div>
            {errors.phone && (
              <p className="shared-field__error" id="register-phone-error">
                {errors.phone}
              </p>
            )}
          </div>

          <div>
            <PasswordInput
              label="Password"
              placeholder="Create a password"
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              maxLength={72}
              error={errors.password}
              autoComplete="new-password"
              disabled={loading}
            />
            {password.length > 0 && <PasswordRules password={password} />}
          </div>
        </div>

        {/* Default hint when no errors and no password entered */}
        {!errors.phone && !errors.password && password.length === 0 && (
          <p className="auth-field-hint">
            Password: at least 8 characters with an uppercase letter, a lowercase letter and a digit.
          </p>
        )}

        {/* Divider line before terms and actions */}
        <hr className="auth-card__divider" style={{ margin: '20px 0 16px' }} />

        {/* Terms checkbox & Submit Button aligned horizontally */}
        <div className="auth-register-footer-row">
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

          <Button
            type="submit"
            variant="primary"
            loading={loading}
            disabled={loading}
            className="auth-register-submit-btn"
          >
            Create account →
          </Button>
        </div>
      </form>

      <div className="auth-form__separator">OR</div>

      {pendingGoogleToken ? (
        <GoogleFinishSignUp
          initialRole={role}
          loading={loading}
          onSubmit={handleFinishGoogleSignUp}
          onCancel={handleCancelGoogleSignUp}
        />
      ) : (
        <GoogleSignInButton
          onCredential={handleGoogleCredential}
          disabled={loading}
          onUnavailable={handleGoogleUnavailable}
        />
      )}

      <p className="auth-form__footer">
        Already have an account? <Link to="/login">Log in</Link>
      </p>
    </div>
  );
}
