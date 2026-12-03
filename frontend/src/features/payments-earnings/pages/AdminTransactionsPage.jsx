import { useEffect, useRef, useState } from "react";

import Button from "../../../shared/components/forms/Button";
import Input from "../../../shared/components/forms/Input";
import Badge from "../../../shared/components/forms/Badge";
import Pagination from "../../../shared/components/forms/Pagination";
import Modal from "../../../shared/components/forms/Modal";
import Alert from "../../../shared/components/feedback/Alert";

import {
  getAdminTransactions,
  exportAdminTransactions,
  exportAdminReconciliation,
} from "../services/paymentsEarningsApi";

import styles from "./AdminPayoutQueuePage.module.css";

const PAGE_SIZE = 10;
const TIME_ZONE = "Asia/Colombo";

const STATUS_VARIANTS = {
  INITIATED: "warning",
  AUTHORIZED: "info",
  CAPTURED: "success",
  RELEASED: "success",
  REFUND_PENDING: "warning",
  PARTIALLY_REFUNDED: "info",
  REFUNDED: "neutral",
  FAILED: "error",
};

/** Formats a date using the Sri Lankan calendar. */
function formatReportingDate(value) {
  const parts = new Intl.DateTimeFormat("en-CA", {
    timeZone: TIME_ZONE,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(new Date(value));

  const part = (type) =>
    parts.find((entry) => entry.type === type)?.value;

  return `${part("year")}-${part("month")}-${part("day")}`;
}

function localDate() {
  return formatReportingDate(new Date());
}

/** Defaults to the current calendar month through today. */
function defaultFilters() {
  const today = localDate();

  return {
    fromDate: `${today.slice(0, 7)}-01`,
    toDate: today,
  };
}

/** Converts Sri Lankan calendar dates into reporting boundaries. */
function buildRange(filters) {
  const { fromDate, toDate } = filters;

  if (!fromDate || !toDate || fromDate > toDate) {
    throw new Error("Select a valid date range.");
  }

  const from = new Date(`${fromDate}T00:00:00+05:30`);
  const to = new Date(`${toDate}T00:00:00+05:30`);

  to.setUTCDate(to.getUTCDate() + 1);

  return {
    from: from.toISOString(),
    to: to.toISOString(),
  };
}

function formatMoney(amount, currency = "LKR") {
  if (
    amount == null ||
    !Number.isFinite(Number(amount)) ||
    currency !== "LKR"
  ) {
    return "Unavailable";
  }

  return new Intl.NumberFormat("en-LK", {
    style: "currency",
    currency,
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(Number(amount));
}

function formatDate(value) {
  if (!value) return "Unavailable";

  const date = new Date(value);

  if (Number.isNaN(date.getTime())) {
    return "Unavailable";
  }

  return date.toLocaleString("en-LK", {
    timeZone: TIME_ZONE,
  });
}

function TransactionStatus({ status }) {
  return (
    <Badge variant={STATUS_VARIANTS[status] ?? "neutral"}>
      {status?.replaceAll("_", " ") ?? "UNKNOWN"}
    </Badge>
  );
}

function SummaryCard({ label, value, description }) {
  return (
    <article className={styles.summaryCard}>
      <div className={styles.summaryCardHeader}>{label}</div>

      <strong className={styles.summaryValue}>{value ?? "Unavailable"}</strong>

      <p>{description}</p>
    </article>
  );
}

/**
 * Read-only Finance Admin transaction reporting.
 * All financial values originate from the backend report.
 */
export default function AdminTransactionsPage() {
  const [filters, setFilters] = useState(defaultFilters);
  const [range, setRange] = useState(() => buildRange(defaultFilters()));

  const [page, setPage] = useState(0);
  const [report, setReport] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [filterError, setFilterError] = useState("");
  const [exportError, setExportError] = useState("");
  const [exporting, setExporting] = useState(false);
  const [refreshKey, setRefreshKey] = useState(0);
  const [selected, setSelected] = useState(null);
  const [reconciliationOpen, setReconciliationOpen] = useState(false);
  const [reconciliationFilters, setReconciliationFilters] = useState(defaultFilters);
  const [reconciliationError, setReconciliationError] = useState("");

  const exportLock = useRef(false);

  useEffect(() => {
    let active = true;

    async function loadReport() {
      setLoading(true);
      setLoadError("");
      setReport(null);

      try {
        const result = await getAdminTransactions({
          ...range,
          page,
          size: PAGE_SIZE,
        });

        if (
          !result ||
          !Array.isArray(result.rows) ||
          !result.summary ||
          result.summary.currency !== "LKR" ||
          result.page !== page ||
          !Number.isInteger(result.totalPages) ||
          result.totalPages < 0 ||
          !Number.isInteger(result.totalElements) ||
          result.totalElements < 0 ||
          result.rows.some(
            (row) =>
              !row.transactionId || !row.bookingId || row.currency !== "LKR",
          )
        ) {
          throw new Error("Invalid transaction report.");
        }

        if (active) {
          setReport(result);
        }
      } catch {
        if (active) {
          setLoadError("Unable to load transactions. Please try again.");
        }
      } finally {
        if (active) {
          setLoading(false);
        }
      }
    }

    loadReport();

    return () => {
      active = false;
    };
  }, [range, page, refreshKey]);

  function applyFilters(event) {
    event.preventDefault();

    try {
      const nextRange = buildRange(filters);

      setFilterError("");
      setExportError("");
      setSelected(null);
      setPage(0);
      setRange(nextRange);
    } catch (error) {
      setFilterError(error.message);
    }
  }

  function resetFilters() {
    const defaults = defaultFilters();

    setFilters(defaults);
    setRange(buildRange(defaults));
    setPage(0);
    setSelected(null);
    setFilterError("");
    setExportError("");
  }

  async function downloadCsv() {
    if (exportLock.current || loading || !report) {
      return;
    }

    exportLock.current = true;
    setExporting(true);
    setExportError("");

    try {
      const blob = await exportAdminTransactions(range);

      if (
        !(blob instanceof Blob) ||
        blob.size === 0 ||
        !blob.type.toLowerCase().startsWith("text/csv")
      ) {
        throw new Error("Invalid CSV response.");
      }

      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");

      try {
        anchor.href = url;
        anchor.download = "transactions.csv";

        document.body.appendChild(anchor);
        anchor.click();
      } finally {
        anchor.remove();
        window.setTimeout(() => {
          URL.revokeObjectURL(url);
        }, 1000);
      }
    } catch {
      setExportError("Unable to export transactions. Please try again.");
    } finally {
      exportLock.current = false;
      setExporting(false);
    }
  }

  function openReconciliation() {
    setReconciliationFilters({
      fromDate: formatReportingDate(range.from),
      toDate: formatReportingDate(
        new Date(new Date(range.to).getTime() - 1)
      ),
    });
    setReconciliationError("");
    setReconciliationOpen(true);
  }

  function closeReconciliation() {
    if (!exportLock.current) {
      setReconciliationOpen(false);
      setReconciliationError("");
    }
  }

  async function downloadReconciliation(event) {
    event.preventDefault();

    if (exportLock.current) return;

    let exportRange;

    try {
      exportRange = buildRange(reconciliationFilters);
    } catch (error) {
      setReconciliationError(error.message);
      return;
    }

    exportLock.current = true;
    setExporting(true);
    setReconciliationError("");

    try {
      const blob = await exportAdminReconciliation(exportRange);

      if (
        !(blob instanceof Blob) ||
        blob.size < 22 ||
        !blob.type.toLowerCase().startsWith("application/zip")
      ) {
        throw new Error("Invalid reconciliation archive.");
      }

      const signature = new Uint8Array(
        await blob.slice(0, 4).arrayBuffer()
      );

      if (
        signature[0] !== 0x50 ||
        signature[1] !== 0x4b ||
        signature[2] !== 0x03 ||
        signature[3] !== 0x04
      ) {
        throw new Error("Invalid ZIP signature.");
      }

      const url = URL.createObjectURL(blob);
      const anchor = document.createElement("a");

      try {
        anchor.href = url;
        anchor.download = "reconciliation.zip";
        document.body.appendChild(anchor);
        anchor.click();
      } finally {
        anchor.remove();
        window.setTimeout(() => {
          URL.revokeObjectURL(url);
        }, 1000);
      }

      setReconciliationOpen(false);
    } catch {
      setReconciliationError(
        "Unable to export reconciliation records. Please try again."
      );
    } finally {
      exportLock.current = false;
      setExporting(false);
    }
  }

  const summary = report?.summary;

  return (
    <main className={styles.container}>
      <header className={styles.pageHeader}>
        <div>
          <h1>Transactions</h1>
          <p>Monitor payment transactions and verified financial activity.</p>
        </div>

        <Button
          onClick={() => setRefreshKey((value) => value + 1)}
          disabled={loading || exporting}
          variant="secondary"
        >
          Refresh
        </Button>
      </header>

      <form className={styles.filterPanel} onSubmit={applyFilters}>
        <div className={styles.actionGroup}>
          <div className={styles.filterField}>
            <label htmlFor="transaction-from">Start date</label>

            <Input
              id="transaction-from"
              type="date"
              required
              value={filters.fromDate}
              disabled={exporting}
              onChange={(event) =>
                setFilters((current) => ({
                  ...current,
                  fromDate: event.target.value,
                }))
              }
            />
          </div>

          <div className={styles.filterField}>
            <label htmlFor="transaction-to">End date</label>

            <Input
              id="transaction-to"
              type="date"
              required
              value={filters.toDate}
              disabled={exporting}
              onChange={(event) =>
                setFilters((current) => ({
                  ...current,
                  toDate: event.target.value,
                }))
              }
            />
          </div>
        </div>

        <div className={styles.filterFooter}>
          <span className={styles.filterHint}>
            Dates refer to transaction creation time in Sri Lanka.
          </span>

          <div className={styles.filterActions}>
            <Button
              type="button"
              variant="secondary"
              onClick={resetFilters}
              disabled={exporting}
            >
              Reset Filters
            </Button>

            <Button type="submit" disabled={exporting}>
              Apply Filters
            </Button>
          </div>
        </div>

        {filterError && <Alert variant="error">{filterError}</Alert>}
      </form>

      {loading && <p role="status">Loading transactions...</p>}

      {loadError && <Alert variant="error">{loadError}</Alert>}

      {summary && (
        <section
          className={styles.summaryGrid}
          aria-label="Transaction summary"
        >
          <SummaryCard
            label="Total Transactions"
            value={summary.totalTransactions}
            description="Records in the applied date range"
          />

          <SummaryCard
            label="Captured Transactions"
            value={summary.capturedTransactions}
            description="Transactions with verified capture"
          />

          <SummaryCard
            label="Gross Payment Volume"
            value={formatMoney(summary.grossVolume)}
            description="Captured amounts before refunds"
          />

          <SummaryCard
            label="Net Payment Volume"
            value={formatMoney(summary.netVolume)}
            description="Captured amounts after refunds"
          />
        </section>
      )}

      <section className={styles.panel}>
        <div className={styles.sectionHeader}>
          <div>
            <h2>Transaction Records</h2>

            {report && (
              <span className={styles.recordCount}>
                {report.totalElements} transactions
              </span>
            )}
          </div>

          <div className={styles.actionGroup}>
            <Button
              onClick={downloadCsv}
              loading={exporting && !reconciliationOpen}
              disabled={loading || exporting || !report}
              variant="secondary"
            >
              Export Transactions CSV
            </Button>

            <Button
              onClick={openReconciliation}
              disabled={loading || exporting}
            >
              Export Reconciliation
            </Button>
          </div>
        </div>

        {exportError && <Alert variant="error">{exportError}</Alert>}

        {report && report.rows.length === 0 && (
          <div className={styles.emptyState}>
            <h3>No Transactions Found</h3>
            <p>No transaction records match the applied date range.</p>
          </div>
        )}

        {report && report.rows.length > 0 && (
          <div style={{ overflowX: "auto" }}>
            <table
              aria-label="Payment transactions"
              style={{
                width: "100%",
                borderCollapse: "collapse",
                textAlign: "left",
                fontSize: "0.875rem",
              }}
            >
              <thead>
                <tr>
                  {[
                    "Transaction ID",
                    "Booking ID",
                    "Customer ID",
                    "Created At",
                    "Amount",
                    "Status",
                    "Actions",
                  ].map((label) => (
                    <th
                      key={label}
                      scope="col"
                      style={{
                        padding: "14px 12px",
                        background: "#f8fafc",
                        whiteSpace: "nowrap",
                      }}
                    >
                      {label}
                    </th>
                  ))}
                </tr>
              </thead>

              <tbody>
                {report.rows.map((row) => (
                  <tr key={row.transactionId}>
                    <td className={styles.reference}>{row.transactionId}</td>

                    <td>{row.bookingId}</td>
                    <td>{row.customerId}</td>
                    <td>{formatDate(row.createdAt)}</td>

                    <td className={styles.amount}>
                      {formatMoney(row.grossAmount, row.currency)}
                    </td>

                    <td>
                      <TransactionStatus status={row.status} />
                    </td>

                    <td style={{ padding: "12px" }}>
                      <Button
                        size="small"
                        variant="secondary"
                        onClick={() => setSelected(row)}
                      >
                        View Details
                      </Button>
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        )}

        {report && report.totalPages > 1 && (
          <div className={styles.paginationFooter}>
            <Pagination
              currentPage={page + 1}
              totalPages={report.totalPages}
              onPageChange={(nextPage) => {
                setSelected(null);
                setPage(nextPage - 1);
              }}
              disabled={loading || exporting}
            />
          </div>
        )}
      </section>

      <Alert variant="info">
        Transaction amounts may represent attempted payments. A payment is not
        considered captured solely because a transaction record exists.
        Transaction CSV export includes payments only. Reconciliation export
        includes payment, refund and payout records.
      </Alert>

      {reconciliationOpen && (
        <Modal
          isOpen={true}
          onClose={closeReconciliation}
          title="Export Reconciliation"
        >
          <form
            className={styles.modalContent}
            onSubmit={downloadReconciliation}
          >
            <p>
              Select a date range to download financial records for
              reconciliation and review.
            </p>

            <div className={styles.filterField}>
              <label htmlFor="reconciliation-from">
                Export start date
              </label>
              <Input
                id="reconciliation-from"
                type="date"
                required
                disabled={exporting}
                value={reconciliationFilters.fromDate}
                onChange={(event) =>
                  setReconciliationFilters((current) => ({
                    ...current,
                    fromDate: event.target.value,
                  }))
                }
              />
            </div>

            <div className={styles.filterField}>
              <label htmlFor="reconciliation-to">
                Export end date
              </label>
              <Input
                id="reconciliation-to"
                type="date"
                required
                disabled={exporting}
                value={reconciliationFilters.toDate}
                onChange={(event) =>
                  setReconciliationFilters((current) => ({
                    ...current,
                    toDate: event.target.value,
                  }))
                }
              />
            </div>

            <div>
              <strong>Included records</strong>
              <ul>
                <li>Payment transactions</li>
                <li>Refund operations</li>
                <li>Provider payouts</li>
              </ul>
            </div>

            <Alert variant="info">
              The ZIP archive contains three CSV files with all LKR
              records created within the selected Sri Lankan calendar
              dates, not just the current page. Exporting does not
              modify records or perform gateway reconciliation.
            </Alert>

            {reconciliationError && (
              <Alert variant="error">{reconciliationError}</Alert>
            )}

            <div className={styles.actionGroup}>
              <Button
                type="button"
                variant="secondary"
                onClick={closeReconciliation}
                disabled={exporting}
              >
                Cancel
              </Button>

              <Button
                type="submit"
                loading={exporting}
                disabled={exporting}
              >
                Download ZIP
              </Button>
            </div>
          </form>
        </Modal>
      )}

      {selected && (
        <Modal
          isOpen={true}
          onClose={() => setSelected(null)}
          title="Transaction Details"
        >
          <div className={styles.modalContent}>
            <dl className={styles.detailsList}>
              <dt>Transaction ID</dt>
              <dd>{selected.transactionId}</dd>

              <dt>Booking ID</dt>
              <dd>{selected.bookingId}</dd>

              <dt>Customer ID</dt>
              <dd>{selected.customerId}</dd>

              <dt>Provider ID</dt>
              <dd>{selected.providerId}</dd>

              <dt>Status</dt>
              <dd>
                <TransactionStatus status={selected.status} />
              </dd>

              <dt>Transaction amount</dt>
              <dd>{formatMoney(selected.grossAmount, selected.currency)}</dd>

              <dt>Refunded amount</dt>
              <dd>{formatMoney(selected.refundedAmount, selected.currency)}</dd>

              <dt>Original commission snapshot</dt>
              <dd>
                {formatMoney(selected.platformCommissionFee, selected.currency)}
              </dd>

              <dt>Payment method</dt>
              <dd>{selected.paymentMethod ?? "Unavailable"}</dd>

              <dt>Created at</dt>
              <dd>{formatDate(selected.createdAt)}</dd>

              <dt>Paid at</dt>
              <dd>{formatDate(selected.paidAt)}</dd>
            </dl>

            <Alert variant="info">
              Commission snapshots do not establish earned commission or payout
              eligibility.
            </Alert>

            <Button variant="secondary" onClick={() => setSelected(null)}>
              Close
            </Button>
          </div>
        </Modal>
      )}
    </main>
  );
}
