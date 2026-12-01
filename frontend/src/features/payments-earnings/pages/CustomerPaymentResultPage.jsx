import { useEffect, useState } from "react";
import { Link } from "react-router-dom";

import { CustomerPage } from "../../../shared/layouts/customer";

import {
  getCheckoutBookingDetails,
  getCustomerPaymentDetails,
} from "../services/paymentsEarningsApi";

import styles from "./CustomerPaymentResultPage.module.css";

const HISTORY_PATH = "/customer/account/payments";

const CHECKOUT_CONTEXT_KEY = "wp07.customer.checkout";

const CAPTURED_STATES = new Set(["CAPTURED", "RELEASED"]);

const REFUND_STATES = new Set([
  "REFUND_PENDING",
  "PARTIALLY_REFUNDED",
  "REFUNDED",
]);

const RESULT_STATES = {
  SUCCESS: {
    title: "Payment Successful",
    badge: "PAYMENT VERIFIED",
    icon: "✓",
    description:
      "Your payment was verified successfully. Your booking is now confirmed.",
    notice:
      "You can access your payment information from your payment history.",
  },
  PENDING: {
    title: "Payment Pending Verification",
    badge: "VERIFICATION IN PROGRESS",
    icon: "◷",
    description:
      "We are checking your payment status. Please wait until verification is complete.",
    notice:
      "Please do not make another payment while verification is in progress.",
  },
  FAILED: {
    title: "Payment Failed",
    badge: "PAYMENT FAILED",
    icon: "×",
    description: "The payment could not be completed successfully.",
    notice: "Check your booking status before attempting another payment.",
  },
  ERROR: {
    title: "Unable to Verify Payment Status",
    badge: "VERIFICATION UNAVAILABLE",
    icon: "!",
    description:
      "We are temporarily unable to retrieve the latest payment or booking status.",
    notice:
      "Please do not make another payment while your transaction status is being checked.",
  },
  EXPIRED: {
    title: "Payment Verification Expired",
    badge: "EXPIRED",
    icon: "×",
    description:
      "Your booking has expired and is no longer available for payment.",
    notice:
      "A late payment will not automatically reactivate your booking. Late payments are subject to refund or reconciliation procedures.",
  },
  UPDATED: {
    title: "Payment Status Updated",
    badge: "STATUS VERIFIED",
    icon: "i",
    description:
      "Your latest payment and booking information is available below.",
    notice: "Review your payment history for the current transaction status.",
  },
};

function readCheckoutContext() {
  try {
    const raw = window.sessionStorage.getItem(CHECKOUT_CONTEXT_KEY);

    if (!raw) {
      return null;
    }

    const context = JSON.parse(raw);

    if (
      typeof context?.bookingId !== "string" ||
      !context.bookingId.trim() ||
      typeof context?.paymentId !== "string" ||
      !context.paymentId.trim()
    ) {
      return null;
    }

    return {
      bookingId: context.bookingId,
      paymentId: context.paymentId,
    };
  } catch {
    return null;
  }
}

function formatMoney(amount, currency) {
  if (
    amount == null ||
    typeof currency !== "string" ||
    !Number.isFinite(Number(amount))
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

function formatStatus(value) {
  return typeof value === "string"
    ? value.replaceAll("_", " ")
    : "Not available";
}

/**
 * Derives the result from backend payment and booking records.
 * A Stripe redirect is never treated as payment confirmation.
 */
function resolveResult(payment, booking) {
  if (booking.status === "EXPIRED") {
    return "EXPIRED";
  }

  if (REFUND_STATES.has(payment.status)) {
    return "UPDATED";
  }

  if (CAPTURED_STATES.has(payment.status)) {
    if (booking.status === "CONFIRMED") {
      return "SUCCESS";
    }

    if (booking.status === "AWAITING_PAYMENT") {
      return "PENDING";
    }

    return "UPDATED";
  }

  if (payment.status === "FAILED") {
    return "FAILED";
  }

  if (payment.status === "INITIATED" || payment.status === "AUTHORIZED") {
    return booking.status === "AWAITING_PAYMENT" ? "PENDING" : "UPDATED";
  }

  return "UPDATED";
}

/**
 * Displays the authoritative payment result after hosted checkout.
 * Session storage is used only for correlation, not authorization.
 */
export default function CustomerPaymentResultPage() {
  const [context] = useState(readCheckoutContext);

  const [payment, setPayment] = useState(null);
  const [booking, setBooking] = useState(null);

  const [result, setResult] = useState(context ? "PENDING" : "ERROR");

  const [loading, setLoading] = useState(Boolean(context));
  const [refreshKey, setRefreshKey] = useState(0);
  const [now, setNow] = useState(Date.now);

  useEffect(() => {
    const timer = window.setInterval(() => {
      setNow(Date.now());
    }, 1000);

    return () => window.clearInterval(timer);
  }, []);

  useEffect(() => {
    if (!context) {
      return undefined;
    }

    let active = true;
    let timer;

    async function verifyStatus() {
      try {
        const [paymentResponse, bookingResponse] = await Promise.all([
          getCustomerPaymentDetails(context.paymentId),
          getCheckoutBookingDetails(context.bookingId),
        ]);

        if (
          !paymentResponse ||
          !bookingResponse ||
          paymentResponse.paymentId !== context.paymentId ||
          paymentResponse.bookingId !== context.bookingId ||
          bookingResponse.id !== context.bookingId ||
          bookingResponse.viewerRole !== "CUSTOMER" ||
          typeof paymentResponse.status !== "string" ||
          typeof bookingResponse.status !== "string"
        ) {
          throw new Error("Invalid payment verification response.");
        }

        if (!active) {
          return;
        }

        const nextResult = resolveResult(paymentResponse, bookingResponse);

        setPayment(paymentResponse);
        setBooking(bookingResponse);
        setResult(nextResult);

        // Continue read-only verification while the result is pending.
        if (nextResult === "PENDING") {
          timer = window.setTimeout(verifyStatus, 5000);
        }
      } catch {
        if (active) {
          setPayment(null);
          setBooking(null);
          setResult("ERROR");
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    }

    verifyStatus();

    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [context, refreshKey]);

  function handleCheckStatus() {
    if (!context || loading) {
      return;
    }

    setLoading(true);
    setRefreshKey((value) => value + 1);
  }

  const deadline = booking?.paymentDueAt
    ? Date.parse(booking.paymentDueAt)
    : NaN;

  const canRetry =
    result === "FAILED" &&
    !loading &&
    booking?.status === "AWAITING_PAYMENT" &&
    !booking.seriesId &&
    Number.isFinite(deadline) &&
    now < deadline;

  const checkoutPath = context
    ? `/customer/payments/checkout/${encodeURIComponent(context.bookingId)}`
    : HISTORY_PATH;

  const state = RESULT_STATES[result];

  return (
    <CustomerPage
      title="Payment Result"
      breadcrumbs={[
        { label: "Home", to: "/" },
        { label: "Payments", to: HISTORY_PATH },
        { label: "Payment Result" },
      ]}
    >
      <div className={styles.container}>
        <section
          className={styles.card}
          aria-busy={loading}
          data-result={result.toLowerCase()}
        >
          <header className={styles.header}>
            <div className={styles.resultIcon} aria-hidden="true">
              {state.icon}
            </div>

            <h2>{state.title}</h2>

            <p>{state.description}</p>

            <div className={styles.badges}>
              <span className={styles.resultBadge}>{state.badge}</span>

              {result === "SUCCESS" && (
                <span className={styles.confirmedBadge}>BOOKING CONFIRMED</span>
              )}
            </div>
          </header>

          {loading && (
            <p className={styles.loading} role="status">
              Checking payment status...
            </p>
          )}

          {!context && (
            <div className={styles.notice} role="alert">
              Payment reference is unavailable in this browser session. Please
              review your payment history.
            </div>
          )}

          <dl className={styles.details}>
            <div>
              <dt>Booking ID</dt>
              <dd>{booking?.ref || booking?.id || "Not available"}</dd>
            </div>

            <div>
              <dt>Transaction reference</dt>
              <dd>{payment?.paymentId || "Not available"}</dd>
            </div>

            <div>
              <dt>Payment method</dt>
              <dd className={styles.muted}>Not available</dd>
            </div>

            <div>
              <dt>Payment date and time</dt>
              <dd>{formatDate(payment?.paidAt)}</dd>
            </div>

            <div>
              <dt>Payment amount</dt>
              <dd>{formatMoney(payment?.amount, payment?.currency)}</dd>
            </div>

            <div>
              <dt>Payment status</dt>
              <dd>{formatStatus(payment?.status)}</dd>
            </div>

            <div>
              <dt>Booking status</dt>
              <dd>
                <span className={styles.bookingBadge}>
                  {formatStatus(booking?.status)}
                </span>
              </dd>
            </div>
          </dl>

          <div
            className={styles.notice}
            role={result === "ERROR" ? "alert" : "status"}
          >
            <span aria-hidden="true">ⓘ</span>
            <p>{state.notice}</p>
          </div>

          {canRetry && (
            <p className={styles.retryDeadline}>
              Retry is available until {formatDate(booking.paymentDueAt)}.
            </p>
          )}

          <div className={styles.actions}>
            {canRetry ? (
              <Link className={styles.primaryButton} to={checkoutPath}>
                Retry Payment
              </Link>
            ) : context && (result === "PENDING" || result === "ERROR") ? (
              <button
                type="button"
                className={styles.primaryButton}
                disabled={loading}
                onClick={handleCheckStatus}
              >
                {loading
                  ? "Checking Status..."
                  : result === "ERROR"
                    ? "Check Status Again"
                    : "Check Status"}
              </button>
            ) : (
              <Link className={styles.primaryButton} to={HISTORY_PATH}>
                View Payment History
              </Link>
            )}

            {(canRetry ||
              (context && (result === "PENDING" || result === "ERROR"))) && (
              <Link className={styles.secondaryButton} to={HISTORY_PATH}>
                Back to Payments
              </Link>
            )}
          </div>
        </section>
      </div>
    </CustomerPage>
  );
}
