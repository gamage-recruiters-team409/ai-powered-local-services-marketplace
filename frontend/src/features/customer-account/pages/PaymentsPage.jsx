import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { CustomerPage } from '../../../shared/layouts/customer/CustomerPage';
import { getMyPayments } from '../services/paymentsApi';
import { getPaymentStatusInfo } from '../config/paymentStatus';
import { getRefundStatusInfo } from '../config/refundStatus';
import { StatusBadge } from '../components/StatusBadge';
import { Pagination } from '../components/Pagination';
import { EmptyState } from '../components/EmptyState';
import styles from '../customerAccount.module.css';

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

function formatBookingId(bookingId) {
  if (!bookingId) return '—';
  if (bookingId.startsWith('#')) return bookingId;
  if (bookingId.length <= 8) return `#${bookingId.toUpperCase()}`;
  return `#BK-${bookingId.slice(-4).toUpperCase()}`;
}

const RECEIPT_ELIGIBLE_STATUSES = new Set([
  'CAPTURED',
  'RELEASED',
  'REFUND_PENDING',
  'PARTIALLY_REFUNDED',
  'REFUNDED',
]);

function isReceiptEligible(payment) {
  return (
    RECEIPT_ELIGIBLE_STATUSES.has(payment.status) &&
    typeof payment.paymentId === 'string' &&
    payment.paymentId.trim().length > 0 &&
    typeof payment.receiptReference === 'string' &&
    payment.receiptReference.trim().length > 0 &&
    Boolean(payment.paidAt) &&
    Number.isFinite(Date.parse(payment.paidAt)) &&
    Number.isFinite(Number(payment.amount)) &&
    Number(payment.amount) > 0 &&
    typeof payment.currency === 'string' &&
    payment.currency.trim().length > 0
  );
}

export function PaymentsPage() {
  const [page, setPage] = useState(0);
  const pageSize = 10;
  const [result, setResult] = useState({
    key: null,
    data: null,
    error: null,
  });

  const loading = result.key !== page;
  const payments = result.data?.content || [];
  const totalPages = result.data?.totalPages ?? 0;
  const totalElements = result.data?.totalElements ?? 0;
  const errorMessage = result.error ? (result.error.message || 'Failed to load payments') : '';

  const start = totalElements === 0 ? 0 : page * pageSize + 1;
  const end = Math.min(page * pageSize + payments.length, totalElements);

  useEffect(() => {
    let cancelled = false;
    getMyPayments(page, pageSize)
      .then((data) => {
        if (!cancelled) {
          setResult({ key: page, data, error: null });
        }
      })
      .catch((err) => {
        if (!cancelled) {
          setResult({ key: page, data: null, error: err });
        }
      });

    return () => {
      cancelled = true;
    };
  }, [page, pageSize]);

  const renderRefundStatus = (p) => {
    const { status, refundStatus, refundReference, refundedAmount, amount, currency } = p;
    const curr = currency || 'LKR';

    let refundInfo = getRefundStatusInfo(refundStatus);
    if (!refundInfo) {
      if (status === 'REFUND_PENDING') {
        refundInfo = { label: 'Processing', variant: 'info' };
      } else if (status === 'PARTIALLY_REFUNDED' || status === 'REFUNDED') {
        refundInfo = { label: 'Completed', variant: 'success' };
      }
    }

    if (!refundInfo && !refundReference && (!refundedAmount || refundedAmount <= 0)) {
      return <span>—</span>;
    }

    return (
      <div>
        {refundInfo && (
          <StatusBadge variant={refundInfo.variant}>{refundInfo.label}</StatusBadge>
        )}
        {refundReference && (
          <div style={{ fontSize: '12px', color: '#64748b', marginTop: '2px' }}>
            {refundReference}
          </div>
        )}
        {status === 'REFUND_PENDING' && refundedAmount > 0 && (
          <div style={{ fontSize: '12px', color: '#64748b', marginTop: '4px' }}>
            Refunded so far {formatAmount(refundedAmount)} {curr}
          </div>
        )}
        {status === 'PARTIALLY_REFUNDED' && (
          <div style={{ fontSize: '12px', color: '#64748b', marginTop: '4px' }}>
            Refunded {formatAmount(refundedAmount)} of {formatAmount(amount)} {curr}
          </div>
        )}
        {status === 'REFUNDED' && (
          <div style={{ fontSize: '12px', color: '#64748b', marginTop: '4px' }}>
            Refunded {formatAmount(refundedAmount)} {curr}
          </div>
        )}
        {status !== 'REFUND_PENDING' && status !== 'PARTIALLY_REFUNDED' && status !== 'REFUNDED' && refundedAmount > 0 && (
          <div style={{ fontSize: '12px', color: '#64748b', marginTop: '4px' }}>
            Refunded {formatAmount(refundedAmount)} {curr}
          </div>
        )}
        <div>
          {p.paymentId && (
            <Link
              to={`/customer/account/payments/${encodeURIComponent(p.paymentId)}/refunds`}
              data-testid="Link_ViewRefundDetails"
              style={{
                display: 'inline-block',
                color: '#0f766e',
                fontSize: '12px',
                fontWeight: 500,
                marginTop: '2px',
              }}
            >
              View refund details &gt;
            </Link>
          )}
        </div>
      </div>
    );
  };

  return (
    <CustomerPage title="Payments">
      <div className={styles.accountContainer}>
        <div>
          <p className={styles.pageHeaderSubtitle} style={{ marginTop: '-12px', marginBottom: '20px' }}>
            Your payments, refunds and receipts.
          </p>
        </div>

        {errorMessage && (
          <div className={styles.alertWarning} role="alert" style={{ background: '#fef2f2', borderColor: '#fecaca', color: '#dc2626' }}>
            {errorMessage}
          </div>
        )}

        {loading ? (
          <div className={styles.card} style={{ minHeight: '200px', display: 'flex', alignItems: 'center', justifyContent: 'center' }}>
            <p className={styles.inputHint}>Loading payments...</p>
          </div>
        ) : payments.length === 0 ? (
          <div className={styles.card}>
            <EmptyState
              icon={
                <svg width="32" height="32" viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth="1.8" strokeLinecap="round" strokeLinejoin="round">
                  <rect width="20" height="14" x="2" y="5" rx="2" />
                  <path d="M2 10h20" />
                </svg>
              }
              title="No payments yet"
              description="Your payments and refunds will appear here."
              actionLabel="Browse services"
              actionTo="/search"
            />
          </div>
        ) : (
          <div className={styles.card}>
            <div className={styles.tableWrapper}>
              <table className={styles.table}>
                <thead>
                  <tr>
                    <th>Booking</th>
                    <th>Date</th>
                    <th>Amount</th>
                    <th>Payment status</th>
                    <th>Refund status</th>
                    <th>Receipt</th>
                  </tr>
                </thead>
                <tbody>
                  {payments.map((p) => {
                    const statusInfo = getPaymentStatusInfo(p.status);
                    return (
                      <tr key={p.paymentId} className={styles.tableRow}>
                        <td style={{ fontWeight: 600 }}>{formatBookingId(p.bookingId)}</td>
                        <td style={{ color: '#475569' }}>{formatDate(p.paidAt || p.createdAt)}</td>
                        <td style={{ fontWeight: 600 }}>
                          {formatAmount(p.amount)} <span style={{ fontSize: '12px', color: '#64748b', fontWeight: 400 }}>{p.currency || 'LKR'}</span>
                        </td>
                        <td>
                          <StatusBadge variant={statusInfo.variant}>
                            {statusInfo.label}
                          </StatusBadge>
                        </td>
                        <td>{renderRefundStatus(p)}</td>
                        <td>
                          <div style={{ fontWeight: 500, color: p.receiptReference ? '#1e293b' : '#94a3b8' }}>
                            {p.receiptReference || '—'}
                          </div>
                          <div>
                            {isReceiptEligible(p) ? (
                              <Link
                                to={`/customer/account/payments/${encodeURIComponent(p.paymentId)}/receipt`}
                                data-testid="Link_ViewReceipt"
                                style={{
                                  display: 'inline-block',
                                  color: '#0f766e',
                                  fontSize: '13px',
                                  fontWeight: 500,
                                  marginTop: '2px',
                                }}
                              >
                                View receipt
                              </Link>
                            ) : (
                              <button
                                type="button"
                                disabled
                                data-testid="Link_ViewReceipt"
                                title="Receipt unavailable"
                                style={{
                                  background: 'none',
                                  border: 'none',
                                  padding: 0,
                                  color: '#94a3b8',
                                  fontSize: '13px',
                                  fontWeight: 500,
                                  cursor: 'not-allowed',
                                  marginTop: '2px',
                                }}
                              >
                                View receipt
                              </button>
                            )}
                          </div>
                        </td>
                      </tr>
                    );
                  })}
                </tbody>
              </table>
            </div>

            <Pagination
              currentPage={page}
              totalPages={totalPages}
              totalElements={totalElements}
              pageSize={pageSize}
              start={start}
              end={end}
              itemLabel="payments"
              onPageChange={(newPage) => setPage(newPage)}
            />
          </div>
        )}
      </div>
    </CustomerPage>
  );
}

export default PaymentsPage;
