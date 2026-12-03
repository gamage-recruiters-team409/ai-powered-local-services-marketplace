import { useEffect, useState } from "react";

import Button from "../../../shared/components/forms/Button";
import Input from "../../../shared/components/forms/Input";
import Badge from "../../../shared/components/forms/Badge";
import Pagination from "../../../shared/components/forms/Pagination";
import Alert from "../../../shared/components/feedback/Alert";

import {
  getAdminRefunds,
  getAdminRefundDetails,
} from "../services/paymentsEarningsApi";

import styles from "./AdminPayoutQueuePage.module.css";

const PAGE_SIZE = 10;

const REFUND_STATUSES = {
  PENDING: {
    label: "Pending",
    variant: "warning",
    description: "The refund operation is awaiting processing.",
  },
  PROCESSING: {
    label: "Processing",
    variant: "info",
    description:
      "The refund is being processed. Completion has not yet been confirmed.",
  },
  SUCCEEDED: {
    label: "Completed",
    variant: "success",
    description:
      "The refund operation has been recorded as successfully completed.",
  },
  FAILED: {
    label: "Failed",
    variant: "error",
    description:
      "The refund operation has failed. This record does not confirm a successful refund.",
  },
  REQUIRES_RECONCILIATION: {
    label: "Requires Reconciliation",
    variant: "warning",
    description: "The refund outcome requires further gateway verification.",
  },
};

const EMPTY_FILTERS = {
  search: "",
  status: "",
  startDate: "",
  endDate: "",
};

const SUMMARY_FIELDS = [
  ["processingRefunds", "Processing Refunds"],
  ["completedRefunds", "Completed Refunds"],
  ["failedRefunds", "Failed Refunds"],
  ["pendingRefunds", "Pending Refunds"],
  ["reconciliationRequired", "Requires Reconciliation"],
];

function formatAmount(amount, currency) {
  if (amount == null || !Number.isFinite(Number(amount)) || !currency) {
    return "Unavailable";
  }

  return `${currency} ${Number(amount).toLocaleString("en-LK", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })}`;
}

function formatDate(value) {
  if (!value) return "Unavailable";

  const date = new Date(value);

  if (Number.isNaN(date.getTime())) {
    return "Unavailable";
  }

  return date.toLocaleString("en-GB", {
    timeZone: "Asia/Colombo",
    dateStyle: "medium",
    timeStyle: "short",
  });
}

/**
 * Converts inclusive Sri Lankan calendar dates to the backend's
 * inclusive-start, exclusive-end Instant interval.
 */
function buildQuery(filters) {
  const { search, status, startDate, endDate } = filters;

  if (startDate && endDate && startDate > endDate) {
    throw new Error("Start date must not be after end date.");
  }

  const query = {
    search: search.trim(),
    status,
  };

  if (startDate) {
    query.from = new Date(`${startDate}T00:00:00+05:30`).toISOString();
  }

  if (endDate) {
    const end = new Date(`${endDate}T00:00:00+05:30`);

    end.setTime(end.getTime() + 24 * 60 * 60 * 1000);

    query.to = end.toISOString();
  }

  return query;
}

function isValidRefund(refund) {
  return Boolean(
    refund &&
    typeof refund.refundId === "string" &&
    refund.refundId.trim() &&
    refund.paymentId &&
    refund.bookingId &&
    refund.currency &&
    refund.amount != null &&
    Number.isFinite(Number(refund.amount)) &&
    Number(refund.amount) > 0 &&
    Object.hasOwn(REFUND_STATUSES, refund.status) &&
    refund.createdAt &&
    refund.updatedAt &&
    (refund.status !== "SUCCEEDED" || refund.completedAt),
  );
}

function isValidPage(response, page) {
  return Boolean(
    response &&
    Array.isArray(response.content) &&
    response.content.every(isValidRefund) &&
    response.page === page &&
    response.size === PAGE_SIZE &&
    Number.isInteger(response.totalPages) &&
    response.totalPages >= 0 &&
    Number.isSafeInteger(response.totalElements) &&
    response.totalElements >= 0 &&
    response.summary &&
    SUMMARY_FIELDS.every(
      ([field]) =>
        Number.isSafeInteger(response.summary[field]) &&
        response.summary[field] >= 0,
    ),
  );
}

function RefundStatusBadge({ status }) {
  const definition = REFUND_STATUSES[status];

  return (
    <Badge variant={definition?.variant ?? "neutral"}>
      {definition?.label ?? "Unknown"}
    </Badge>
  );
}

function DetailRow({ label, children }) {
  return (
    <div>
      <dt>{label}</dt>
      <dd>{children ?? "Unavailable"}</dd>
    </div>
  );
}

/**
 * Finance administrators can inspect refund outcomes but cannot
 * override refund amounts or execute financial state transitions.
 */
export default function AdminRefundsPage() {
  const [filters, setFilters] = useState({ ...EMPTY_FILTERS });
  const [query, setQuery] = useState({});
  const [page, setPage] = useState(0);

  const [report, setReport] = useState(null);
  const [loading, setLoading] = useState(true);
  const [loadError, setLoadError] = useState("");
  const [filterError, setFilterError] = useState("");
  const [refreshKey, setRefreshKey] = useState(0);

  const [selectedId, setSelectedId] = useState(null);
  const [details, setDetails] = useState(null);
  const [detailsLoading, setDetailsLoading] = useState(false);
  const [detailsError, setDetailsError] = useState("");
  const [detailsRefreshKey, setDetailsRefreshKey] = useState(0);

  useEffect(() => {
    let active = true;

    getAdminRefunds({
      ...query,
      page,
      size: PAGE_SIZE,
    })
      .then((response) => {
        if (!active) return;

        if (!isValidPage(response, page)) {
          throw new Error("Invalid refund list response.");
        }

        setReport(response);
      })
      .catch(() => {
        if (active) {
          setReport(null);
          setLoadError("Unable to load refund records. Please try again.");
        }
      })
      .finally(() => {
        if (active) setLoading(false);
      });

    return () => {
      active = false;
    };
  }, [query, page, refreshKey]);

  useEffect(() => {
    if (!selectedId) return undefined;

    let active = true;

    getAdminRefundDetails(selectedId)
      .then((response) => {
        if (!active) return;

        if (!isValidRefund(response) || response.refundId !== selectedId) {
          throw new Error("Invalid refund details response.");
        }

        setDetails(response);
      })
      .catch(() => {
        if (active) {
          setDetails(null);
          setDetailsError("Unable to load refund details. Please try again.");
        }
      })
      .finally(() => {
        if (active) setDetailsLoading(false);
      });

    return () => {
      active = false;
    };
  }, [selectedId, detailsRefreshKey]);

  function prepareListRequest() {
    setLoading(true);
    setReport(null);
    setLoadError("");
  }

  function applyFilters(event) {
    event.preventDefault();

    try {
      const nextQuery = buildQuery(filters);

      prepareListRequest();
      setFilterError("");
      setPage(0);
      setQuery(nextQuery);
    } catch {
      setFilterError("Please select a valid date range.");
    }
  }

  function resetFilters() {
    prepareListRequest();
    setFilters({ ...EMPTY_FILTERS });
    setQuery({});
    setPage(0);
    setFilterError("");
  }

  function refreshList() {
    prepareListRequest();
    setRefreshKey((previous) => previous + 1);
  }

  function changePage(nextPage) {
    if (nextPage - 1 === page) return;

    prepareListRequest();
    setPage(nextPage - 1);
  }

  function openDetails(refundId) {
    setDetails(null);
    setDetailsError("");
    setDetailsLoading(true);
    setSelectedId(refundId);
  }

  function refreshDetails() {
    setDetails(null);
    setDetailsError("");
    setDetailsLoading(true);
    setDetailsRefreshKey((previous) => previous + 1);
  }

  function closeDetails() {
    setSelectedId(null);
    setDetails(null);
    setDetailsError("");
    setDetailsLoading(false);

    // Preserve filters and page while refreshing persisted outcomes.
    refreshList();
  }

  function updateFilter(field, value) {
    setFilters((previous) => ({
      ...previous,
      [field]: value,
    }));
  }

  if (selectedId) {
    return (
      <main className={styles.container}>
        <div className={styles.pageHeader}>
          <div>
            <Button variant="secondary" onClick={closeDetails}>
              Back to Refunds
            </Button>

            <h1>Refund Details</h1>
            <p>Review the recorded refund operation and its outcome.</p>
          </div>

          <Button
            variant="secondary"
            onClick={refreshDetails}
            disabled={detailsLoading}
          >
            Refresh
          </Button>
        </div>

        {detailsLoading && <p role="status">Loading refund details...</p>}

        {detailsError && <Alert variant="error">{detailsError}</Alert>}

        {details && (
          <>
            <section className={styles.panel}>
              <div className={styles.sectionHeader}>
                <h2>Refund Summary</h2>
                <RefundStatusBadge status={details.status} />
              </div>

              <div className={styles.summaryGrid}>
                <div className={styles.summaryCard}>
                  <span>Refund Operation Amount</span>

                  <strong className={styles.summaryValue}>
                    {formatAmount(details.amount, details.currency)}
                  </strong>
                </div>

                <div className={styles.summaryCard}>
                  <span>Refund Status</span>

                  <strong className={styles.summaryValue}>
                    {REFUND_STATUSES[details.status].label}
                  </strong>
                </div>
              </div>

              <dl className={styles.detailsList}>
                <DetailRow label="Refund Reference">
                  {details.refundId}
                </DetailRow>

                <DetailRow label="Original Payment Reference">
                  {details.paymentId}
                </DetailRow>

                <DetailRow label="Booking ID">{details.bookingId}</DetailRow>

                <DetailRow label="Currency">{details.currency}</DetailRow>

                <DetailRow label="Dispute Reference">
                  {details.disputeId || "Not recorded"}
                </DetailRow>

                <DetailRow label="Gateway Refund Reference">
                  {details.gatewayRefundReference || "Not recorded"}
                </DetailRow>
              </dl>
            </section>

            <section className={styles.panel}>
              <h2>Refund Processing Status</h2>

              <Alert variant={details.status === "FAILED" ? "error" : "info"}>
                {REFUND_STATUSES[details.status].description}
              </Alert>

              <dl className={styles.detailsList}>
                <DetailRow label="Operation Created">
                  {formatDate(details.createdAt)}
                </DetailRow>

                <DetailRow label="Last Updated">
                  {formatDate(details.updatedAt)}
                </DetailRow>

                <DetailRow label="Completed At">
                  {details.status === "SUCCEEDED"
                    ? formatDate(details.completedAt)
                    : "Completion not confirmed"}
                </DetailRow>
              </dl>
            </section>

            <section className={styles.panel}>
              <h2>Financial Adjustments</h2>

              <Alert variant="info">
                Detailed commission adjustments, provider earnings reversals,
                cancellation penalties and authorization information are not
                available in the current refund response.
              </Alert>

              <p>
                This page is read-only. Refund amounts and financial decisions
                cannot be modified here.
              </p>
            </section>
          </>
        )}
      </main>
    );
  }

  return (
    <main className={styles.container}>
      <div className={styles.pageHeader}>
        <div>
          <h1>Refund Management</h1>
          <p>Monitor refund operations and review their recorded outcomes.</p>
        </div>

        <Button variant="secondary" onClick={refreshList} disabled={loading}>
          Refresh
        </Button>
      </div>

      {report && (
        <section aria-label="Global refund status summary">
          <div className={styles.summaryGrid}>
            {SUMMARY_FIELDS.map(([field, label]) => (
              <div className={styles.summaryCard} key={field}>
                <div className={styles.summaryCardHeader}>{label}</div>

                <strong className={styles.summaryValue}>
                  {report.summary[field].toLocaleString()}
                </strong>
              </div>
            ))}
          </div>

          <p className={styles.filterHint}>
            Summary counts include all refund operations, regardless of the
            selected list filters.
          </p>
        </section>
      )}

      <form className={styles.filterPanel} onSubmit={applyFilters}>
        <div
          style={{
            display: "grid",
            gridTemplateColumns: "repeat(auto-fit, minmax(180px, 1fr))",
            gap: "16px",
          }}
        >
          <div className={styles.filterField}>
            <label htmlFor="refund-search">Search reference</label>

            <Input
              id="refund-search"
              type="search"
              maxLength={128}
              value={filters.search}
              placeholder="Refund, booking or payment ID"
              onChange={(event) => updateFilter("search", event.target.value)}
            />
          </div>

          <div className={styles.filterField}>
            <label htmlFor="refund-status">Status</label>

            <select
              id="refund-status"
              value={filters.status}
              onChange={(event) => updateFilter("status", event.target.value)}
            >
              <option value="">All Statuses</option>

              {Object.entries(REFUND_STATUSES).map(([status, definition]) => (
                <option key={status} value={status}>
                  {definition.label}
                </option>
              ))}
            </select>
          </div>

          <div className={styles.filterField}>
            <label htmlFor="refund-start-date">Start date</label>

            <Input
              id="refund-start-date"
              type="date"
              value={filters.startDate}
              onChange={(event) =>
                updateFilter("startDate", event.target.value)
              }
            />
          </div>

          <div className={styles.filterField}>
            <label htmlFor="refund-end-date">End date</label>

            <Input
              id="refund-end-date"
              type="date"
              value={filters.endDate}
              onChange={(event) => updateFilter("endDate", event.target.value)}
            />
          </div>
        </div>

        <div className={styles.filterFooter}>
          <span className={styles.filterHint}>
            Search uses exact references. Dates refer to operation creation.
          </span>

          <div className={styles.filterActions}>
            <Button type="button" variant="secondary" onClick={resetFilters}>
              Reset Filters
            </Button>

            <Button type="submit">Apply Filters</Button>
          </div>
        </div>

        {filterError && <Alert variant="error">{filterError}</Alert>}
      </form>

      {loading && <p role="status">Loading refund records...</p>}

      {loadError && <Alert variant="error">{loadError}</Alert>}

      {report && (
        <section className={styles.panel}>
          <div className={styles.sectionHeader}>
            <h2>Refund Records</h2>

            <span className={styles.recordCount}>
              {report.totalElements} records
            </span>
          </div>

          {report.content.length === 0 ? (
            <div className={styles.emptyState}>
              <p>No refund records found.</p>

              {page > 0 && (
                <Button variant="secondary" onClick={() => changePage(1)}>
                  Return to first page
                </Button>
              )}
            </div>
          ) : (
            <div style={{ overflowX: "auto" }}>
              <table
                style={{
                  width: "100%",
                  borderCollapse: "collapse",
                  textAlign: "left",
                }}
              >
                <thead>
                  <tr>
                    {[
                      "Refund Reference",
                      "Booking ID",
                      "Payment Reference",
                      "Created At",
                      "Refund Amount",
                      "Status",
                      "Actions",
                    ].map((heading) => (
                      <th key={heading} scope="col" style={{ padding: "12px" }}>
                        {heading}
                      </th>
                    ))}
                  </tr>
                </thead>

                <tbody>
                  {report.content.map((refund) => (
                    <tr
                      key={refund.refundId}
                      style={{
                        borderTop: "1px solid #e5e7eb",
                      }}
                    >
                      <td
                        className={styles.reference}
                        style={{ padding: "12px" }}
                      >
                        {refund.refundId}
                      </td>

                      <td style={{ padding: "12px" }}>{refund.bookingId}</td>

                      <td style={{ padding: "12px" }}>{refund.paymentId}</td>

                      <td style={{ padding: "12px" }}>
                        {formatDate(refund.createdAt)}
                      </td>

                      <td className={styles.amount} style={{ padding: "12px" }}>
                        {formatAmount(refund.amount, refund.currency)}
                      </td>

                      <td style={{ padding: "12px" }}>
                        <RefundStatusBadge status={refund.status} />
                      </td>

                      <td style={{ padding: "12px" }}>
                        <Button
                          variant="secondary"
                          size="small"
                          onClick={() => openDetails(refund.refundId)}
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

          {report.totalPages > 1 && (
            <div className={styles.paginationFooter}>
              <Pagination
                currentPage={page + 1}
                totalPages={report.totalPages}
                onPageChange={changePage}
              />
            </div>
          )}
        </section>
      )}

      <Alert variant="info">
        Refund operation amounts do not establish that funds have been returned.
        Only completed refund operations represent recorded successful outcomes.
        Unresolved operations require further verification.
      </Alert>
    </main>
  );
}
