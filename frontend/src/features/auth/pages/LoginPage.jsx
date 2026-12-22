import { useCallback, useState } from 'react';
import { Link, useLocation, useNavigate } from 'react-router-dom';

import Button from '../../../shared/components/forms/Button';
import Input from '../../../shared/components/forms/Input';
import PasswordInput from '../../../shared/components/forms/PasswordInput';
import Alert from '../../../shared/components/feedback/Alert';
import { useAuth } from '../hooks/useAuth';
import { getErrorMessage } from '../utils/errorMessages';
import { validateEmail } from '../utils/validators';
import { resolvePostLoginRedirect } from '../utils/roleRedirect';
import * as authApi from '../api/authApi';
import GoogleSignInButton from '../components/GoogleSignInButton';
import GoogleFinishSignUp from '../components/GoogleFinishSignUp';

export default function LoginPage({ previewState } = {}) {
  const navigate = useNavigate();
  const location = useLocation();
  const { login, loginWithGoogle } = useAuth();

  const [email, setEmail] = useState(() => {
    if (previewState === 'error') return 'kasun.fernando@example.lk';
    if (previewState === 'email-not-verified') return 'kasun@example.lk';
    if (previewState === 'account-locked') return 'kasun.perera@colombo.lk';
    return '';
  });
  const [password, setPassword] = useState(() => {
    if (previewState === 'error') return 'SecurePass123!#';
    return '';
  });
  const [error, setError] = useState(() => {
    if (previewState === 'error') {
      return { code: 'BAD_CREDENTIALS', message: 'Incorrect email or password.' };
    }
    if (previewState === 'email-not-verified') {
      return { code: 'EMAIL_NOT_VERIFIED', message: 'Email not verified' };
    }
    if (previewState === 'account-locked') {
      return { code: 'ACCOUNT_LOCKED', message: 'Account locked' };
    }
    return null;
  });
  const [emailError, setEmailError] = useState(null);
  const [loading, setLoading] = useState(false);
  const [resending, setResending] = useState(false);
  const [pendingGoogleToken, setPendingGoogleToken] = useState(null);

  const handleSubmit = useCallback(
    async (e) => {
      e.preventDefault();
      setError(null);
      setEmailError(null);

      const emailValidation = validateEmail(email);
      if (emailValidation) {
        setEmailError(emailValidation);
        return;
      }

      if (!password) {
        setError({ code: null, message: 'Please enter your password.' });
        return;
      }

      setLoading(true);
      try {
        const result = await login({ email: email.trim(), password });

        if (result.mustChangePassword) {
          navigate('/change-password', { replace: true });
          return;
        }

        const redirectTo = resolvePostLoginRedirect(result.user, location.state?.from);
        navigate(redirectTo, { replace: true });
      } catch (err) {
        const code = err.code || '';
        const retryAfterSeconds = err.retryAfterSeconds;

        setError({
          code,
          message: getErrorMessage(code, err.message),
          retryAfterSeconds: retryAfterSeconds || null,
        });
      } finally {
        setLoading(false);
      }
    },
    [email, password, login, navigate, location.state]
  );

  const handleResendVerification = useCallback(async () => {
    setResending(true);
    try {
      await authApi.resendVerification(email.trim());
      navigate('/check-email', { state: { email: email.trim() }, replace: true });
    } catch (err) {
      // Show error but stay on login
      setError({
        code: err.code,
        message: 'Failed to resend verification email. Please try again.',
      });
    } finally {
      setResending(false);
    }
  }, [email, navigate]);

  const handleGoogleCredential = useCallback(
    async (idToken) => {
      setError(null);
      setLoading(true);
      try {
        const result = await loginWithGoogle({ idToken });
        setPendingGoogleToken(null);
        const redirectTarget = resolvePostLoginRedirect(result.user, location.state?.from);
        navigate(redirectTarget, { replace: true });
      } catch (err) {
        if (err.code === 'GOOGLE_SIGNUP_REQUIRED') {
          setPendingGoogleToken(idToken);
        } else {
          const code = err.code || (err.status === 429 ? 'RATE_LIMITED' : 'GOOGLE_SIGN_IN_ERROR');
          setError({
            code,
            message: getErrorMessage(code, err.message),
            retryAfterSeconds: err.retryAfterSeconds,
          });
        }
      } finally {
        setLoading(false);
      }
    },
    [loginWithGoogle, location.state, navigate],
  );

  const handleFinishGoogleSignUp = useCallback(
    async ({ role, acceptedTerms, policyVersion }) => {
      if (!pendingGoogleToken) return;
      setError(null);
      setLoading(true);
      try {
        const result = await loginWithGoogle({
          idToken: pendingGoogleToken,
          role,
          acceptedTerms,
          policyVersion,
        });
        setPendingGoogleToken(null);
        const redirectTarget = resolvePostLoginRedirect(result.user, location.state?.from);
        navigate(redirectTarget, { replace: true });
      } catch (err) {
        const code = err.code || (err.status === 429 ? 'RATE_LIMITED' : 'GOOGLE_SIGN_IN_ERROR');
        setError({
          code,
          message: getErrorMessage(code, err.message),
          retryAfterSeconds: err.retryAfterSeconds,
        });
      } finally {
        setLoading(false);
      }
    },
    [pendingGoogleToken, loginWithGoogle, location.state, navigate],
  );

  const handleCancelGoogleSignUp = useCallback(() => {
    setPendingGoogleToken(null);
    setError(null);
  }, []);

  const handleGoogleUnavailable = useCallback(() => {
    setError({
      code: 'GOOGLE_SIGN_IN_UNAVAILABLE',
      message: getErrorMessage('GOOGLE_SIGN_IN_UNAVAILABLE'),
    });
  }, []);

  const isEmailNotVerified = error?.code === 'EMAIL_NOT_VERIFIED';
  const isAccountLocked = error?.code === 'ACCOUNT_LOCKED';
  const isBadCredentials = error?.code === 'BAD_CREDENTIALS';
  const isRateLimited = error?.code === 'RATE_LIMITED';

  let alertVariant = 'error';
  let alertTitle = error?.message || '';
  let alertChildren = null;

  if (isEmailNotVerified) {
    alertVariant = 'warning';
    alertTitle = 'Your email is not verified yet.';
    alertChildren = (
      <>
        Please verify your email to log in.{' '}
        <button
          type="button"
          className="fb-link-btn"
          onClick={handleResendVerification}
          disabled={resending}
          style={{ fontWeight: 600 }}
        >
          Resend verification email
        </button>
      </>
    );
  } else if (isAccountLocked) {
    alertVariant = 'warning';
    alertTitle = 'Account temporarily locked';
    alertChildren = 'Your account has been temporarily locked for 15 minutes due to multiple failed login attempts.';
  } else if (isBadCredentials) {
    alertTitle = 'Incorrect email or password.';
    alertChildren = 'Please verify your credentials or reset your password below.';
  } else if (isRateLimited) {
    alertTitle = 'Too many requests.';
    alertChildren = error.retryAfterSeconds
      ? `Please try again in ${error.retryAfterSeconds} seconds.`
      : 'Please try again later.';
  }

  return (
    <div className="auth-card">
      <div className="auth-card__brand-mark">
        <img src="/logo-with-brand-name.png" alt="F Y X O" className="auth-card__brand-logo" />
      </div>
      <hr className="auth-card__divider" />
      <h1 className="auth-card__title">Log in</h1>

      <div aria-live="polite">
        {error && (
          <div style={{ marginBottom: '16px' }}>
            <Alert
              variant={alertVariant}
              title={alertTitle}
              onClose={() => setError(null)}
            >
              {alertChildren}
            </Alert>
          </div>
        )}
      </div>

      {pendingGoogleToken ? (
        <GoogleFinishSignUp
          loading={loading}
          onSubmit={handleFinishGoogleSignUp}
          onCancel={handleCancelGoogleSignUp}
        />
      ) : (
        <form className="auth-form" onSubmit={handleSubmit} noValidate>
        <Input
          label="Email"
          type="email"
          placeholder="e.g. kasun@example.lk"
          value={email}
          onChange={(e) => setEmail(e.target.value)}
          error={emailError || (isBadCredentials ? 'Authentication failed' : null)}
          autoComplete="email"
          disabled={loading}
        />

        <PasswordInput
          label="Password"
          placeholder="Enter your password"
          value={password}
          onChange={(e) => setPassword(e.target.value)}
          autoComplete="current-password"
          disabled={loading}
        />

        <Link to="/forgot-password" className="auth-form__forgot-link">
          Forgot password?
        </Link>

        <div className="auth-form__actions">
          <Button
            type="submit"
            variant="primary"
            loading={loading}
            disabled={loading}
            className="shared-btn--full-width"
            style={{ width: '100%' }}
          >
            Log in →
          </Button>
        </div>

        <div className="auth-form__separator">OR</div>

        <GoogleSignInButton
          onCredential={handleGoogleCredential}
          disabled={loading}
          onUnavailable={handleGoogleUnavailable}
        />
      </form>
      )}

      <p className="auth-form__footer">
        New here? <Link to="/register">Create an account</Link>
      </p>
    </div>
  );
}
