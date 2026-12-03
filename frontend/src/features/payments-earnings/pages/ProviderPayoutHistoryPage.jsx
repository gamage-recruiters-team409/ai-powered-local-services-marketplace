import { useEffect, useState } from "react";
import { Link } from "react-router-dom";

import { ProviderPage } from "../../../shared/layouts/provider/ProviderPage";
import Button from "../../../shared/components/forms/Button";
import Input from "../../../shared/components/forms/Input";
import Select from "../../../shared/components/forms/Select";
import Badge from "../../../shared/components/forms/Badge";
import DataTable from "../../../shared/components/forms/DataTable";
import Pagination from "../../../shared/components/forms/Pagination";
import Alert from "../../../shared/components/feedback/Alert";
import PageLoader from "../../../shared/components/feedback/PageLoader";

import { useAuth } from "../../auth/hooks/useAuth";
import { getFilteredProviderPayoutHistory } from "../services/paymentsEarningsApi";

import styles from "./ProviderPayoutHistoryPage.module.css";

const PAGE_SIZE = 10;
const EARNINGS_PATH = "/provider/earnings";
const HISTORY_PATH = "/provider/earnings/payout-history";
const TIME_ZONE = "Asia/Colombo";

const EMPTY_FILTERS = {
  search: "",
  dateRange: "",
  status: "",
  fromDate: "",
  toDate: "",
};

const STATUS_OPTIONS = [
  { value: "", label: "All statuses" },
  { value: "PENDING", label: "In Review" },
  { value: "PROCESSING", label: "Processing" },
  { value: "PAID", label: "Paid" },
  { value: "FAILED", label: "Failed" },
];

const DATE_OPTIONS = [
  { value: "", label: "All dates" },
  { value: "LAST_7_DAYS", label: "Last 7 days" },
  { value: "LAST_30_DAYS", label: "Last 30 days" },
  { value: "THIS_MONTH", label: "This month" },
  { value: "CUSTOM", label: "Custom date range" },
];

const STATUS_DISPLAY = {
  PENDING: { label: "In Review", variant: "warning" },
  PROCESSING: { label: "Processing", variant: "info" },
  PAID: { label: "Paid", variant: "success" },
  FAILED: { label: "Failed", variant: "error" },
};

/**
 * Validates monetary values without coercing missing data,
 * booleans or arbitrary objects into financial amounts.
 */
function isMoney(value) {
  return (
    (typeof value === "number" ||
      (typeof value === "string" && /^\d+(?:\.\d{1,2})?$/.test(value))) &&
    Number.isFinite(Number(value)) &&
    Number(value) >= 0
  );
}

function isCount(value) {
  return Number.isSafeInteger(value) && value >= 0;
}

function formatMoney(value, currency) {
  if (!isMoney(value) || currency !== "LKR") {
    return "Unavailable";
  }

  return new Intl.NumberFormat("en-LK", {
    style: "currency",
    currency,
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(Number(value));
}

function formatDate(value) {
  if (!value) return "Unavailable";

  const date = new Date(value);

  if (Number.isNaN(date.getTime())) {
    return "Unavailable";
  }

  return new Intl.DateTimeFormat("en-LK", {
    timeZone: TIME_ZONE,
    year: "numeric",
    month: "short",
    day: "numeric",
  }).format(date);
}

/**
 * Returns today's calendar date in Sri Lanka,
 * independently of the browser's local timezone.
 */
function getSriLankaDate() {
  const parts = new Intl.DateTimeFormat("en-GB", {
    timeZone: TIME_ZONE,
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
  }).formatToParts(new Date());

  const getPart = (type) => parts.find((part) => part.type === type)?.value;

  return `${getPart("year")}-${getPart("month")}-${getPart("day")}`;
}

function isCalendarDate(value) {
  if (typeof value !== "string" || !/^\d{4}-\d{2}-\d{2}$/.test(value)) {
    return false;
  }

  const date = new Date(`${value}T00:00:00Z`);

  return (
    !Number.isNaN(date.getTime()) && date.toISOString().slice(0, 10) === value
  );
}

/**
 * Performs calendar-day arithmetic without browser timezone
 * or daylight-saving-time dependencies.
 */
function shiftCalendarDate(value, days) {
  const date = new Date(`${value}T00:00:00Z`);

  date.setUTCDate(date.getUTCDate() + days);

  return date.toISOString().slice(0, 10);
}

/**
 * Converts a Sri Lankan calendar date into a UTC instant.
 */
function toSriLankaMidnight(value) {
  return new Date(`${value}T00:00:00+05:30`).toISOString();
}

/**
 * Converts UI filters into the backend's inclusive-from,
 * exclusive-to date contract.
 */
function buildApiFilters(filters) {
  const result = {};

  const search = filters.search.trim();

  if (search.length > 128) {
    throw new Error("Payout reference must not exceed 128 characters.");
  }

  if (search) {
    result.search = search;
  }

  if (filters.status) {
    if (!Object.hasOwn(STATUS_DISPLAY, filters.status)) {
      throw new Error("Select a valid payout status.");
    }

    result.status = filters.status;
  }

  if (!filters.dateRange) {
    return result;
  }

  const today = getSriLankaDate();

  let fromDate;
  let toDate = today;

  switch (filters.dateRange) {
    case "LAST_7_DAYS":
      fromDate = shiftCalendarDate(today, -6);
      break;

    case "LAST_30_DAYS":
      fromDate = shiftCalendarDate(today, -29);
      break;

    case "THIS_MONTH":
      fromDate = `${today.slice(0, 7)}-01`;
      break;

    case "CUSTOM":
      fromDate = filters.fromDate;
      toDate = filters.toDate;

      if (!isCalendarDate(fromDate) || !isCalendarDate(toDate)) {
        throw new Error("Select valid start and end dates.");
      }

      if (fromDate > toDate) {
        throw new Error("Start date must not be after the end date.");
      }

      break;

    default:
      throw new Error("Select a valid date range.");
  }

  result.from = toSriLankaMidnight(fromDate);

  // Include the entire selected end date.
  result.to = toSriLankaMidnight(shiftCalendarDate(toDate, 1));

  return result;
}

/**
 * Rejects malformed financial history responses rather than
 * displaying incomplete or fabricated financial summaries.
 */
function isValidHistory(data, requestedPage) {
  if (
    !data ||
    data.currency !== "LKR" ||
    !data.summary ||
    !Array.isArray(data.content) ||
    data.page !== requestedPage ||
    data.size !== PAGE_SIZE ||
    !isCount(data.totalElements) ||
    !isCount(data.totalPages) ||
    data.content.length > PAGE_SIZE
  ) {
    return false;
  }

  const summary = data.summary;

  if (
    !isMoney(summary.totalPaidAmount) ||
    !isCount(summary.pendingCount) ||
    !isCount(summary.processingCount) ||
    !isCount(summary.failedCount)
  ) {
    return false;
  }

  const activeCount = summary.pendingCount + summary.processingCount;

  const nonPaidCount = activeCount + summary.failedCount;

  if (
    !isCount(activeCount) ||
    !isCount(nonPaidCount) ||
    nonPaidCount > data.totalElements ||
    data.totalPages !== Math.ceil(data.totalElements / PAGE_SIZE)
  ) {
    return false;
  }

  const expectedLength = Math.min(
    PAGE_SIZE,
    Math.max(0, data.totalElements - requestedPage * PAGE_SIZE),
  );

  if (data.content.length !== expectedLength) {
    return false;
  }

  const ids = new Set();

  return data.content.every((row) => {
    if (
      !row ||
      typeof row.id !== "string" ||
      !row.id.trim() ||
      ids.has(row.id) ||
      row.currency !== data.currency ||
      !isMoney(row.amount) ||
      Number(row.amount) <= 0 ||
      !Object.hasOwn(STATUS_DISPLAY, row.status) ||
      typeof row.createdAt !== "string" ||
      Number.isNaN(new Date(row.createdAt).getTime())
    ) {
      return false;
    }

    ids.add(row.id);

    return true;
  });
}

function PayoutStatusBadge({ status }) {
  const display = STATUS_DISPLAY[status];

  if (!display) {
    return <Badge variant="neutral">Unavailable</Badge>;
  }

  return <Badge variant={display.variant}>{display.label}</Badge>;
}

const columns = [
  {
    key: "id",
    header: "Payout Reference",
    render: (value) => <span className={styles.reference}>{value}</span>,
  },
  {
    key: "createdAt",
    header: "Requested Date",
    render: (value) => formatDate(value),
  },
  {
    key: "payoutType",
    header: "Payout Type",
    // The current backend supports manual payouts only.
    render: () => "Manual",
  },
  {
    key: "amount",
    header: "Amount",
    render: (value, row) => (
      <strong className={styles.amount}>
        {formatMoney(value, row.currency)}
      </strong>
    ),
  },
  {
    key: "destination",
    header: "Destination",
    // Historical bank destination snapshots are not available.
    render: () => <span className={styles.muted}>Not recorded</span>,
  },
  {
    key: "status",
    header: "Payout Status",
    render: (value) => <PayoutStatusBadge status={value} />,
  },
  {
    key: "statement",
    header: "Action",
    render: (_, row) => (
      <Link
        className={styles.statementLink}
        to={`${HISTORY_PATH}/${encodeURIComponent(row.id)}/statement`}
        aria-label={`View statement for payout ${row.id}`}
      >
        View Statement
      </Link>
    ),
  },
];

function SummaryCard({ title, value, variant = "default" }) {
  return (
    <article
      className={[styles.summaryCard, styles[variant]]
        .filter(Boolean)
        .join(" ")}
    >
      <h2 className={styles.summaryLabel}>{title}</h2>

      <p className={styles.summaryValue}>{value}</p>
    </article>
  );
}

function HistorySummary({ history, loading }) {
  const summary = history?.summary;

  const unavailable = loading ? "Loading..." : "Unavailable";

  return (
    <section
      className={styles.summaryGrid}
      aria-label="Payout history summary"
      aria-busy={loading}
    >
      <SummaryCard
        title="Total Paid (Selected Period)"
        value={
          summary
            ? formatMoney(summary.totalPaidAmount, history.currency)
            : unavailable
        }
        variant="paidCard"
      />

      <SummaryCard
        title="In Review / Processing"
        value={
          summary ? summary.pendingCount + summary.processingCount : unavailable
        }
        variant="processingCard"
      />

      <SummaryCard
        title="Failed Payouts"
        value={summary ? summary.failedCount : unavailable}
        variant="failedCard"
      />
    </section>
  );
}

function HistoryEmptyState({ filtered, onClear }) {
  return (
    <div className={styles.emptyState}>
      <svg
        width="48"
        height="48"
        viewBox="0 0 24 24"
        fill="none"
        stroke="currentColor"
        strokeWidth="1.4"
        strokeLinecap="round"
        strokeLinejoin="round"
        aria-hidden="true"
        className={styles.emptyIcon}
      >
        <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z" />
        <path d="M14 2v6h6M8 13h8M8 17h8" />
      </svg>

      <h3>{filtered ? "No matching payouts" : "No payouts yet"}</h3>

      <p>
        {filtered
          ? "Try changing or clearing your filters."
          : "Your payout history will appear here once payouts are requested."}
      </p>

      {filtered ? (
        <Button type="button" variant="secondary" onClick={onClear}>
          Clear Filters
        </Button>
      ) : (
        <Link to={EARNINGS_PATH} className={styles.primaryLink}>
          Back to Earnings Dashboard
        </Link>
      )}
    </div>
  );
}

/**
 * Protects provider-only financial information and remounts
 * the content when the authenticated account changes.
 */
export default function ProviderPayoutHistoryPage() {
  const { user, isLoading } = useAuth();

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

  return <PayoutHistoryContent key={user.id} />;
}

function PayoutHistoryContent() {
  const [draft, setDraft] = useState({
    ...EMPTY_FILTERS,
  });

  const [query, setQuery] = useState({
    page: 0,
    filters: {},
    revision: 0,
  });

  const [result, setResult] = useState(null);
  const [filterError, setFilterError] = useState("");

  // Results are associated with the exact query that produced them.
  const currentResult = result?.query === query ? result : null;

  const loading = currentResult === null;
  const history = currentResult?.data ?? null;
  const error = currentResult?.error ?? "";

  const filtered = Object.keys(query.filters).length > 0;

  useEffect(() => {
    let active = true;

    async function loadHistory() {
      try {
        const data = await getFilteredProviderPayoutHistory(
          query.page,
          PAGE_SIZE,
          query.filters,
        );

        if (!active) return;

        if (!isValidHistory(data, query.page)) {
          throw new Error("Invalid payout history response");
        }

        // Recover if records changed and the page no longer exists.
        const lastPage = Math.max(0, data.totalPages - 1);

        if (query.page > lastPage) {
          setQuery((previous) =>
            previous === query ? { ...previous, page: lastPage } : previous,
          );

          return;
        }

        setResult({
          query,
          data,
          error: "",
        });
      } catch {
        if (active) {
          setResult({
            query,
            data: null,
            error: "Unable to load payout history. Please try again.",
          });
        }
      }
    }

    loadHistory();

    return () => {
      active = false;
    };
  }, [query]);

  function updateDraft(field, value) {
    setDraft((previous) => ({
      ...previous,
      [field]: value,
    }));

    setFilterError("");
  }

  function applyFilters(event) {
    event.preventDefault();

    try {
      const filters = buildApiFilters(draft);

      setFilterError("");

      setQuery((previous) => ({
        page: 0,
        filters,
        revision: previous.revision + 1,
      }));
    } catch (exception) {
      setFilterError(exception.message || "Select valid payout filters.");
    }
  }

  function clearFilters() {
    setDraft({ ...EMPTY_FILTERS });
    setFilterError("");

    setQuery((previous) => ({
      page: 0,
      filters: {},
      revision: previous.revision + 1,
    }));
  }

  function retryHistory() {
    setQuery((previous) => ({
      ...previous,
      revision: previous.revision + 1,
    }));
  }

  function changePage(nextPage) {
    setQuery((previous) => ({
      ...previous,
      page: nextPage - 1,
    }));
  }

  const firstRecord =
    history?.content.length > 0 ? query.page * PAGE_SIZE + 1 : 0;

  const lastRecord =
    history?.content.length > 0 ? firstRecord + history.content.length - 1 : 0;

  return (
    <ProviderPage
      title="Payout History"
      subtitle="View the history and status of your payouts."
      showBack={false}
      plain
    >
      <div className={styles.container}>
        <div className={styles.toolbar}>
          <nav className={styles.breadcrumb} aria-label="Breadcrumb">
            <Link to={EARNINGS_PATH}>Earnings Dashboard</Link>

            <span aria-hidden="true">/</span>
            <span>Payouts</span>
            <span aria-hidden="true">/</span>

            <span aria-current="page">Payout History</span>
          </nav>

          <Link to={EARNINGS_PATH} className={styles.backLink}>
            Back to Earnings Dashboard
          </Link>
        </div>

        <HistorySummary history={history} loading={loading} />

        <section
          className={styles.filterPanel}
          aria-label="Payout history filters"
        >
          <form onSubmit={applyFilters} className={styles.filterForm}>
            <div className={styles.filterGrid}>
              <Input
                label="Search"
                type="search"
                placeholder="Search by payout reference"
                value={draft.search}
                maxLength={128}
                onChange={(event) => updateDraft("search", event.target.value)}
              />

              <Select
                label="Date range"
                options={DATE_OPTIONS}
                value={draft.dateRange}
                onChange={(event) =>
                  updateDraft("dateRange", event.target.value)
                }
              />

              <Select
                label="Status"
                options={STATUS_OPTIONS}
                value={draft.status}
                onChange={(event) => updateDraft("status", event.target.value)}
              />
            </div>

            {draft.dateRange === "CUSTOM" && (
              <div className={styles.dateGrid}>
                <Input
                  label="From date"
                  type="date"
                  value={draft.fromDate}
                  required
                  onChange={(event) =>
                    updateDraft("fromDate", event.target.value)
                  }
                />

                <Input
                  label="To date"
                  type="date"
                  value={draft.toDate}
                  min={draft.fromDate || undefined}
                  required
                  onChange={(event) =>
                    updateDraft("toDate", event.target.value)
                  }
                />
              </div>
            )}

            {filterError && <Alert variant="error">{filterError}</Alert>}

            <div className={styles.filterActions}>
              <Button type="button" variant="secondary" onClick={clearFilters}>
                Clear Filters
              </Button>

              <Button type="submit">Apply Filters</Button>
            </div>
          </form>
        </section>

        <section className={styles.historyPanel} aria-label="Payout records">
          <div className={styles.sectionHeader}>
            <h2>Payout Records</h2>

            {history && (
              <span className={styles.recordCount}>
                {history.totalElements} records
              </span>
            )}
          </div>

          <DataTable
            columns={columns}
            data={history?.content ?? []}
            getRowId={(row) => row.id}
            loading={loading}
            loadingContent="Loading payout history..."
            error={error || undefined}
            errorContent={
              <div className={styles.errorState}>
                <p>{error}</p>

                <Button
                  type="button"
                  variant="secondary"
                  onClick={retryHistory}
                >
                  Retry
                </Button>
              </div>
            }
            emptyContent={
              <HistoryEmptyState filtered={filtered} onClear={clearFilters} />
            }
          />

          {history && history.totalElements > 0 && (
            <div className={styles.paginationRow}>
              <span className={styles.recordCount}>
                Showing {firstRecord}–{lastRecord} of {history.totalElements}{" "}
                payouts
              </span>

              {history.totalPages > 1 && (
                <Pagination
                  currentPage={query.page + 1}
                  totalPages={history.totalPages}
                  onPageChange={changePage}
                  disabled={loading}
                />
              )}
            </div>
          )}
        </section>

        <p className={styles.historyNote}>
          Historical bank destination details are not available for payout
          records. Dates are displayed in Sri Lanka time.
        </p>
      </div>
    </ProviderPage>
  );
}
