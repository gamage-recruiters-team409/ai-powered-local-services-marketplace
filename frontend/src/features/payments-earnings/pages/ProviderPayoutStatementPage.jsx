import { useEffect, useRef, useState } from "react";
import { Link, useParams } from "react-router-dom";

import { ProviderPage } from "../../../shared/layouts/provider/ProviderPage";
import Button from "../../../shared/components/forms/Button";
import Badge from "../../../shared/components/forms/Badge";
import DataTable from "../../../shared/components/forms/DataTable";
import Alert from "../../../shared/components/feedback/Alert";
import PageLoader from "../../../shared/components/feedback/PageLoader";

import { useAuth } from "../../auth/hooks/useAuth";

import {
  getProviderPayoutStatement,
  downloadProviderPayoutStatement,
} from "../services/paymentsEarningsApi";

import styles from "./ProviderPayoutStatementPage.module.css";

const EARNINGS_PATH = "/provider/earnings";
const HISTORY_PATH = "/provider/earnings/payout-history";
const TIME_ZONE = "Asia/Colombo";

const STATUS_DISPLAY = {
  PENDING: {
    label: "In Review",
    variant: "warning",
  },
  PROCESSING: {
    label: "Processing",
    variant: "info",
  },
  PAID: {
    label: "Paid",
    variant: "success",
  },
  FAILED: {
    label: "Failed",
    variant: "error",
  },
};

/**
 * Converts verified monetary values into integer minor units
 * for exact allocation and payout comparisons.
 */
function toMinorUnits(value) {
  if (typeof value !== "number" && typeof value !== "string") {
    return null;
  }

  const text = String(value);

  if (!/^\d+(?:\.\d{1,2})?$/.test(text)) {
    return null;
  }

  const [whole, fraction = ""] = text.split(".");

  const minor = BigInt(whole) * 100n + BigInt(fraction.padEnd(2, "0"));

  if (minor > 99999999999999n) {
    return null;
  }

  return minor;
}

function formatMoney(value, currency) {
  if (currency !== "LKR" || toMinorUnits(value) === null) {
    return "Unavailable";
  }

  return new Intl.NumberFormat("en-LK", {
    style: "currency",
    currency,
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(Number(value));
}

function isNonBlank(value) {
  return typeof value === "string" && value.trim().length > 0;
}

function isValidDate(value) {
  return typeof value === "string" && !Number.isNaN(new Date(value).getTime());
}

function formatDateTime(value) {
  if (!isValidDate(value)) {
    return "Unavailable";
  }

  return new Intl.DateTimeFormat("en-LK", {
    timeZone: TIME_ZONE,
    year: "numeric",
    month: "short",
    day: "numeric",
    hour: "2-digit",
    minute: "2-digit",
    hour12: true,
  }).format(new Date(value));
}

/**
 * Rejects incomplete or inconsistent financial statements.
 * Backend authorization and ledger verification remain authoritative.
 */
function isValidStatement(data, payoutId) {
  if (
    !data ||
    data.payoutId !== payoutId ||
    !isNonBlank(data.providerId) ||
    data.payoutType !== "MANUAL" ||
    data.currency !== "LKR" ||
    !Object.hasOwn(STATUS_DISPLAY, data.status) ||
    !isValidDate(data.requestedAt) ||
    !isValidDate(data.updatedAt) ||
    !Array.isArray(data.allocations) ||
    data.allocations.length === 0 ||
    typeof data.downloadAvailable !== "boolean"
  ) {
    return false;
  }

  const requestedAt = Date.parse(data.requestedAt);
  const updatedAt = Date.parse(data.updatedAt);

  if (updatedAt < requestedAt) {
    return false;
  }

  const requested = toMinorUnits(data.requestedAmount);

  const allocated = toMinorUnits(data.totalAllocatedAmount);

  if (
    requested === null ||
    requested <= 0n ||
    allocated === null ||
    allocated !== requested
  ) {
    return false;
  }

  const allocationKeys = new Set();
  let allocationTotal = 0n;

  for (const item of data.allocations) {
    if (!item || !isNonBlank(item.bookingId) || !isNonBlank(item.paymentId)) {
      return false;
    }

    const key = JSON.stringify([item.bookingId, item.paymentId]);

    if (allocationKeys.has(key)) {
      return false;
    }

    allocationKeys.add(key);

    const amount = toMinorUnits(item.allocatedAmount);

    if (amount === null || amount <= 0n) {
      return false;
    }

    allocationTotal += amount;
  }

  if (allocationTotal !== allocated) {
    return false;
  }

  if (data.status === "PAID") {
    if (
      !isValidDate(data.paidAt) ||
      !data.downloadAvailable ||
      toMinorUnits(data.paidAmount) !== requested
    ) {
      return false;
    }

    const paidAt = Date.parse(data.paidAt);

    return paidAt >= requestedAt && paidAt <= updatedAt;
  }

  if (data.downloadAvailable || data.paidAt != null) {
    return false;
  }

  if (data.status === "FAILED") {
    return toMinorUnits(data.paidAmount) === 0n;
  }

  return data.paidAmount == null;
}

function getStatementError(error) {
  const status = error?.status ?? error?.response?.status;

  const code =
    error?.code ?? error?.response?.data?.code ?? error?.response?.data?.error;

  if (status === 404 || code === "PAYOUT_NOT_FOUND") {
    return "This payout statement is not available.";
  }

  if (code === "PAYOUT_STATEMENT_INCOMPLETE") {
    return "The financial records for this statement could not be verified.";
  }

  if (status === 401 || status === 403) {
    return "You are not authorized to view this payout statement.";
  }

  return "Unable to load the payout statement. Please try again.";
}

function getDownloadError(error) {
  const status = error?.status ?? error?.response?.status;

  if (error?.code === "PAYOUT_STATEMENT_NOT_DOWNLOADABLE") {
    return "The PDF is available only for completed payouts.";
  }

  if (error?.code === "PAYOUT_STATEMENT_INCOMPLETE") {
    return "The financial records for this statement could not be verified.";
  }

  if (status === 404 || error?.code === "PAYOUT_NOT_FOUND") {
    return "This payout statement is no longer available.";
  }

  if (status === 401 || status === 403) {
    return "You are not authorized to download this statement.";
  }

  if (error?.code === "INVALID_PAYOUT_STATEMENT_PDF") {
    return "The server returned an invalid PDF. Please try again.";
  }

  return "Unable to download the payout statement. Please try again.";
}

/**
 * Downloads the verified PDF returned by the backend.
 * Uses a fixed filename rather than untrusted reference text.
 */
function savePdf(blob) {
  const url = window.URL.createObjectURL(blob);

  const anchor = document.createElement("a");

  try {
    anchor.href = url;
    anchor.download = "payout-statement.pdf";

    document.body.appendChild(anchor);

    anchor.click();
  } finally {
    anchor.remove();

    // Allow the browser to begin reading the object URL.
    window.setTimeout(() => {
      window.URL.revokeObjectURL(url);
    }, 1000);
  }
}

function DetailField({ label, children }) {
  return (
    <div className={styles.detailField}>
      <dt>{label}</dt>
      <dd>{children}</dd>
    </div>
  );
}

function StatusBadge({ status }) {
  const display = STATUS_DISPLAY[status];

  return <Badge variant={display.variant}>{display.label}</Badge>;
}

function StatusNotice({ status }) {
  switch (status) {
    case "PAID":
      return (
        <Alert variant="success" title="Payout completed">
          This payout has been recorded as paid. Your verified payout statement
          is available for download.
        </Alert>
      );

    case "FAILED":
      return (
        <Alert variant="error" title="Payout failed">
          This payout was not completed successfully. No successful payment is
          recorded for this payout. A completed payout PDF is not available.
        </Alert>
      );

    case "PROCESSING":
      return (
        <Alert variant="info" title="Payout processing">
          Your payout is awaiting transfer confirmation. The requested amount is
          not a confirmed paid amount. A completion time has not been confirmed.
        </Alert>
      );

    case "PENDING":
      return (
        <Alert variant="warning" title="Payout awaiting review">
          Your payout request is awaiting review. The statement PDF will become
          available after the payout is recorded as paid.
        </Alert>
      );

    default:
      return null;
  }
}

function StatementDetails({ statement }) {
  return (
    <section className={styles.panel} aria-label="Payout statement details">
      <div className={styles.statementHeader}>
        <div>
          <p className={styles.eyebrow}>Payout Reference</p>

          <h2 className={styles.reference}>{statement.payoutId}</h2>
        </div>

        <div className={styles.badges}>
          <Badge variant="neutral">Manual</Badge>

          <StatusBadge status={statement.status} />
        </div>
      </div>

      <div className={styles.panelBody}>
        <div className={styles.informationGrid}>
          <div className={styles.informationColumn}>
            <h3 className={styles.sectionTitle}>Payout Information</h3>

            <dl className={styles.detailGrid}>
              <DetailField label="Provider ID">
                {statement.providerId}
              </DetailField>

              <DetailField label="Payout Type">Manual</DetailField>

              <DetailField label="Currency">
                {statement.currency}
              </DetailField>

              <DetailField label="Payout Destination">
                Not recorded
              </DetailField>
            </dl>
          </div>

          <div className={styles.informationColumn}>
            <h3 className={styles.sectionTitle}>Payout Timeline</h3>

            <dl className={styles.detailGrid}>
              <DetailField label="Requested Date">
                {formatDateTime(statement.requestedAt)}
              </DetailField>

              <DetailField label="Last Updated">
                {formatDateTime(statement.updatedAt)}
              </DetailField>

              {statement.status === "PAID" && (
                <DetailField label="Paid Date">
                  {formatDateTime(statement.paidAt)}
                </DetailField>
              )}
            </dl>

            <p className={styles.mutedNote}>
              All dates and times are displayed in Sri Lanka time.
            </p>
          </div>
        </div>
      </div>
    </section>
  );
}

function StatementAllocations({ statement }) {
  const columns = [
    {
      key: "bookingId",
      header: "Booking ID",
      render: (value) => <span className={styles.identifier}>{value}</span>,
    },
    {
      key: "paymentId",
      header: "Payment ID",
      render: (value) => <span className={styles.identifier}>{value}</span>,
    },
    {
      key: "allocatedAmount",
      header: "Allocated Earnings",
      render: (value) => (
        <strong className={styles.amount}>
          {formatMoney(value, statement.currency)}
        </strong>
      ),
    },
  ];

  return (
    <section className={styles.panel} aria-label="Itemized earnings included">
      <div className={styles.sectionHeader}>
        <h2>Itemized Earnings Included</h2>

        <span className={styles.recordCount}>
          {statement.allocations.length} allocations
        </span>
      </div>

      <p className={styles.sectionDescription}>
        These are the actual earnings amounts allocated to this payout, not
        necessarily the full earnings from each booking.
      </p>

      <DataTable
        columns={columns}
        data={statement.allocations}
        getRowId={(row) => JSON.stringify([row.bookingId, row.paymentId])}
      />

      <div className={styles.allocationTotal}>
        <span>Total Allocated Earnings</span>

        <strong>
          {formatMoney(statement.totalAllocatedAmount, statement.currency)}
        </strong>
      </div>
    </section>
  );
}

function StatementTotals({ statement }) {
  const paid = statement.status === "PAID";
  const failed = statement.status === "FAILED";

  const finalLabel = paid
    ? "Final Payout Amount"
    : failed
      ? "Successfully Paid Amount"
      : "Confirmed Paid Amount";

  const finalAmount =
    paid || failed
      ? formatMoney(statement.paidAmount, statement.currency)
      : "Not confirmed";

  return (
    <section className={styles.panel} aria-label="Payout financial summary">
      <div className={styles.sectionHeader}>
        <h2>Payout Summary</h2>
      </div>

      <div className={styles.totalsBody}>
        <dl className={styles.totalsList}>
          <DetailField label="Total Allocated Earnings">
            {formatMoney(statement.totalAllocatedAmount, statement.currency)}
          </DetailField>

          <DetailField
            label={
              failed ? "Attempted Payout Amount" : "Requested Payout Amount"
            }
          >
            {formatMoney(statement.requestedAmount, statement.currency)}
          </DetailField>
        </dl>

        <div
          className={[
            styles.finalAmount,
            paid ? styles.paidTotal : "",
            failed ? styles.failedTotal : "",
          ]
            .filter(Boolean)
            .join(" ")}
        >
          <span>{finalLabel}</span>

          <strong>{finalAmount}</strong>
        </div>
      </div>
    </section>
  );
}

/**
 * Keeps provider financial data isolated by authenticated
 * account and requested payout reference.
 */
export default function ProviderPayoutStatementPage() {
  const { user, isLoading } = useAuth();
  const { payoutId } = useParams();

  if (isLoading) {
    return <PageLoader label="Loading provider account..." />;
  }

  if (!user?.id || user.role !== "PROVIDER") {
    return (
      <Alert variant="error" title="Provider account required">
        An authenticated provider account is required.
      </Alert>
    );
  }

  if (!isNonBlank(payoutId)) {
    return <Alert variant="error">A valid payout reference is required.</Alert>;
  }

  return (
    <PayoutStatementContent
      key={JSON.stringify([user.id, payoutId])}
      payoutId={payoutId}
    />
  );
}

function PayoutStatementContent({ payoutId }) {
  const [revision, setRevision] = useState(0);
  const [result, setResult] = useState(null);

  const [downloading, setDownloading] = useState(false);

  const [downloadError, setDownloadError] = useState("");

  const mountedRef = useRef(false);
  const downloadLockRef = useRef(false);

  const currentResult = result?.revision === revision ? result : null;

  const loading = currentResult === null;
  const statement = currentResult?.data ?? null;
  const error = currentResult?.error ?? "";

  const canDownload =
    statement?.status === "PAID" && statement.downloadAvailable === true;

  useEffect(() => {
    mountedRef.current = true;

    return () => {
      mountedRef.current = false;
    };
  }, []);

  useEffect(() => {
    let active = true;

    async function loadStatement() {
      try {
        const data = await getProviderPayoutStatement(payoutId);

        if (!active) return;

        if (!isValidStatement(data, payoutId)) {
          throw new Error("Invalid payout statement response");
        }

        setResult({
          revision,
          data,
          error: "",
        });
      } catch (exception) {
        if (active) {
          setResult({
            revision,
            data: null,
            error: getStatementError(exception),
          });
        }
      }
    }

    loadStatement();

    return () => {
      active = false;
    };
  }, [payoutId, revision]);

  function refreshStatement() {
    if (downloadLockRef.current) return;

    setDownloadError("");

    setRevision((previous) => previous + 1);
  }

  async function handleDownload() {
    if (!canDownload || loading || downloadLockRef.current) {
      return;
    }

    downloadLockRef.current = true;

    setDownloading(true);
    setDownloadError("");

    try {
      const blob = await downloadProviderPayoutStatement(payoutId);

      // Never initiate a download after the account
      // or requested payout page has changed.
      if (!mountedRef.current) return;

      savePdf(blob);
    } catch (exception) {
      if (mountedRef.current) {
        setDownloadError(getDownloadError(exception));
      }
    } finally {
      downloadLockRef.current = false;

      if (mountedRef.current) {
        setDownloading(false);
      }
    }
  }

  return (
    <ProviderPage
      title="Payout Statement"
      subtitle="View the financial details and status of your payout."
      showBack={false}
      plain
    >
      <div className={styles.container}>
        <div className={styles.toolbar}>
          <nav className={styles.breadcrumb} aria-label="Breadcrumb">
            <Link to={EARNINGS_PATH}>Earnings Dashboard</Link>

            <span aria-hidden="true">/</span>

            <Link to={HISTORY_PATH}>Payout History</Link>

            <span aria-hidden="true">/</span>

            <span aria-current="page">Payout Statement</span>
          </nav>

          <div className={styles.actions}>
            <Link to={HISTORY_PATH} className={styles.backLink}>
              Back to Payout History
            </Link>

            <Button
              type="button"
              disabled={!canDownload || loading || downloading}
              onClick={handleDownload}
            >
              {downloading ? "Downloading..." : "Download Statement"}
            </Button>
          </div>
        </div>

        {loading && <PageLoader label="Loading payout statement..." />}

        {error && (
          <section className={styles.errorState}>
            <Alert variant="error">{error}</Alert>

            <Button
              type="button"
              variant="secondary"
              onClick={refreshStatement}
            >
              Retry
            </Button>
          </section>
        )}

        {downloadError && <Alert variant="error">{downloadError}</Alert>}

        {statement && (
          <>
            <StatusNotice status={statement.status} />

            {!canDownload && (
              <div className={styles.refreshRow}>
                <p className={styles.mutedNote}>
                  PDF downloads are available only for completed payouts.
                </p>

                <Button
                  type="button"
                  variant="secondary"
                  disabled={downloading}
                  onClick={refreshStatement}
                >
                  Refresh Status
                </Button>
              </div>
            )}

            <article
              className={styles.statementDocument}
              aria-label="Provider payout statement"
            >
              <StatementDetails statement={statement} />

              <StatementAllocations statement={statement} />

              <StatementTotals statement={statement} />
            </article>

            <section
              className={styles.notesPanel}
              aria-label="Statement information"
            >
              <h2>Statement Information</h2>

              <p>
                Historical bank destination details, separate approval
                timestamps and individual commission or penalty breakdowns are
                not available in this statement.
              </p>

              <p>
                This statement reflects recorded platform payout information. It
                is not a bank-issued transfer receipt.
              </p>
            </section>
          </>
        )}
      </div>
    </ProviderPage>
  );
}
