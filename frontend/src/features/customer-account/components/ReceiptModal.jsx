import { useEffect, useRef, useState, useCallback } from 'react';
import { createPortal } from 'react-dom';
import { getReceipt, downloadReceipt } from '../services/paymentsApi';
import baseStyles from '../customerAccount.module.css';
import styles from './PaymentModals.module.css';

function formatDate(isoString) {
  if (!isoString) return '—';
  try {
    const d = new Date(isoString);
    return d.toLocaleDateString('en-GB', {
      day: 'numeric',
      month: 'short',
      year: 'numeric',
    });
  } catch {
    return '—';
  }
}

function formatAmount(amount) {
  if (amount == null) return '0';
  const num = Number(amount);
  if (isNaN(num)) return String(amount);
  return num.toLocaleString('en-US');
}

function ReceiptModalContent({ paymentId, onClose }) {
  const [loading, setLoading] = useState(() => Boolean(paymentId));
  const [downloading, setDownloading] = useState(false);
  const [receipt, setReceipt] = useState(null);
  const [error, setError] = useState(null);

  const dialogRef = useRef(null);
  const openerRef = useRef(null);
  const activeRequestIdRef = useRef(0);
  const onCloseRef = useRef(onClose);

  useEffect(() => {
    onCloseRef.current = onClose;
  }, [onClose]);

  useEffect(() => {
    return () => {
      activeRequestIdRef.current += 1;
    };
  }, []);

  // Lock body scroll while modal is mounted
  useEffect(() => {
    const originalOverflow = document.body.style.overflow;
    document.body.style.overflow = 'hidden';

    return () => {
      document.body.style.overflow = originalOverflow;
    };
  }, []);

  // Focus trap, escape key, and focus restoration
  useEffect(() => {
    openerRef.current = document.activeElement;

    const handleKeyDown = (e) => {
      if (e.key === 'Escape') {
        e.preventDefault();
        onCloseRef.current?.();
        return;
      }
      if (e.key === 'Tab' && dialogRef.current) {
        const focusable = dialogRef.current.querySelectorAll(
          'button:not([disabled]), [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'
        );
        if (focusable.length === 0) return;
        const first = focusable[0];
        const last = focusable[focusable.length - 1];

        if (e.shiftKey && document.activeElement === first) {
          e.preventDefault();
          last.focus();
        } else if (!e.shiftKey && document.activeElement === last) {
          e.preventDefault();
          first.focus();
        }
      }
    };

    window.addEventListener('keydown', handleKeyDown);

    const timer = setTimeout(() => {
      const focusable = dialogRef.current?.querySelector('button:not([disabled])');
      if (focusable) focusable.focus();
    }, 50);

    return () => {
      window.removeEventListener('keydown', handleKeyDown);
      clearTimeout(timer);
      if (openerRef.current && typeof openerRef.current.focus === 'function') {
        openerRef.current.focus();
      }
    };
  }, []);

  // Load receipt data
  useEffect(() => {
    if (!paymentId) return;

    let cancelled = false;
    const requestId = ++activeRequestIdRef.current;

    getReceipt(paymentId)
      .then((data) => {
        if (!cancelled && requestId === activeRequestIdRef.current) {
          setReceipt(data);
          setLoading(false);
        }
      })
      .catch((err) => {
        if (!cancelled && requestId === activeRequestIdRef.current) {
          const status = err.status || err.response?.status;
          const errorCode = err.code || err.response?.data?.code || err.response?.data?.error;
          if (status === 404 || errorCode === 'RECEIPT_NOT_FOUND' || errorCode === 'PAYMENT_NOT_FOUND') {
            setError('No receipt is available for this payment yet.');
          } else {
            const serverMsg = err.response?.data?.message || err.message;
            setError(serverMsg || 'Failed to load receipt details.');
          }
          setLoading(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, [paymentId]);

  const handleDownload = useCallback(async () => {
    if (!paymentId || downloading) return;
    setDownloading(true);
    setError(null);
    try {
      const blob = await downloadReceipt(paymentId);
      const url = window.URL.createObjectURL(blob);
      const filename = `receipt-${receipt?.receiptReference || paymentId}.pdf`;
      const a = document.createElement('a');
      a.href = url;
      a.download = filename;
      document.body.appendChild(a);
      a.click();
      document.body.removeChild(a);
      window.URL.revokeObjectURL(url);
    } catch (err) {
      const errorCode = err?.code;
      let message = 'Failed to download receipt. Please try again.';
      if (errorCode === 'PRICE_SNAPSHOT_MISSING') {
        message = "The PDF for this receipt isn't available yet.";
      } else if (errorCode === 'PAYMENT_NOT_FOUND' || errorCode === 'RECEIPT_NOT_FOUND') {
        message = 'No receipt is available for this payment yet.';
      }

      setError(message);
    } finally {
      setDownloading(false);
    }
  }, [paymentId, downloading, receipt]);

  if (typeof document === 'undefined') return null;

  return createPortal(
    <div
      className={styles.modalOverlay}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      data-testid="receipt-modal-backdrop"
    >
      <div
        className={styles.modalDialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby="receipt-modal-title"
        ref={dialogRef}
      >
        <div className={styles.modalHeader}>
          <h2 id="receipt-modal-title" className={styles.modalTitle}>
            Payment Receipt
          </h2>
          <button
            type="button"
            className={styles.modalCloseBtn}
            onClick={onClose}
            aria-label="Close receipt dialog"
          >
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        {loading && (
          <div className={styles.modalLoading}>
            <p>Loading receipt...</p>
          </div>
        )}

        {error && (
          <div className={styles.modalError} role="alert">
            {error}
          </div>
        )}

        {!loading && receipt && (
          <div className={styles.detailsList}>
            <div className={styles.detailsItem}>
              <span className={styles.detailsLabel}>Receipt reference</span>
              <span className={styles.detailsValue}>{receipt.receiptReference || '—'}</span>
            </div>
            <div className={styles.detailsItem}>
              <span className={styles.detailsLabel}>Payment ID</span>
              <span className={styles.detailsValue}>{receipt.paymentId || '—'}</span>
            </div>
            <div className={styles.detailsItem}>
              <span className={styles.detailsLabel}>Booking reference</span>
              <span className={styles.detailsValue}>{receipt.bookingId || '—'}</span>
            </div>
            <div className={styles.detailsItem}>
              <span className={styles.detailsLabel}>Amount</span>
              <span className={styles.detailsValue}>
                {formatAmount(receipt.amount)} {receipt.currency || 'LKR'}
              </span>
            </div>
            <div className={styles.detailsItem}>
              <span className={styles.detailsLabel}>Paid date</span>
              <span className={styles.detailsValue}>{formatDate(receipt.paidAt)}</span>
            </div>
          </div>
        )}

        <div className={styles.modalFooterActions}>
          <button type="button" className={baseStyles.btnSecondary} onClick={onClose}>
            Close
          </button>
          {!loading && receipt && (
            <button
              type="button"
              className={baseStyles.btnPrimary}
              onClick={handleDownload}
              disabled={downloading}
            >
              {downloading ? 'Downloading...' : 'Download PDF'}
            </button>
          )}
        </div>
      </div>
    </div>,
    document.body
  );
}

/**
 * ReceiptModal component for viewing and downloading payment receipts.
 */
export function ReceiptModal({ isOpen, paymentId, onClose }) {
  if (!isOpen) return null;
  return <ReceiptModalContent key={paymentId} paymentId={paymentId} onClose={onClose} />;
}

export default ReceiptModal;
