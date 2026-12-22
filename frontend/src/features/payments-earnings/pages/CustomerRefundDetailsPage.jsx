import { useEffect, useState } from "react";
import { Link, useParams } from "react-router-dom";

import { CustomerPage } from "../../../shared/layouts/customer";

import {
  getCustomerPaymentDetails,
  getCustomerPaymentRefunds,
} from "../services/paymentsEarningsApi";

import styles from "./CustomerPaymentDocuments.module.css";

const HISTORY_PATH = "/customer/account/payments";
const PAGE_SIZE = 10;

const REFUND_STATES = {
  PROCESSING: {
    label: "Processing",
    description:
      "Your refund is currently being processed. Please wait for the next status update.",
  },
  UNDER_REVIEW: {
    label: "Under Review",
    description:
      "Your refund requires further verification before its final outcome can be confirmed.",
  },
  COMPLETED: {
    label: "Completed",
    description:
      "Your refund has been successfully completed according to our payment records.",
  },
  FAILED: {
    label: "Failed",
    description:
      "Your refund could not be completed successfully. Please contact support for assistance.",
  },
};

function formatMoney(amount, currency) {
  if (
    amount == null ||
    amount === "" ||
    !Number.isFinite(Number(amount)) ||
    typeof currency !== "string"
  ) {
    return "Not available";
  }

  try {
    return new Intl.NumberFormat("en-LK", {
      style: "currency",
      currency,
      minimumFractionDigits: 2,
    }).format(Number(amount));
  } catch {
    return "Not available";
  }
}

function formatDate(value) {
  if (!value || !Number.isFinite(Date.parse(value))) {
    return "Not available";
  }

  return new Intl.DateTimeFormat("en-LK", {
    dateStyle: "medium",
    timeStyle: "short",
    timeZone: "Asia/Colombo",
  }).format(new Date(value));
}

function Detail({ label, value }) {
  return (
    <div className={styles.detail}>
      <dt>{label}</dt>
      <dd>{value ?? "Not available"}</dd>
    </div>
  );
}

/**
 * Displays only lifecycle milestones supported by
 * persisted customer-visible refund information.
 */
function RefundTimeline({ refund }) {
  const state = REFUND_STATES[refund.status];

  const finalState =
    refund.status === "COMPLETED" || refund.status === "FAILED";

  return (
    <section className={styles.section}>
      <h3>Refund Status Timeline</h3>

      <ol className={styles.timeline}>
        <li className={styles.timelineItem} data-state="completed">
          <span className={styles.timelineMarker} aria-hidden="true">
            ✓
          </span>

          <div>
            <strong>Refund Recorded</strong>
            <p>Refund operation registered in the system.</p>
            <small>{formatDate(refund.createdAt)}</small>
          </div>
        </li>

        <li
          className={styles.timelineItem}
          data-state={
            refund.status === "FAILED"
              ? "failed"
              : refund.status === "COMPLETED"
                ? "completed"
                : "current"
          }
        >
          <span className={styles.timelineMarker} aria-hidden="true">
            {refund.status === "FAILED"
              ? "×"
              : refund.status === "COMPLETED"
                ? "✓"
                : "◷"}
          </span>

          <div>
            <strong>{state?.label || "Status Unavailable"}</strong>

            <p>
              {state?.description || "The latest refund status is unavailable."}
            </p>

            <small>
              {formatDate(
                refund.status === "COMPLETED"
                  ? refund.completedAt
                  : refund.updatedAt,
              )}
            </small>
          </div>
        </li>

        {!finalState && (
          <li className={styles.timelineItem} data-state="pending">
            <span className={styles.timelineMarker} aria-hidden="true">
              ○
            </span>

            <div>
              <strong>Final Refund Outcome</strong>
              <p>Awaiting confirmation.</p>
            </div>
          </li>
        )}
      </ol>
    </section>
  );
}

function RefundCard({ refund, payment }) {
  const state = REFUND_STATES[refund.status];

  return (
    <section className={styles.card}>
      <header className={styles.cardHeader}>
        <div>
          <h2>Refund Summary</h2>
          <p>Track your refund and its current status.</p>
        </div>

        <span
          className={styles.statusBadge}
          data-status={refund.status.toLowerCase()}
        >
          {state?.label || "Status Unavailable"}
        </span>
      </header>

      <section className={styles.section}>
        <dl className={styles.detailGrid}>
          <Detail label="Refund reference" value={refund.refundId} />

          <Detail
            label="Original transaction reference"
            value={payment.paymentId}
          />

          <Detail label="Booking ID" value={refund.bookingId} />

          <Detail
            label="Refund recorded date"
            value={formatDate(refund.createdAt)}
          />

          <Detail
            label="Original payment amount"
            value={formatMoney(payment.amount, payment.currency)}
          />

          <Detail label="Refund reason" value="Not available" />

          <Detail label="Last updated" value={formatDate(refund.updatedAt)} />

          {refund.status === "COMPLETED" && (
            <Detail
              label="Refund completed date"
              value={formatDate(refund.completedAt)}
            />
          )}
        </dl>

        <div className={styles.amountHighlight}>
          <span>
            {refund.status === "COMPLETED"
              ? "Completed Refund Amount"
              : "Refund Operation Amount"}
          </span>

          <strong>{formatMoney(refund.amount, refund.currency)}</strong>
        </div>
      </section>

      <RefundTimeline refund={refund} />

      <div
        className={
          refund.status === "FAILED" ? styles.errorNotice : styles.notice
        }
      >
        {state?.description ||
          "Please check again for the latest refund status."}
      </div>
    </section>
  );
}

function RefundContent({ paymentId }) {
  const [payment, setPayment] = useState(null);
  const [refundPage, setRefundPage] = useState(null);
  const [lastKnownTotalPages, setLastKnownTotalPages] = useState(0);

  const [page, setPage] = useState(0);
  const [refreshKey, setRefreshKey] = useState(0);

  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");

  useEffect(() => {
    let active = true;

    async function loadRefunds() {
      try {
        const [paymentResponse, refundResponse] = await Promise.all([
          getCustomerPaymentDetails(paymentId),
          getCustomerPaymentRefunds(paymentId, page, PAGE_SIZE),
        ]);

        if (
          !paymentResponse ||
          paymentResponse.paymentId !== paymentId ||
          !paymentResponse.bookingId ||
          !Array.isArray(refundResponse?.content) ||
          refundResponse.page !== page ||
          !Number.isInteger(refundResponse.totalPages) ||
          refundResponse.totalPages < 0
        ) {
          throw new Error("Invalid refund history response.");
        }

        const invalidRefund = refundResponse.content.some(
          (refund) =>
            !refund?.refundId ||
            refund.paymentId !== paymentId ||
            refund.bookingId !== paymentResponse.bookingId ||
            refund.currency !== paymentResponse.currency ||
            typeof refund.status !== "string",
        );

        if (invalidRefund) {
          throw new Error("Invalid refund operation.");
        }

        if (active) {
          setPayment(paymentResponse);
          setRefundPage(refundResponse);
          setLastKnownTotalPages(refundResponse.totalPages);
          setError("");
        }
      } catch (error) {
        if (active) {
          setPayment(null);
          setRefundPage(null);
          setError(
            error?.status === 404 && error?.code === "PAYMENT_NOT_FOUND"
              ? "Payment not found."
              : "We could not retrieve your refund information. Please try again.",
          );
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    }

    loadRefunds();

    return () => {
      active = false;
    };
  }, [paymentId, page, refreshKey]);

  function refresh() {
    setLoading(true);
    setError("");
    setRefreshKey((value) => value + 1);
  }

  function changePage(nextPage) {
    if (loading || nextPage < 0 || nextPage >= lastKnownTotalPages) {
      return;
    }

    setLoading(true);
    setError("");
    setPage(nextPage);
  }

  function renderPagination() {
    return (
      <>
      {lastKnownTotalPages > 1 && (
        <nav
          className={styles.pagination}
          aria-label="Refund history pagination"
        >
          <button
            type="button"
            className={styles.secondaryButton}
            disabled={loading || page === 0}
            onClick={() => changePage(page - 1)}
          >
            Previous
          </button>

          <span>
            Page {page + 1} of {lastKnownTotalPages}
          </span>

          <button
            type="button"
            className={styles.secondaryButton}
            disabled={loading || page + 1 >= lastKnownTotalPages}
            onClick={() => changePage(page + 1)}
          >
            Next
          </button>
        </nav>
      )}
      </>
    );
  }

  if (loading) {
    return (
      <section className={styles.card} aria-busy="true">
        <div className={styles.loading} role="status">
          Loading refund details...
        </div>
        {renderPagination()}
      </section>
    );
  }

  if (error || !payment || !refundPage) {
    return (
      <section className={styles.card}>
        <div className={styles.errorState} role="alert">
          <h2>Unable to Load Refund Details</h2>
          {renderPagination()}

          <p>
            {error || "We could not retrieve your refund information. Please try again."}
          </p>

          <div className={styles.actions}>
            <button
              type="button"
              className={styles.primaryButton}
              onClick={refresh}
            >
              Try Again
            </button>

            <Link className={styles.secondaryButton} to={HISTORY_PATH}>
              Back to Payments
            </Link>
          </div>
        </div>
      </section>
    );
  }

  return (
    <div className={styles.container}>
      {refundPage.content.length === 0 ? (
        <section className={styles.card}>
          <div className={styles.errorState}>
            <h2>No Refund Records</h2>
            <p>
              No refund operations were returned for this payment on the current
              page.
            </p>
          </div>
        </section>
      ) : (
        refundPage.content.map((refund) => (
          <RefundCard key={refund.refundId} refund={refund} payment={payment} />
        ))
      )}

      {renderPagination()}

      <div className={styles.actions}>
        <button
          type="button"
          className={styles.primaryButton}
          onClick={refresh}
        >
          Refresh Status
        </button>

        <Link className={styles.secondaryButton} to={HISTORY_PATH}>
          Back to Payments
        </Link>
      </div>
    </div>
  );
}

export default function CustomerRefundDetailsPage() {
  const { paymentId } = useParams();

  return (
    <CustomerPage
      title="Refund Details"
      breadcrumbs={[
        { label: "Home", to: "/" },
        { label: "Payments", to: HISTORY_PATH },
        { label: "Refund Details" },
      ]}
    >
      <RefundContent key={paymentId} paymentId={paymentId} />
    </CustomerPage>
  );
}
