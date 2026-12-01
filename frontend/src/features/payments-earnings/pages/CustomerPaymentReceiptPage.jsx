import { useEffect, useRef, useState } from "react";
import { Link, useParams } from "react-router-dom";

import { CustomerPage } from "../../../shared/layouts/customer";

import {
  getCustomerPaymentReceiptDetails,
  downloadCustomerPaymentReceipt,
} from "../services/paymentsEarningsApi";

import styles from "./CustomerPaymentDocuments.module.css";

const HISTORY_PATH = "/customer/account/payments";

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

function ReceiptContent({ paymentId }) {
  const [details, setDetails] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [refreshKey, setRefreshKey] = useState(0);

  const [downloading, setDownloading] = useState(false);
  const [downloadError, setDownloadError] = useState("");

  const downloadLock = useRef(false);

  useEffect(() => {
    let active = true;

    async function loadReceipt() {
      try {
        const response = await getCustomerPaymentReceiptDetails(paymentId);

        if (
          !response?.receipt ||
          response.receipt.paymentId !== paymentId ||
          !response.receipt.receiptReference ||
          !response.receipt.bookingId ||
          !Array.isArray(response.items)
        ) {
          throw new Error("Invalid receipt response.");
        }

        if (active) {
          setDetails(response);
          setError("");
        }
      } catch (error) {
        if (active) {
          setDetails(null);
          setError(
            error?.status === 404 &&
              ["RECEIPT_NOT_FOUND", "PAYMENT_NOT_FOUND"].includes(error?.code)
              ? "No receipt is available for this payment yet."
              : "We could not retrieve your verified payment receipt. Please try again.",
          );
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    }

    loadReceipt();

    return () => {
      active = false;
    };
  }, [paymentId, refreshKey]);

  function retry() {
    setLoading(true);
    setError("");
    setRefreshKey((value) => value + 1);
  }

  async function handleDownload() {
    if (!details || downloadLock.current) {
      return;
    }

    downloadLock.current = true;
    setDownloading(true);
    setDownloadError("");

    let objectUrl;
    let anchor;

    try {
      const pdf = await downloadCustomerPaymentReceipt(paymentId);

      if (
        !(pdf instanceof Blob) ||
        pdf.size === 0 ||
        pdf.type.toLowerCase() !== "application/pdf"
      ) {
        throw new Error("Invalid PDF receipt response.");
      }

      objectUrl = window.URL.createObjectURL(pdf);

      anchor = document.createElement("a");
      anchor.href = objectUrl;
      anchor.download = "payment-receipt.pdf";

      document.body.appendChild(anchor);
      anchor.click();
    } catch (error) {
      if (error?.status === 409 && error?.code === "PRICE_SNAPSHOT_MISSING") {
        setDownloadError("The PDF for this receipt isn't available yet.");
      } else if (
        error?.status === 404 &&
        ["RECEIPT_NOT_FOUND", "PAYMENT_NOT_FOUND"].includes(error?.code)
      ) {
        setDownloadError("No receipt is available for this payment yet.");
      } else {
        setDownloadError("Unable to download the PDF receipt. Please try again.");
      }
    } finally {
      anchor?.remove();

      if (objectUrl) {
        window.setTimeout(() => {
          window.URL.revokeObjectURL(objectUrl);
        }, 1000);
      }

      downloadLock.current = false;
      setDownloading(false);
    }
  }

  if (loading) {
    return (
      <section className={styles.card} aria-busy="true">
        <div className={styles.loading} role="status">
          Loading payment receipt...
        </div>
      </section>
    );
  }

  if (error || !details) {
    return (
      <section className={styles.card}>
        <div className={styles.errorState} role="alert">
          <h2>Unable to Load Receipt</h2>

          <p>
            {error || "We could not retrieve your verified payment receipt. Please try again."}
          </p>

          <div className={styles.actions}>
            <button
              type="button"
              className={styles.primaryButton}
              onClick={retry}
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

  const { receipt } = details;

  return (
    <div className={styles.container}>
      <section className={styles.card}>
        <header className={styles.cardHeader}>
          <div>
            <h2>Payment Receipt / Invoice</h2>
            <p>Official receipt for your verified payment.</p>
          </div>

          <span className={styles.statusBadge} data-status="completed">
            PAYMENT VERIFIED
          </span>
        </header>

        <section className={styles.section}>
          <h3>Receipt Summary</h3>

          <dl className={styles.detailGrid}>
            <Detail
              label="Receipt reference"
              value={receipt.receiptReference}
            />

            <Detail
              label="Payment date and time"
              value={formatDate(receipt.paidAt)}
            />

            <Detail label="Transaction reference" value={receipt.paymentId} />

            <Detail label="Payment status" value="Verified capture" />
          </dl>
        </section>

        <section className={styles.section}>
          <h3>Booking and Payment Details</h3>

          <dl className={styles.detailGrid}>
            <Detail
              label="Booking ID"
              value={details.bookingReference || receipt.bookingId}
            />

            <Detail label="Service name" value={details.serviceTitle} />

            <Detail label="Service category" value={details.serviceCategory} />

            <Detail label="Customer name" value={details.customerName} />

            <Detail label="Payment method" value={details.paymentMethod} />

            <Detail label="Currency" value={receipt.currency} />
          </dl>
        </section>

        <section className={styles.section}>
          <h3>Provider Details</h3>

          <dl className={styles.detailGrid}>
            <Detail label="Provider name" value={details.providerName} />

            <Detail label="Provider ID" value={details.providerId} />
          </dl>
        </section>

        <section className={styles.section}>
          <h3>Itemized Payment Breakdown</h3>

          <div className={styles.tableWrapper}>
            <table className={styles.breakdownTable}>
              <thead>
                <tr>
                  <th>Description</th>
                  <th>Amount</th>
                </tr>
              </thead>

              <tbody>
                {details.items.map((item, index) => (
                  <tr key={`${item.description}-${index}`}>
                    <td>{item.description}</td>
                    <td>{formatMoney(item.amount, receipt.currency)}</td>
                  </tr>
                ))}
              </tbody>

              <tfoot>
                <tr>
                  <th>Total Paid</th>
                  <td>{formatMoney(receipt.amount, receipt.currency)}</td>
                </tr>
              </tfoot>
            </table>
          </div>
        </section>

        <div className={styles.notice}>
          This receipt records the original verified payment. Any subsequent
          refunds are available separately in your payment history.
        </div>

        {downloadError && (
          <div className={styles.errorNotice} role="alert">
            {downloadError}
          </div>
        )}

        <div className={styles.actions}>
          <button
            type="button"
            className={styles.primaryButton}
            disabled={downloading}
            onClick={handleDownload}
          >
            {downloading ? "Downloading..." : "Download PDF Receipt"}
          </button>

          <Link className={styles.secondaryButton} to={HISTORY_PATH}>
            Back to Payments
          </Link>
        </div>
      </section>
    </div>
  );
}

export default function CustomerPaymentReceiptPage() {
  const { paymentId } = useParams();

  return (
    <CustomerPage
      title="Payment Receipt"
      breadcrumbs={[
        { label: "Home", to: "/" },
        { label: "Payments", to: HISTORY_PATH },
        { label: "Receipt" },
      ]}
    >
      <ReceiptContent key={paymentId} paymentId={paymentId} />
    </CustomerPage>
  );
}
