import { useEffect, useRef, useState } from "react";
import { Link, useParams } from "react-router-dom";

import { CustomerPage } from "../../../shared/layouts/customer";

import {
  getCheckoutBookingDetails,
  startCustomerCheckout,
  getRecurringPaymentQuote,
  startRecurringCheckout,
  getCustomerPaymentDetails,
} from "../services/paymentsEarningsApi";

import styles from "./CustomerCheckoutPage.module.css";

const PAYMENT_HISTORY_PATH = "/customer/account/payments";

const VERIFIED_PAYMENT_STATES = new Set([
  "CAPTURED",
  "RELEASED",
  "REFUND_PENDING",
  "PARTIALLY_REFUNDED",
  "REFUNDED",
]);

function formatMoney(amount, currency) {
  if (amount == null || !currency || !Number.isFinite(Number(amount))) {
    return "Unavailable";
  }

  return new Intl.NumberFormat("en-LK", {
    style: "currency",
    currency,
    minimumFractionDigits: 2,
  }).format(Number(amount));
}

function formatDate(value) {
  if (!value || !Number.isFinite(Date.parse(value))) {
    return "Unavailable";
  }

  return new Intl.DateTimeFormat("en-LK", {
    dateStyle: "medium",
    timeStyle: "short",
    timeZone: "Asia/Colombo",
  }).format(new Date(value));
}

function formatCountdown(seconds) {
  const hours = Math.floor(seconds / 3600);
  const minutes = Math.floor((seconds % 3600) / 60);
  const remainingSeconds = seconds % 60;

  return [hours, minutes, remainingSeconds]
    .map((value) => String(value).padStart(2, "0"))
    .join(":");
}

function getErrorMessage(error, fallback) {
  const message = error?.response?.data?.message;

  return typeof message === "string" && message.trim() ? message : fallback;
}

/**
 * Customer checkout using authoritative booking pricing and
 * server-controlled Stripe Checkout sessions.
 */
export default function CustomerCheckoutPage() {
  const { bookingId } = useParams();

  // Reset checkout state when navigating between bookings.
  return <CheckoutContent key={bookingId} bookingId={bookingId} />;
}

function CheckoutContent({ bookingId }) {
  const [booking, setBooking] = useState(null);
  const [seriesQuote, setSeriesQuote] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [checkoutError, setCheckoutError] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [verificationPaymentId, setVerificationPaymentId] = useState(null);
  const [verifiedPayment, setVerifiedPayment] = useState(null);
  const [verificationError, setVerificationError] = useState("");
  const [reloadKey, setReloadKey] = useState(0);
  const [now, setNow] = useState(Date.now);

  const submissionLock = useRef(false);
  const mounted = useRef(false);

  useEffect(() => {
    mounted.current = true;

    return () => {
      mounted.current = false;
    };
  }, []);

  useEffect(() => {
    let active = true;

    async function loadBooking() {
      setLoading(true);
      setLoadError("");
      setSeriesQuote(null);

      try {
        const response = await getCheckoutBookingDetails(bookingId);

        if (
          !response ||
          response.id !== bookingId ||
          response.viewerRole !== "CUSTOMER"
        ) {
          throw new Error("Invalid booking response.");
        }

        if (active) {
          setBooking(response);
        }
        if (response.seriesId && response.status === "AWAITING_PAYMENT") {
          const quote = await getRecurringPaymentQuote(response.seriesId);
          if (
            !quote ||
            quote.seriesId !== response.seriesId ||
            quote.currency !== "LKR" ||
            !Number.isFinite(Number(quote.totalAmount)) ||
            Number(quote.totalAmount) <= 0 ||
            !Number.isFinite(Date.parse(quote.paymentDueAt)) ||
            !Array.isArray(quote.visits) ||
            !quote.visits.length ||
            new Set(quote.visits.map(v => v.bookingId)).size !== quote.visits.length ||
            Math.round(Number(quote.totalAmount) * 100) !==
              quote.visits.reduce((sum, v) => sum + Math.round(Number(v.amount) * 100), 0) ||
            !quote.visits.some(visit => visit.bookingId === bookingId) ||
            quote.visits.some(visit => !visit.bookingId ||
              !Number.isFinite(Number(visit.amount)) || Number(visit.amount) <= 0)
          ) {
            throw new Error("Invalid recurring payment quote.");
          }
          if (active) setSeriesQuote(quote);
        }
      } catch (error) {
        if (active) {
          setBooking(null);
          setLoadError(
            getErrorMessage(
              error,
              "Unable to load booking details. Please try again.",
            ),
          );
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    }

    loadBooking();

    return () => {
      active = false;
    };
  }, [bookingId, reloadKey]);

  useEffect(() => {
    const timer = window.setInterval(() => {
      setNow(Date.now());
    }, 1000);

    return () => window.clearInterval(timer);
  }, []);

  /**
   * Polls the authorized payment endpoint without treating
   * a completed Stripe session as proof of payment capture.
   */
  useEffect(() => {
    if (!verificationPaymentId) {
      return undefined;
    }

    let active = true;
    let timer;

    async function verifyPayment() {
      try {
        const payment = await getCustomerPaymentDetails(verificationPaymentId);

        if (
          !payment ||
          payment.paymentId !== verificationPaymentId ||
          payment.bookingId !== bookingId
        ) {
          throw new Error("Invalid payment response.");
        }

        if (!active) {
          return;
        }

        setVerificationError("");

        if (
          VERIFIED_PAYMENT_STATES.has(payment.status) ||
          payment.status === "FAILED"
        ) {
          setVerifiedPayment(payment);
          return;
        }
      } catch {
        if (!active) {
          return;
        }

        setVerificationError(
          "Payment verification is temporarily unavailable. " +
            "Please do not submit another payment.",
        );
      }

      if (active) {
        timer = window.setTimeout(verifyPayment, 5000);
      }
    }

    verifyPayment();

    return () => {
      active = false;
      window.clearTimeout(timer);
    };
  }, [verificationPaymentId, bookingId]);

  const paymentDueAt = booking?.seriesId
    ? seriesQuote?.paymentDueAt
    : booking?.paymentDueAt;
  const deadline = Date.parse(paymentDueAt);

  const validDeadline = Number.isFinite(deadline);

  const remainingSeconds = validDeadline
    ? Math.max(0, Math.ceil((deadline - now) / 1000))
    : 0;

  const awaitingPayment = booking?.status === "AWAITING_PAYMENT";

  const expired = awaitingPayment && validDeadline && remainingSeconds === 0;

  const recurringBooking = Boolean(booking?.seriesId);

  const processing = Boolean(verificationPaymentId && !verifiedPayment);

  const validPrice =
    booking?.price?.totalPrice != null &&
    Number.isFinite(Number(booking.price.totalPrice)) &&
    Number(booking.price.totalPrice) > 0 &&
    booking.price.currency === "LKR";

  const canCheckout =
    awaitingPayment &&
    validDeadline &&
    !expired &&
    validPrice &&
    (!recurringBooking || Boolean(seriesQuote)) &&
    !submitting &&
    !processing &&
    !verifiedPayment;

  async function handleCheckout() {
    if (!canCheckout || submissionLock.current || Date.now() >= deadline) {
      return;
    }

    submissionLock.current = true;
    setSubmitting(true);
    setCheckoutError("");

    try {
      const result = recurringBooking
        ? await startRecurringCheckout(booking.seriesId)
        : await startCustomerCheckout(bookingId);

      if (!mounted.current) {
        return;
      }

      if (!result?.paymentId) {
        throw new Error("Invalid Checkout response.");
      }

      if (recurringBooking && result.state === "PAYMENT_VERIFICATION_PENDING") {
        window.sessionStorage.setItem("wp07.customer.checkout", JSON.stringify({
          bookingId,
          paymentId: result.paymentId,
          seriesId: booking.seriesId,
        }));
        window.location.assign("/customer/account/payments/result");
        return;
      }

      if (result.state === "PAYMENT_VERIFICATION_PENDING") {
        setVerificationPaymentId(result.paymentId);
        return;
      }

      if (result.state !== "CHECKOUT_READY" || !result.checkoutUrl) {
        throw new Error("Checkout URL is unavailable.");
      }

      const checkoutUrl = new URL(result.checkoutUrl);

      // Accept only the supported hosted Stripe Checkout origin.
      if (
        checkoutUrl.origin !== "https://checkout.stripe.com" ||
        checkoutUrl.username ||
        checkoutUrl.password
      ) {
        throw new Error("Invalid secure Checkout destination.");
      }

      window.sessionStorage.setItem(
        "wp07.customer.checkout",
        JSON.stringify({
          bookingId,
          paymentId: result.paymentId,
          ...(recurringBooking ? { seriesId: booking.seriesId } : {}),
        }),
      );

      window.location.assign(checkoutUrl.href);
    } catch (error) {
      if (mounted.current) {
        setCheckoutError(
          getErrorMessage(
            error,
            "Unable to open secure payment. Please try again.",
          ),
        );
      }
    } finally {
      submissionLock.current = false;

      if (mounted.current) {
        setSubmitting(false);
      }
    }
  }

  return (
    <CustomerPage
      title="Checkout"
      breadcrumbs={[
        { label: "Home", to: "/" },
        { label: "Payments", to: PAYMENT_HISTORY_PATH },
        { label: "Checkout" },
      ]}
    >
      {loading && (
        <div className={styles.notice} role="status">
          Loading booking details...
        </div>
      )}

      {!loading && loadError && (
        <div className={styles.errorNotice} role="alert">
          <p>{loadError}</p>

          <button
            type="button"
            className={styles.secondaryButton}
            onClick={() => setReloadKey((value) => value + 1)}
          >
            Try Again
          </button>
        </div>
      )}

      {!loading && booking && (
        <div className={styles.checkout}>
          <p className={styles.subtitle}>
            Review your booking details and complete your secure payment.
          </p>

          {processing && (
            <div className={styles.infoNotice} role="status">
              <strong>Processing Payment</strong>

              <p>
                We are verifying your payment. Please do not make another
                payment while verification is in progress.
              </p>

              {verificationError && <p>{verificationError}</p>}
            </div>
          )}

          {verifiedPayment && (
            <div
              className={
                verifiedPayment.status === "FAILED"
                  ? styles.errorNotice
                  : styles.infoNotice
              }
              role="status"
            >
              <strong>
                {verifiedPayment.status === "FAILED"
                  ? "Payment Failed"
                  : "Payment Status Verified"}
              </strong>

              <p>
                Current payment status:{" "}
                {verifiedPayment.status.replaceAll("_", " ")}.
              </p>

              <Link to={PAYMENT_HISTORY_PATH}>View Payment History</Link>
            </div>
          )}

          {expired && !processing && !verifiedPayment && (
            <div className={styles.errorNotice} role="alert">
              <strong>Payment Deadline Expired</strong>

              <p>
                The payment initiation window has ended. New payment submissions
                are unavailable.
              </p>
            </div>
          )}

          {checkoutError && !processing && !verifiedPayment && (
            <div className={styles.errorNotice} role="alert">
              <strong>Unable to Start Payment</strong>
              <p>{checkoutError}</p>
            </div>
          )}

          {recurringBooking && (
            <div className={styles.infoNotice}>
              This booking belongs to a recurring series. All payable visits are included in one secure payment.
            </div>
          )}

          {!awaitingPayment && !verifiedPayment && (
            <div className={styles.infoNotice}>
              This booking is not currently awaiting payment.
            </div>
          )}

          {awaitingPayment && (!validDeadline || !validPrice) && (
            <div className={styles.errorNotice} role="alert">
              Required payment information is unavailable. Checkout cannot
              proceed.
            </div>
          )}

          <div className={styles.columns}>
            <div className={styles.leftColumn}>
              <section className={styles.card}>
                <h2>Booking Details</h2>

                <div className={styles.serviceHeading}>
                  <h3>{booking.serviceTitle || "Service booking"}</h3>

                  <span className={styles.statusBadge}>
                    {booking.status.replaceAll("_", " ")}
                  </span>
                </div>

                <dl className={styles.details}>
                  <div>
                    <dt>Booking ID</dt>
                    <dd>{booking.ref || booking.id}</dd>
                  </div>

                  <div>
                    <dt>Provider ID</dt>
                    <dd>{booking.providerId || "Unavailable"}</dd>
                  </div>

                  <div>
                    <dt>Scheduled Date & Time</dt>
                    <dd>{formatDate(booking.slotStart)}</dd>
                  </div>

                  <div>
                    <dt>Original Booking Price</dt>
                    <dd>
                      {formatMoney(
                        booking.price?.totalPrice,
                        booking.price?.currency,
                      )}
                    </dd>
                  </div>
                </dl>
              </section>

              {awaitingPayment && validDeadline && (
                <section className={`${styles.card} ${styles.deadlineCard}`}>
                  <h2>Payment Deadline</h2>

                  <p>Complete payment before the booking payment deadline.</p>

                  <div
                    className={styles.countdown}
                    aria-label="Remaining payment time"
                  >
                    {formatCountdown(remainingSeconds)}
                  </div>

                  <p>Deadline: {formatDate(paymentDueAt)}</p>
                </section>
              )}
            </div>

            <section className={`${styles.card} ${styles.summaryCard}`}>
              <h2>Payment Summary</h2>
              {recurringBooking ? (
                <>
                  {seriesQuote?.visits.map((visit, index) => (
                    <div key={visit.bookingId} className={styles.summaryRow}>
                      <span>Visit {index + 1} - {visit.bookingId}</span>
                      <strong>{formatMoney(visit.amount, seriesQuote.currency)}</strong>
                    </div>
                  ))}
                  <div className={styles.totalRow}>
                    <span>Total Series Amount</span>
                    <strong>{formatMoney(seriesQuote?.totalAmount, seriesQuote?.currency)}</strong>
                  </div>
                </>
              ) : (
                <>


              <div className={styles.summaryRow}>
                <span>Service Price</span>

                <strong>
                  {formatMoney(
                    booking.price?.basePrice,
                    booking.price?.currency,
                  )}
                </strong>
              </div>

              {booking.price?.addOns?.map((addOn) => (
                <div key={addOn.addOnId} className={styles.summaryRow}>
                  <span>{addOn.title}</span>

                  <span>
                    {formatMoney(addOn.extraPrice, booking.price.currency)}
                  </span>
                </div>
              ))}

              <div className={styles.totalRow}>
                <span>Total Amount</span>

                <strong>
                  {formatMoney(
                    booking.price?.totalPrice,
                    booking.price?.currency,
                  )}
                </strong>
              </div>


                </>
              )}

              <div className={styles.secureNotice}>
                Secure payment through Stripe. Your card details are entered on
                the hosted payment page.
              </div>

              <button
                type="button"
                className={styles.primaryButton}
                disabled={!canCheckout}
                onClick={handleCheckout}
              >
                {submitting
                  ? "Opening Secure Payment..."
                  : processing
                    ? "Verifying Payment..."
                    : expired
                      ? "Payment Deadline Expired"
                      : checkoutError
                        ? "Retry Secure Payment"
                        : "Proceed to Secure Payment"}
              </button>

              <Link className={styles.backLink} to={PAYMENT_HISTORY_PATH}>
                Back to Payments
              </Link>
            </section>
          </div>
        </div>
      )}
    </CustomerPage>
  );
}
