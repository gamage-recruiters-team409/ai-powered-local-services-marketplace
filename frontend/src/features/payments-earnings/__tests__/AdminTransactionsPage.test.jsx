// @vitest-environment jsdom

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";

import AdminTransactionsPage from "../pages/AdminTransactionsPage";

import {
  getAdminTransactions,
  exportAdminTransactions,
  exportAdminReconciliation,
} from "../services/paymentsEarningsApi";

vi.mock("../services/paymentsEarningsApi", () => ({
  getAdminTransactions: vi.fn(),
  exportAdminTransactions: vi.fn(),
  exportAdminReconciliation: vi.fn(),
}));

const TRANSACTION = {
  transactionId: "payment-001",
  bookingId: "booking-001",
  customerId: "customer-001",
  providerId: "provider-001",
  grossAmount: 10000,
  refundedAmount: 0,
  currency: "LKR",
  paymentMethod: "CARD",
  platformCommissionFee: 1000,
  status: "CAPTURED",
  createdAt: "2026-11-25T10:00:00Z",
  paidAt: "2026-11-25T10:05:00Z",
};

const SUMMARY = {
  totalTransactions: 1,
  capturedTransactions: 1,
  grossVolume: 10000,
  refundVolume: 0,
  netVolume: 10000,
  totalPlatformCommissionCaptured: 1000,
  currency: "LKR",
};

function createReport(rows = [TRANSACTION], overrides = {}) {
  return {
    from: "2026-11-01T00:00:00Z",
    to: "2026-12-01T00:00:00Z",
    summary: SUMMARY,
    rows,
    page: 0,
    size: 10,
    totalElements: rows.length,
    totalPages: rows.length ? 1 : 0,
    ...overrides,
  };
}

describe("AdminTransactionsPage", () => {
  beforeEach(() => {
    vi.resetAllMocks();

    // jsdom does not implement the native dialog methods.
    vi.stubGlobal("HTMLDialogElement", window.HTMLDialogElement);

    Object.defineProperty(HTMLDialogElement.prototype, "showModal", {
      configurable: true,
      writable: true,
      value: function () {
        this.setAttribute("open", "");
      },
    });

    Object.defineProperty(HTMLDialogElement.prototype, "close", {
      configurable: true,
      writable: true,
      value: function () {
        this.removeAttribute("open");
      },
    });

    getAdminTransactions.mockResolvedValue(createReport());
  });

  afterEach(() => {
    cleanup();
    vi.restoreAllMocks();

    delete HTMLDialogElement.prototype.showModal;
    delete HTMLDialogElement.prototype.close;

    vi.unstubAllGlobals();
  });

  it("retrieves transactions using bounded default pagination", async () => {
    render(<AdminTransactionsPage />);

    expect(await screen.findByText("payment-001")).toBeTruthy();

    expect(getAdminTransactions).toHaveBeenCalledWith({
      from: expect.any(String),
      to: expect.any(String),
      page: 0,
      size: 10,
    });

    expect(screen.getByText("booking-001")).toBeTruthy();
    expect(screen.getByText("customer-001")).toBeTruthy();
  });

  it("displays the backend financial summary", async () => {
    render(<AdminTransactionsPage />);

    await screen.findByText("payment-001");

    expect(screen.getByText("Total Transactions")).toBeTruthy();
    expect(screen.getByText("Captured Transactions")).toBeTruthy();
    expect(screen.getByText("Gross Payment Volume")).toBeTruthy();
    expect(screen.getByText("Net Payment Volume")).toBeTruthy();
  });

  it("displays a loading status while awaiting transactions", () => {
    getAdminTransactions.mockReturnValue(new Promise(() => {}));

    render(<AdminTransactionsPage />);

    const loadingStatus = screen.getByText("Loading transactions...");

    expect(loadingStatus.getAttribute("role")).toBe("status");
  });

  it("renders an empty report without transaction rows", async () => {
    getAdminTransactions.mockResolvedValue(
      createReport([], {
        summary: {
          ...SUMMARY,
          totalTransactions: 0,
          capturedTransactions: 0,
          grossVolume: 0,
          netVolume: 0,
          totalPlatformCommissionCaptured: 0,
        },
      }),
    );

    render(<AdminTransactionsPage />);

    await screen.findByText("Transaction Records");

    expect(screen.queryByText("payment-001")).toBeNull();

    expect(screen.queryByRole("button", { name: "View Details" })).toBeNull();
  });

  it("supports refreshing after a failed request", async () => {
    getAdminTransactions
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(createReport());

    render(<AdminTransactionsPage />);

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Refresh" }).disabled).toBe(
        false,
      );
    });

    expect(screen.queryByText("payment-001")).toBeNull();

    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));

    expect(await screen.findByText("payment-001")).toBeTruthy();
  });

  it("applies inclusive Sri Lankan calendar date filters", async () => {
    render(<AdminTransactionsPage />);

    await screen.findByText("payment-001");

    fireEvent.change(screen.getByLabelText("Start date"), {
      target: { value: "2026-11-01" },
    });

    fireEvent.change(screen.getByLabelText("End date"), {
      target: { value: "2026-11-30" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Apply Filters" }));

    await waitFor(() => {
      expect(getAdminTransactions).toHaveBeenLastCalledWith({
        from: "2026-10-31T18:30:00.000Z",
        to: "2026-11-30T18:30:00.000Z",
        page: 0,
        size: 10,
      });
    });
  });

  it("rejects a reversed reporting interval", async () => {
    render(<AdminTransactionsPage />);

    await screen.findByText("payment-001");

    const previousCalls = getAdminTransactions.mock.calls.length;

    fireEvent.change(screen.getByLabelText("Start date"), {
      target: { value: "2026-12-01" },
    });

    fireEvent.change(screen.getByLabelText("End date"), {
      target: { value: "2026-11-01" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Apply Filters" }));

    expect(getAdminTransactions).toHaveBeenCalledTimes(previousCalls);
  });

  it("rejects a report with an unsupported summary currency", async () => {
    getAdminTransactions.mockResolvedValue(
      createReport([TRANSACTION], {
        summary: {
          ...SUMMARY,
          currency: "USD",
        },
      }),
    );

    render(<AdminTransactionsPage />);

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Refresh" }).disabled).toBe(
        false,
      );
    });

    expect(screen.queryByText("payment-001")).toBeNull();
  });

  it("rejects a response for a different page", async () => {
    getAdminTransactions.mockResolvedValue(
      createReport([TRANSACTION], { page: 5 }),
    );

    render(<AdminTransactionsPage />);

    await waitFor(() => {
      expect(screen.getByRole("button", { name: "Refresh" }).disabled).toBe(
        false,
      );
    });

    expect(screen.queryByText("payment-001")).toBeNull();
  });

  it("opens read-only transaction details", async () => {
    render(<AdminTransactionsPage />);

    fireEvent.click(
      await screen.findByRole("button", {
        name: "View Details",
      }),
    );

    expect(await screen.findByText("Transaction Details")).toBeTruthy();

    expect(screen.getByText("provider-001")).toBeTruthy();

    expect(
      screen.queryByRole("button", {
        name: /capture payment|approve payment|execute refund/i,
      }),
    ).toBeNull();
  });

  it.each([
    "INITIATED",
    "AUTHORIZED",
    "CAPTURED",
    "RELEASED",
    "REFUND_PENDING",
    "PARTIALLY_REFUNDED",
    "REFUNDED",
    "FAILED",
  ])("renders a transaction with persisted status %s", async (status) => {
    getAdminTransactions.mockResolvedValue(
      createReport([
        {
          ...TRANSACTION,
          status,
          paidAt: ["INITIATED", "AUTHORIZED", "FAILED"].includes(status)
            ? null
            : TRANSACTION.paidAt,
          refundedAmount:
            status === "REFUNDED"
              ? 10000
              : status === "PARTIALLY_REFUNDED"
                ? 2500
                : 0,
        },
      ]),
    );

    render(<AdminTransactionsPage />);

    expect(await screen.findByText("payment-001")).toBeTruthy();

    expect(screen.getByRole("button", { name: "View Details" })).toBeTruthy();
  });

  async function openExportModal() {
    render(<AdminTransactionsPage />);

    await screen.findByText("payment-001");

    fireEvent.click(
      screen.getByRole("button", {
        name: "Export Reconciliation",
      }),
    );

    await screen.findByLabelText("Export start date");
  }

  it("opens reconciliation export with all three record types", async () => {
    await openExportModal();

    expect(screen.getByText("Payment transactions")).toBeTruthy();
    expect(screen.getByText("Refund operations")).toBeTruthy();
    expect(screen.getByText("Provider payouts")).toBeTruthy();

    expect(screen.getByLabelText("Export start date").value)
      .toBe(screen.getByLabelText("Start date").value);

    expect(screen.getByLabelText("Export end date").value)
      .toBe(screen.getByLabelText("End date").value);
  });

  it("cancels reconciliation export without an API request", async () => {
    await openExportModal();

    fireEvent.click(screen.getByRole("button", { name: "Cancel" }));

    expect(screen.queryByLabelText("Export start date")).toBeNull();
    expect(exportAdminReconciliation).not.toHaveBeenCalled();
  });

  it("rejects a reversed reconciliation date range", async () => {
    await openExportModal();

    fireEvent.change(screen.getByLabelText("Export start date"), {
      target: { value: "2026-12-01" },
    });

    fireEvent.change(screen.getByLabelText("Export end date"), {
      target: { value: "2026-11-01" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Download ZIP" }));

    expect(screen.getByText("Select a valid date range.")).toBeTruthy();
    expect(exportAdminReconciliation).not.toHaveBeenCalled();
  });

  it("exports the selected dates and handles API failures", async () => {
    exportAdminReconciliation.mockRejectedValueOnce(
      new Error("Export unavailable"),
    );

    await openExportModal();

    fireEvent.change(screen.getByLabelText("Export start date"), {
      target: { value: "2026-11-01" },
    });

    fireEvent.change(screen.getByLabelText("Export end date"), {
      target: { value: "2026-11-30" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Download ZIP" }));

    expect(await screen.findByText(
      "Unable to export reconciliation records. Please try again.",
    )).toBeTruthy();

    expect(exportAdminReconciliation).toHaveBeenCalledExactlyOnceWith({
      from: "2026-10-31T18:30:00.000Z",
      to: "2026-11-30T18:30:00.000Z",
    });

    expect(screen.getByLabelText("Export start date")).toBeTruthy();
  });

  it("rejects an unexpected reconciliation response type", async () => {
    exportAdminReconciliation.mockResolvedValueOnce(
      new Blob(["invalid"], { type: "application/json" }),
    );

    await openExportModal();

    fireEvent.click(screen.getByRole("button", { name: "Download ZIP" }));

    expect(await screen.findByText(
      "Unable to export reconciliation records. Please try again.",
    )).toBeTruthy();
  });

  it("prevents duplicate reconciliation requests while exporting", async () => {
    exportAdminReconciliation.mockReturnValue(new Promise(() => {}));

    await openExportModal();

    const button = screen.getByRole("button", { name: "Download ZIP" });

    fireEvent.click(button);
    fireEvent.click(button);

    expect(button.disabled).toBe(true);
    expect(exportAdminReconciliation).toHaveBeenCalledTimes(1);
    expect(screen.getByLabelText("Export start date").disabled).toBe(true);
  });

  it("exports transactions using the applied reporting interval", async () => {
    exportAdminTransactions.mockRejectedValueOnce(
      new Error("Export unavailable"),
    );

    render(<AdminTransactionsPage />);

    await screen.findByText("payment-001");

    const request = getAdminTransactions.mock.calls[0][0];

    fireEvent.click(
      screen.getByRole("button", {
        name: /Export Transactions CSV/i,
      }),
    );

    await waitFor(() => {
      expect(exportAdminTransactions).toHaveBeenCalledExactlyOnceWith({
        from: request.from,
        to: request.to,
      });
    });
  });
});
