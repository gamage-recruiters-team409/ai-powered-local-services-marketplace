import { useEffect, useRef, useState } from 'react';

const GIS_SCRIPT_SRC = 'https://accounts.google.com/gsi/client';

let gisLoadPromise = null;

function loadGisScript() {
  if (typeof window === 'undefined' || typeof document === 'undefined') {
    return Promise.reject(new Error('No DOM environment'));
  }

  if (window.google?.accounts?.id) {
    return Promise.resolve();
  }

  if (gisLoadPromise) {
    return gisLoadPromise;
  }

  gisLoadPromise = new Promise((resolve, reject) => {
    const existing = document.querySelector(`script[src="${GIS_SCRIPT_SRC}"]`);
    if (existing) {
      if (window.google?.accounts?.id) {
        resolve();
        return;
      }
      existing.addEventListener('load', () => resolve(), { once: true });
      existing.addEventListener('error', () => {
        existing.remove();
        gisLoadPromise = null;
        reject(new Error('Failed to load Google Identity Services'));
      }, { once: true });
      return;
    }

    const script = document.createElement('script');
    script.src = GIS_SCRIPT_SRC;
    script.async = true;
    script.defer = true;
    script.onload = () => resolve();
    script.onerror = () => {
      script.remove();
      gisLoadPromise = null;
      reject(new Error('Failed to load Google Identity Services'));
    };
    document.head.appendChild(script);
  });

  return gisLoadPromise;
}

export default function GoogleSignInButton({ onCredential, disabled = false, onUnavailable }) {
  const containerRef = useRef(null);
  const onCredentialRef = useRef(onCredential);
  const onUnavailableRef = useRef(onUnavailable);
  const disabledRef = useRef(disabled);
  const [loadFailed, setLoadFailed] = useState(false);
  const [retryCount, setRetryCount] = useState(0);

  useEffect(() => {
    onCredentialRef.current = onCredential;
    onUnavailableRef.current = onUnavailable;
    disabledRef.current = disabled;
  }, [onCredential, onUnavailable, disabled]);

  const clientId = (import.meta.env.VITE_GOOGLE_CLIENT_ID || '').trim();

  useEffect(() => {
    if (!clientId) {
      onUnavailableRef.current?.();
      return;
    }

    let cancelled = false;

    const initGis = () => {
      const gsi = window.google?.accounts?.id;
      if (!gsi || !containerRef.current) {
        onUnavailableRef.current?.();
        return;
      }

      gsi.initialize({
        client_id: clientId,
        callback: (response) => {
          if (!cancelled && !disabledRef.current && response?.credential) {
            onCredentialRef.current?.(response.credential);
          }
        },
      });

      containerRef.current.innerHTML = '';
      const width = containerRef.current.offsetWidth || 320;
      gsi.renderButton(containerRef.current, {
        theme: 'outline',
        size: 'large',
        text: 'continue_with',
        width: Math.min(Math.max(width, 200), 400),
      });
    };

    if (window.google?.accounts?.id) {
      initGis();
    } else {
      loadGisScript()
        .then(() => {
          if (!cancelled) {
            setLoadFailed(false);
            initGis();
          }
        })
        .catch(() => {
          if (!cancelled) {
            setLoadFailed(true);
            onUnavailableRef.current?.();
          }
        });
    }

    return () => {
      cancelled = true;
    };
  }, [clientId, retryCount]);

  if (!clientId) {
    return (
      <button
        type="button"
        className="auth-google-btn"
        disabled
        title="Google sign-in is not configured"
        aria-label="Continue with Google"
      >
        Continue with Google
      </button>
    );
  }

  if (loadFailed) {
    return (
      <div style={{ width: '100%' }}>
        <button
          type="button"
          className="auth-google-btn"
          disabled
          aria-label="Continue with Google"
        >
          Continue with Google
        </button>
        <p role="status" className="auth-card__description" style={{ marginTop: '8px', marginBottom: '4px' }}>
          Google sign-in is temporarily unavailable.
        </p>
        <button
          type="button"
          className="fb-link-btn"
          onClick={() => {
            setLoadFailed(false);
            setRetryCount((c) => c + 1);
          }}
        >
          Try again
        </button>
      </div>
    );
  }

  return (
    <div
      ref={containerRef}
      data-testid="google-signin-button"
      style={{
        width: '100%',
        display: 'flex',
        justifyContent: 'center',
        opacity: disabled ? 0.6 : 1,
        pointerEvents: disabled ? 'none' : 'auto',
      }}
    />
  );
}
