// @vitest-environment jsdom

import { beforeEach, describe, expect, it, vi } from "vitest";

import {
  act,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";

import { MemoryRouter } from "react-router-dom";

import ProviderPayoutHistoryPage from "../pages/ProviderPayoutHistoryPage";
import { useAuth } from "../../auth/hooks/useAuth";
import { getFilteredProviderPayoutHistory } from "../services/paymentsEarningsApi";

vi.mock("../../auth/hooks/useAuth");

vi.mock("../services/paymentsEarningsApi", () => ({
  getFilteredProviderPayoutHistory: vi.fn(),
}));

vi.mock("../../../shared/layouts/provider/ProviderPage", () => ({
  ProviderPage: ({ title, subtitle, children }) => (
    <main>
      <h1>{title}</h1>
      <p>{subtitle}</p>
      {children}
    </main>
  ),
}));

const PROVIDER = {
  id: "provider-user-001",
  role: "PROVIDER",
};

const HISTORY_PATH = "/provider/earnings/payout-history";

function createPayout(overrides = {}) {
  return {
    id: "payout-001",
    currency: "LKR",
    amount: 7500.5,
    status: "PAID",
    createdAt: "2026-11-20T08:00:00Z",
    updatedAt: "2026-11-22T09:00:00Z",
    paidAt: "2026-11-22T09:00:00Z",
    ...overrides,
  };
}

function createHistory(overrides = {}) {
  return {
    currency: "LKR",
    summary: {
      totalPaidAmount: 7500.5,
      pendingCount: 0,
      processingCount: 0,
      failedCount: 0,
    },
    content: [createPayout()],
    page: 0,
    size: 10,
    totalElements: 1,
    totalPages: 1,
    ...overrides,
  };
}

function createEmptyHistory(overrides = {}) {
  return createHistory({
    summary: {
      totalPaidAmount: 0,
      pendingCount: 0,
      processingCount: 0,
      failedCount: 0,
    },
    content: [],
    totalElements: 0,
    totalPages: 0,
    ...overrides,
  });
}

function formatMoney(amount) {
  return new Intl.NumberFormat("en-LK", {
    style: "currency",
    currency: "LKR",
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  }).format(amount).replace(/\s+/g, " ").trim();
}

function deferred() {
  let resolve;
  let reject;

  const promise = new Promise((res, rej) => {
    resolve = res;
    reject = rej;
  });

  return { promise, resolve, reject };
}

function pageElement() {
  return (
    <MemoryRouter>
      <ProviderPayoutHistoryPage />
    </MemoryRouter>
  );
}

function renderPage() {
  return render(pageElement());
}

function getSummary() {
  return within(
    screen.getByRole("region", {
      name: "Payout history summary",
    }),
  );
}

function applyFilters() {
  fireEvent.click(
    screen.getByRole("button", {
      name: "Apply Filters",
    }),
  );
}

function clearFilters() {
  const filters = within(
    screen.getByRole("region", {
      name: "Payout history filters",
    }),
  );

  fireEvent.click(
    filters.getByRole("button", {
      name: "Clear Filters",
    }),
  );
}

describe("ProviderPayoutHistoryPage", () => {
  beforeEach(() => {
    vi.resetAllMocks();

    useAuth.mockReturnValue({
      user: PROVIDER,
      isLoading: false,
    });

    getFilteredProviderPayoutHistory.mockResolvedValue(createHistory());
  });

  // Authentication and account isolation

  it("does not request financial data while authentication loads", () => {
    useAuth.mockReturnValue({
      user: null,
      isLoading: true,
    });

    renderPage();

    expect(getFilteredProviderPayoutHistory).not.toHaveBeenCalled();
  });

  it.each([
    null,
    { id: "customer-001", role: "CUSTOMER" },
    { id: "admin-001", role: "FINANCE_ADMIN" },
    { role: "PROVIDER" },
  ])("rejects unauthorized account: %j", (user) => {
    useAuth.mockReturnValue({
      user,
      isLoading: false,
    });

    renderPage();

    expect(
      screen.getByText("An authenticated provider account is required."),
    ).not.toBeNull();

    expect(getFilteredProviderPayoutHistory).not.toHaveBeenCalled();
  });

  it("clears previous financial data when the account changes", async () => {
    const nextRequest = deferred();

    getFilteredProviderPayoutHistory
      .mockResolvedValueOnce(createHistory())
      .mockReturnValueOnce(nextRequest.promise);

    const view = renderPage();

    expect(await screen.findByText("payout-001")).not.toBeNull();

    useAuth.mockReturnValue({
      user: {
        id: "provider-user-002",
        role: "PROVIDER",
      },
      isLoading: false,
    });

    view.rerender(pageElement());

    expect(screen.queryByText("payout-001")).toBeNull();

    expect(screen.getByText("Loading payout history...")).not.toBeNull();

    await act(async () => {
      nextRequest.resolve(
        createHistory({
          content: [createPayout({ id: "payout-002" })],
        }),
      );
    });

    expect(await screen.findByText("payout-002")).not.toBeNull();

    expect(screen.queryByText("payout-001")).toBeNull();
  });

  // Initial rendering and financial summaries

  it("loads history using default pagination and filters", async () => {
    renderPage();

    expect(await screen.findByText("payout-001")).not.toBeNull();

    expect(getFilteredProviderPayoutHistory).toHaveBeenCalledExactlyOnceWith(
      0,
      10,
      {},
    );
  });

  it("renders the verified payout reference, amount and status", async () => {
    renderPage();

    const reference = await screen.findByText("payout-001");

    const row = within(reference.closest("tr"));

    expect(row.getByText(formatMoney(7500.5))).not.toBeNull();

    expect(row.getByText("Paid")).not.toBeNull();

    expect(row.getByText("Manual")).not.toBeNull();

    expect(row.getByText("Not recorded")).not.toBeNull();
  });

  it("uses server summaries rather than calculating totals from visible rows", async () => {
    const records = Array.from({ length: 10 }, (_, index) =>
      createPayout({
        id: `payout-${index + 1}`,
        amount: 1000,
      }),
    );

    getFilteredProviderPayoutHistory.mockResolvedValue(
      createHistory({
        summary: {
          totalPaidAmount: 25000.75,
          pendingCount: 2,
          processingCount: 3,
          failedCount: 1,
        },
        content: records,
        totalElements: 20,
        totalPages: 2,
      }),
    );

    renderPage();

    await screen.findByText("payout-1");

    const summary = getSummary();

    expect(summary.getByText(formatMoney(25000.75))).not.toBeNull();

    expect(summary.getByText("5")).not.toBeNull();

    expect(summary.getByText("1")).not.toBeNull();
  });

  it.each([
    ["PENDING", "In Review"],
    ["PROCESSING", "Processing"],
    ["PAID", "Paid"],
    ["FAILED", "Failed"],
  ])("renders the supported status %s", async (status, label) => {
    getFilteredProviderPayoutHistory.mockResolvedValue(
      createHistory({
        summary: {
          totalPaidAmount: status === "PAID" ? 7500.5 : 0,
          pendingCount: status === "PENDING" ? 1 : 0,
          processingCount: status === "PROCESSING" ? 1 : 0,
          failedCount: status === "FAILED" ? 1 : 0,
        },
        content: [
          createPayout({
            status,
            paidAt: status === "PAID" ? "2026-11-22T09:00:00Z" : null,
          }),
        ],
      }),
    );

    renderPage();

    const reference = await screen.findByText("payout-001");

    expect(
      within(reference.closest("tr")).getByText(label),
    ).not.toBeNull();
  });

  it("links to the statement using the encoded payout reference", async () => {
    const payoutId = "payout/001?ref=2";

    getFilteredProviderPayoutHistory.mockResolvedValue(
      createHistory({
        content: [createPayout({ id: payoutId })],
      }),
    );

    renderPage();

    const link = await screen.findByRole("link", {
      name: `View statement for payout ${payoutId}`,
    });

    expect(link.getAttribute("href")).toBe(
      `${HISTORY_PATH}/${encodeURIComponent(payoutId)}/statement`,
    );
  });

  // Loading, empty and error states

  it("does not display fabricated zero balances while loading", () => {
    const request = deferred();

    getFilteredProviderPayoutHistory.mockReturnValue(request.promise);

    renderPage();

    expect(screen.getByText("Loading payout history...")).not.toBeNull();

    expect(getSummary().getAllByText("Loading...")).toHaveLength(3);

    expect(getSummary().queryByText(formatMoney(0))).toBeNull();
  });

  it("renders the verified empty history state", async () => {
    getFilteredProviderPayoutHistory.mockResolvedValue(createEmptyHistory());

    renderPage();

    expect(await screen.findByText("No payouts yet")).not.toBeNull();

    expect(getSummary().getByText(formatMoney(0))).not.toBeNull();

    expect(
      screen.getAllByRole("link", {
        name: "Back to Earnings Dashboard",
      }),
    ).toHaveLength(2);
  });

  it("renders a separate empty state for filtered results", async () => {
    getFilteredProviderPayoutHistory
      .mockResolvedValueOnce(createHistory())
      .mockResolvedValueOnce(createEmptyHistory());

    renderPage();

    await screen.findByText("payout-001");

    fireEvent.change(screen.getByLabelText("Search"), {
      target: { value: "missing-reference" },
    });

    applyFilters();

    expect(await screen.findByText("No matching payouts")).not.toBeNull();

    expect(screen.queryByText("No payouts yet")).toBeNull();
  });

  it("shows unavailable summaries after an API failure and supports retry", async () => {
    getFilteredProviderPayoutHistory
      .mockRejectedValueOnce(new Error("Network unavailable"))
      .mockResolvedValueOnce(createHistory());

    renderPage();

    expect(
      await screen.findByText(
        "Unable to load payout history. Please try again.",
      ),
    ).not.toBeNull();

    expect(getSummary().getAllByText("Unavailable")).toHaveLength(3);

    fireEvent.click(
      screen.getByRole("button", {
        name: "Retry",
      }),
    );

    expect(await screen.findByText("payout-001")).not.toBeNull();

    expect(getFilteredProviderPayoutHistory).toHaveBeenCalledTimes(2);
  });

  // Search and filter behavior

  it("does not request history until draft filters are applied", async () => {
    renderPage();

    await screen.findByText("payout-001");

    fireEvent.change(screen.getByLabelText("Search"), {
      target: { value: "  payout-001  " },
    });

    fireEvent.change(screen.getByLabelText("Status"), {
      target: { value: "PAID" },
    });

    expect(getFilteredProviderPayoutHistory).toHaveBeenCalledTimes(1);

    applyFilters();

    await waitFor(() => {
      expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(0, 10, {
        search: "payout-001",
        status: "PAID",
      });
    });
  });

  it("clears draft and applied filters", async () => {
    renderPage();

    await screen.findByText("payout-001");

    fireEvent.change(screen.getByLabelText("Search"), {
      target: { value: "payout-001" },
    });

    fireEvent.change(screen.getByLabelText("Status"), {
      target: { value: "PAID" },
    });

    applyFilters();

    await waitFor(() => {
      expect(getFilteredProviderPayoutHistory).toHaveBeenCalledTimes(2);
    });

    clearFilters();

    await waitFor(() => {
      expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(
        0,
        10,
        {},
      );
    });

    expect(screen.getByLabelText("Search").value).toBe("");

    expect(screen.getByLabelText("Status").value).toBe("");

    expect(screen.getByLabelText("Date range").value).toBe("");
  });

  it("converts custom dates into inclusive Sri Lanka calendar boundaries", async () => {
    renderPage();

    await screen.findByText("payout-001");

    fireEvent.change(screen.getByLabelText("Date range"), {
      target: { value: "CUSTOM" },
    });

    fireEvent.change(screen.getByLabelText(/^From date\s*\*?$/i), {
      target: { value: "2026-11-20" },
    });

    fireEvent.change(screen.getByLabelText(/^To date\s*\*?$/i), {
      target: { value: "2026-11-22" },
    });

    applyFilters();

    await waitFor(() => {
      expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(0, 10, {
        from: "2026-11-19T18:30:00.000Z",
        to: "2026-11-22T18:30:00.000Z",
      });
    });
  });

  it("rejects reversed custom date ranges", async () => {
    renderPage();

    await screen.findByText("payout-001");

    fireEvent.change(screen.getByLabelText("Date range"), {
      target: { value: "CUSTOM" },
    });

    fireEvent.change(screen.getByLabelText(/^From date\s*\*?$/i), {
      target: { value: "2026-11-25" },
    });

    fireEvent.change(screen.getByLabelText(/^To date\s*\*?$/i), {
      target: { value: "2026-11-20" },
    });

    const form = screen
      .getByRole("button", {
        name: "Apply Filters",
      })
      .closest("form");

    fireEvent.submit(form);

    expect(
      screen.getByText("Start date must not be after the end date."),
    ).not.toBeNull();

    expect(getFilteredProviderPayoutHistory).toHaveBeenCalledTimes(1);
  });

  it.each([
    ["LAST_7_DAYS", "2026-11-25T18:30:00.000Z"],
    ["LAST_30_DAYS", "2026-11-02T18:30:00.000Z"],
    ["THIS_MONTH", "2026-11-30T18:30:00.000Z"],
  ])("uses Sri Lanka calendar boundaries for %s", async (dateRange, from) => {
    vi.useFakeTimers({
      toFake: ["Date"],
    });

    try {
      // UTC December 1, but already December 2 in Sri Lanka.
      vi.setSystemTime(new Date("2026-12-01T20:00:00Z"));

      renderPage();

      await screen.findByText("payout-001");

      fireEvent.change(screen.getByLabelText("Date range"), {
        target: { value: dateRange },
      });

      applyFilters();

      await waitFor(() => {
        expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(
          0,
          10,
          {
            from,
            to: "2026-12-02T18:30:00.000Z",
          },
        );
      });
    } finally {
      vi.useRealTimers();
    }
  });

  // Server pagination

  it("requests the next backend page and resets pagination when filters change", async () => {
    const firstPage = createHistory({
      summary: {
        totalPaidAmount: 82505.5,
        pendingCount: 0,
        processingCount: 0,
        failedCount: 0,
      },
      content: Array.from({ length: 10 }, (_, index) =>
        createPayout({
          id: `payout-${index + 1}`,
        }),
      ),
      totalElements: 11,
      totalPages: 2,
    });

    const secondPage = {
      ...firstPage,
      page: 1,
      content: [createPayout({ id: "payout-11" })],
    };

    getFilteredProviderPayoutHistory
      .mockResolvedValueOnce(firstPage)
      .mockResolvedValueOnce(secondPage)
      .mockResolvedValueOnce(createHistory());

    renderPage();

    await screen.findByText("payout-1");

    fireEvent.click(
      screen.getByRole("button", {
        name: "Go to next page",
      }),
    );

    expect(await screen.findByText("payout-11")).not.toBeNull();

    expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(
      1,
      10,
      {},
    );

    fireEvent.change(screen.getByLabelText("Search"), {
      target: { value: "payout-001" },
    });

    applyFilters();

    await waitFor(() => {
      expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(0, 10, {
        search: "payout-001",
      });
    });
  });

  it("recovers when the requested page no longer exists", async () => {
    const firstPage = createHistory({
      content: Array.from({ length: 10 }, (_, index) =>
        createPayout({
          id: `payout-${index + 1}`,
        }),
      ),
      totalElements: 11,
      totalPages: 2,
    });

    const removedPage = createHistory({
      page: 1,
      content: [],
      totalElements: 1,
      totalPages: 1,
    });

    getFilteredProviderPayoutHistory
      .mockResolvedValueOnce(firstPage)
      .mockResolvedValueOnce(removedPage)
      .mockResolvedValueOnce(createHistory());

    renderPage();

    await screen.findByText("payout-1");

    fireEvent.click(
      screen.getByRole("button", {
        name: "Go to next page",
      }),
    );

    expect(await screen.findByText("payout-001")).not.toBeNull();

    expect(getFilteredProviderPayoutHistory).toHaveBeenCalledTimes(3);

    expect(getFilteredProviderPayoutHistory).toHaveBeenLastCalledWith(
      0,
      10,
      {},
    );
  });

  // Stale request protection

  it("ignores an older response after newer filters are applied", async () => {
    const oldRequest = deferred();
    const newRequest = deferred();

    getFilteredProviderPayoutHistory
      .mockReturnValueOnce(oldRequest.promise)
      .mockReturnValueOnce(newRequest.promise);

    renderPage();

    fireEvent.change(screen.getByLabelText("Search"), {
      target: { value: "new-payout" },
    });

    applyFilters();

    await act(async () => {
      newRequest.resolve(
        createHistory({
          content: [createPayout({ id: "new-payout" })],
        }),
      );
    });

    expect(await screen.findByText("new-payout")).not.toBeNull();

    await act(async () => {
      oldRequest.resolve(
        createHistory({
          content: [createPayout({ id: "old-payout" })],
        }),
      );
    });

    expect(screen.queryByText("old-payout")).toBeNull();

    expect(screen.getByText("new-payout")).not.toBeNull();
  });

  // Financial response integrity

  it.each([
    ["missing response", null],
    ["unsupported currency", createHistory({ currency: "USD" })],
    ["missing summary", createHistory({ summary: null })],
    [
      "invalid paid amount",
      createHistory({
        summary: {
          totalPaidAmount: -100,
          pendingCount: 0,
          processingCount: 0,
          failedCount: 0,
        },
      }),
    ],
    [
      "boolean paid amount",
      createHistory({
        summary: {
          totalPaidAmount: true,
          pendingCount: 0,
          processingCount: 0,
          failedCount: 0,
        },
      }),
    ],
    [
      "invalid status count",
      createHistory({
        summary: {
          totalPaidAmount: 0,
          pendingCount: -1,
          processingCount: 0,
          failedCount: 0,
        },
      }),
    ],
    [
      "inconsistent summary counts",
      createHistory({
        summary: {
          totalPaidAmount: 0,
          pendingCount: 2,
          processingCount: 1,
          failedCount: 1,
        },
      }),
    ],
    ["incorrect page", createHistory({ page: 2 })],
    ["incorrect page size", createHistory({ size: 20 })],
    ["incorrect total pages", createHistory({ totalPages: 3 })],
    ["missing content", createHistory({ content: null })],
    ["inconsistent record count", createHistory({ content: [] })],
    [
      "invalid payout status",
      createHistory({
        content: [createPayout({ status: "UNKNOWN" })],
      }),
    ],
    [
      "invalid payout amount",
      createHistory({
        content: [createPayout({ amount: -5000 })],
      }),
    ],
    [
      "invalid payout date",
      createHistory({
        content: [createPayout({ createdAt: "invalid" })],
      }),
    ],
    [
      "missing payout reference",
      createHistory({
        content: [createPayout({ id: "" })],
      }),
    ],
    [
      "currency mismatch",
      createHistory({
        content: [createPayout({ currency: "USD" })],
      }),
    ],
    [
      "duplicate payout references",
      createHistory({
        content: [createPayout(), createPayout()],
        totalElements: 2,
      }),
    ],
  ])("rejects malformed history: %s", async (_, response) => {
    getFilteredProviderPayoutHistory.mockResolvedValue(response);

    renderPage();

    expect(
      await screen.findByText(
        "Unable to load payout history. Please try again.",
      ),
    ).not.toBeNull();

    expect(getSummary().getAllByText("Unavailable")).toHaveLength(3);

    expect(screen.queryByText("payout-001")).toBeNull();
  });
});
