import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { getRefunds } from '../services/paymentsApi';
import { getRefundStatusInfo } from '../config/refundStatus';
import { StatusBadge } from './StatusBadge';
import { Pagination } from './Pagination';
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

function RefundDetailsModalContent({ paymentId, onClose }) {
  const [page, setPage] = useState(0);
  const [retryCount, setRetryCount] = useState(0);
  const pageSize = 5;
  const [result, setResult] = useState({
    page: null,
    retryCount: 0,
    data: null,
    error: null,
  });
  const [lastKnownMeta, setLastKnownMeta] = useState({
    totalPages: 0,
    totalElements: 0,
  });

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

  // Load refunds per page
  useEffect(() => {
    if (!paymentId) return;

    let cancelled = false;
    const requestId = ++activeRequestIdRef.current;

    getRefunds(paymentId, { page, size: pageSize })
      .then((data) => {
        if (!cancelled && requestId === activeRequestIdRef.current) {
          setResult({ page, retryCount, data, error: null });
          setLastKnownMeta({
            totalPages: data?.totalPages ?? 0,
            totalElements: data?.totalElements ?? 0,
          });
        }
      })
      .catch((err) => {
        if (!cancelled && requestId === activeRequestIdRef.current) {
          const status = err.status || err.response?.status;
          const errorCode = err.code || err.response?.data?.code || err.response?.data?.error;
          if (errorCode === 'PAYMENT_NOT_FOUND' || errorCode === 'Payment not found' || status === 404) {
            setResult({
              page,
              retryCount,
              data: null,
              error: "We couldn't find refund details for this payment.",
            });
          } else {
            const serverMsg = err.response?.data?.message || err.message;
            setResult({
              page,
              retryCount,
              data: null,
              error: serverMsg || 'Failed to load refund details.',
            });
          }
        }
      });

    return () => {
      cancelled = true;
    };
  }, [paymentId, page, retryCount]);

  const loading = result.page !== page || result.retryCount !== retryCount;
  const refundData = result.data;
  const error = !loading ? result.error : null;

  const refunds = refundData?.content || [];
  const totalPages = refundData?.totalPages ?? lastKnownMeta.totalPages;
  const totalElements = refundData?.totalElements ?? lastKnownMeta.totalElements;
  const start = totalElements === 0 ? 0 : page * pageSize + 1;
  const end = refunds.length > 0
    ? Math.min(page * pageSize + refunds.length, totalElements)
    : Math.min((page + 1) * pageSize, totalElements);

  if (typeof document === 'undefined') return null;

  return createPortal(
    <div
      className={styles.modalOverlay}
      onClick={(e) => {
        if (e.target === e.currentTarget) onClose();
      }}
      data-testid="refund-modal-backdrop"
    >
      <div
        className={styles.modalDialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby="refund-modal-title"
        ref={dialogRef}
      >
        <div className={styles.modalHeader}>
          <h2 id="refund-modal-title" className={styles.modalTitle}>
            Refund Details
          </h2>
          <button
            type="button"
            className={styles.modalCloseBtn}
            onClick={onClose}
            aria-label="Close refund dialog"
          >
            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="2" strokeLinecap="round" strokeLinejoin="round">
              <line x1="18" y1="6" x2="6" y2="18" />
              <line x1="6" y1="6" x2="18" y2="18" />
            </svg>
          </button>
        </div>

        {loading && (
          <div className={styles.modalLoading}>
            <p>Loading refunds...</p>
          </div>
        )}

        {error && (
          <div className={styles.modalError} role="alert">
            <p style={{ margin: 0 }}>{error}</p>
            <button
              type="button"
              className={baseStyles.btnSecondary}
              onClick={() => setRetryCount((c) => c + 1)}
              style={{ marginTop: '10px' }}
            >
              Try again
            </button>
          </div>
        )}

        {!loading && !error && refunds.length === 0 && (
          <div className={styles.modalEmpty}>
            <p>No refunds for this payment.</p>
          </div>
        )}

        {!loading && !error && refunds.length > 0 && (
          <div>
            <table className={styles.refundsTable}>
              <thead>
                <tr>
                  <th>Amount</th>
                  <th>Status</th>
                  <th>Created date</th>
                  <th>Completed date</th>
                </tr>
              </thead>
              <tbody>
                {refunds.map((ref) => {
                  const statusInfo = getRefundStatusInfo(ref.status);
                  return (
                    <tr key={ref.refundId || ref.id}>
                      <td style={{ fontWeight: 600 }}>
                        {formatAmount(ref.amount)} <span style={{ fontSize: '11px', color: '#64748b', fontWeight: 400 }}>{ref.currency || 'LKR'}</span>
                      </td>
                      <td>
                        {statusInfo ? (
                          <StatusBadge variant={statusInfo.variant}>{statusInfo.label}</StatusBadge>
                        ) : (
                          <span>{ref.status || '—'}</span>
                        )}
                      </td>
                      <td style={{ color: '#475569' }}>{formatDate(ref.createdAt)}</td>
                      <td style={{ color: '#475569' }}>{formatDate(ref.completedAt)}</td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
        )}

        {totalPages > 1 && (
          <Pagination
            currentPage={page}
            totalPages={totalPages}
            totalElements={totalElements}
            pageSize={pageSize}
            start={start}
            end={end}
            itemLabel="refunds"
            disabled={loading}
            onPageChange={(newPage) => setPage(newPage)}
          />
        )}

        <div className={styles.modalFooterActions}>
          <button type="button" className={baseStyles.btnSecondary} onClick={onClose}>
            Close
          </button>
        </div>
      </div>
    </div>,
    document.body
  );
}

/**
 * RefundDetailsModal component for viewing refund transactions and status history.
 */
export function RefundDetailsModal({ isOpen, paymentId, onClose }) {
  if (!isOpen) return null;
  return <RefundDetailsModalContent key={paymentId} paymentId={paymentId} onClose={onClose} />;
}

export default RefundDetailsModal;
