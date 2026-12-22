import { useState } from 'react';
import { Link } from 'react-router-dom';

import { removeAiKey, saveAiKey } from '../../services/aiKeyApi';
import styles from './AiKeySetup.module.css';

const AI_STUDIO_URL = 'https://aistudio.google.com/app/apikey';

function getFailureMessage(failure, fallback) {
  const data = failure?.response?.data;
  const fieldErrors = data?.fieldErrors;
  if (Array.isArray(fieldErrors) && fieldErrors.length > 0) {
    const messages = fieldErrors.map((item) => item?.message).filter(Boolean);
    if (messages.length > 0) return messages.join(' ');
  }
  return data?.message || failure?.message || fallback;
}

function formatUpdatedAt(updatedAt) {
  if (!updatedAt) return null;
  const date = new Date(updatedAt);
  if (Number.isNaN(date.getTime())) return null;
  return date.toLocaleDateString(undefined, {
    year: 'numeric',
    month: 'short',
    day: 'numeric',
  });
}

export function AiKeyInstructions() {
  return (
    <details className={styles.instructions} open>
      <summary>How to get a free Gemini API key</summary>
      <ol>
        <li>
          Open{' '}
          <a href={AI_STUDIO_URL} target="_blank" rel="noreferrer">
            Google AI Studio
          </a>{' '}
          and sign in with your Google account.
        </li>
        <li>Choose <strong>Get API key</strong>, then create a key for a new or existing project.</li>
        <li>Copy the key (it usually starts with <code>AIza</code> or <code>AQ.</code>) and paste it here.</li>
        <li>Save. The key is encrypted and linked only to your account.</li>
      </ol>
      <p className={styles.instructionsNote}>
        Google AI Studio has a free tier. Usage limits and billing are controlled by your own Google
        account.
      </p>
    </details>
  );
}

export function AiKeySetup({
  authenticated = true,
  configured = false,
  decryptable = true,
  hint = null,
  updatedAt = null,
  onChange,
  compact = false,
}) {
  const needsReconnect = configured && decryptable === false;
  const [apiKey, setApiKey] = useState('');
  const [saving, setSaving] = useState(false);
  const [removing, setRemoving] = useState(false);
  const [error, setError] = useState('');
  const [success, setSuccess] = useState('');
  const [showForm, setShowForm] = useState(!configured || needsReconnect);

  const updatedLabel = formatUpdatedAt(updatedAt);

  const handleSave = async (event) => {
    event.preventDefault();
    setError('');
    setSuccess('');
    const trimmed = apiKey.trim();
    if (!trimmed) {
      setError('Enter your Gemini API key first.');
      return;
    }

    setSaving(true);
    try {
      const status = await saveAiKey(trimmed);
      setApiKey('');
      setShowForm(false);
      setSuccess('Gemini key saved. AI search is ready.');
      onChange?.(status);
    } catch (failure) {
      setError(getFailureMessage(failure, 'Could not save the API key.'));
    } finally {
      setSaving(false);
    }
  };

  const handleRemove = async () => {
    setError('');
    setSuccess('');
    setRemoving(true);
    try {
      await removeAiKey();
      setShowForm(true);
      setSuccess('Gemini key removed.');
      onChange?.({ configured: false, hint: null, updatedAt: null });
    } catch (failure) {
      setError(getFailureMessage(failure, 'Could not remove the API key.'));
    } finally {
      setRemoving(false);
    }
  };

  if (!authenticated) {
    return (
      <section className={`${styles.card} ${compact ? styles.compact : ''}`} aria-labelledby="ai-key-heading">
        <div className={styles.header}>
          <div>
            <span className={styles.eyebrow}>AI search access</span>
            <h2 id="ai-key-heading">Sign in to connect your Gemini API key</h2>
          </div>
          <span className={`${styles.badge} ${styles.badgeOff}`}>Sign-in required</span>
        </div>
        <p className={styles.lead}>
          AI-assisted search uses your own Gemini API key. Sign in, then add the key here or in your
          profile settings.
        </p>
        <AiKeyInstructions />
        <div className={styles.actions}>
          <Link className={styles.primary} to="/login">
            Sign in
          </Link>
          <Link className={styles.secondary} to="/search">
            Use classic search
          </Link>
        </div>
      </section>
    );
  }

  return (
    <section className={`${styles.card} ${compact ? styles.compact : ''}`} aria-labelledby="ai-key-heading">
      <div className={styles.header}>
        <div>
          <span className={styles.eyebrow}>AI search access</span>
          <h2 id="ai-key-heading">Gemini API key</h2>
        </div>
        <span
          className={`${styles.badge} ${
            configured && !needsReconnect ? styles.badgeOn : styles.badgeOff
          }`}
        >
          {needsReconnect ? 'Reconnect required' : configured ? 'Connected' : 'Not connected'}
        </span>
      </div>

      <p className={styles.lead}>
        {needsReconnect
          ? `Your saved key ${hint || ''} could not be decrypted (for example after an encryption key rotation) and is not active. Save a new key below or remove it.`
          : configured
            ? `Your key ${hint || ''} is saved on your account. It is only used for AI search and never shown again.`
            : 'Add your own Gemini key to turn natural-language search into filters and an explained result order.'}
      </p>

      {configured && (
        <div className={styles.statusRow}>
          <div className={styles.statusText}>
            <strong>{hint || 'Saved key'}</strong>
            {updatedLabel && <span>Updated {updatedLabel}</span>}
          </div>
          <div className={styles.statusActions}>
            <button
              type="button"
              className={styles.linkButton}
              onClick={() => {
                setShowForm((current) => !current);
                setSuccess('');
                setError('');
              }}
            >
              {showForm ? 'Cancel' : 'Replace key'}
            </button>
            <button
              type="button"
              className={styles.dangerButton}
              onClick={handleRemove}
              disabled={removing}
            >
              {removing ? 'Removing...' : 'Remove'}
            </button>
          </div>
        </div>
      )}

      {(showForm || !configured) && (
        <form className={styles.form} onSubmit={handleSave}>
          <label htmlFor="ai-api-key-input">Gemini API key</label>
          <div className={styles.inputRow}>
            <input
              id="ai-api-key-input"
              type="password"
              value={apiKey}
              onChange={(event) => setApiKey(event.target.value)}
              placeholder="AIza... or AQ..."
              autoComplete="off"
              spellCheck={false}
              maxLength={200}
              disabled={saving || removing}
            />
            <button type="submit" className={styles.primary} disabled={saving || removing}>
              {saving ? 'Saving...' : 'Save key'}
            </button>
          </div>
          <p className={styles.helper}>
            Stored encrypted in your profile. Never logged, never shown to other users.
          </p>
        </form>
      )}

      {error && (
        <p className={styles.error} role="alert">
          {error}
        </p>
      )}
      {success && (
        <p className={styles.success} role="status">
          {success}
        </p>
      )}

      {(showForm || !configured) && <AiKeyInstructions />}

      <p className={styles.footnote}>
        Prefer to manage this later? You can always update or remove the key from your profile
        settings.
      </p>
    </section>
  );
}

export default AiKeySetup;
