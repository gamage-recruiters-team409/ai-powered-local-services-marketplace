// @vitest-environment jsdom

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
  within,
} from "@testing-library/react";

import { MemoryRouter, Route, Routes, Link } from "react-router-dom";

import ProviderPayoutStatementPage from "../pages/ProviderPayoutStatementPage";
import { useAuth } from "../../auth/hooks/useAuth";

import {
  getProviderPayoutStatement,
  downloadProviderPayoutStatement,
} from "../services/paymentsEarningsApi";

vi.mock("../../auth/hooks/useAuth");

vi.mock("../services/paymentsEarningsApi", () => ({
  getProviderPayoutStatement: vi.fn(),
  downloadProviderPayoutStatement: vi.fn(),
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

const PAYOUT_ID = "payout-001";

const HISTORY_PATH = "/provider/earnings/payout-history";

const STATEMENT_PATH = `${HISTORY_PATH}/:payoutId/statement`;

function createStatement(overrides = {}) {
  return {
    payoutId: PAYOUT_ID,
    providerId: "provider-profile-001",
    payoutType: "MANUAL",
    currency: "LKR",
    status: "PAID",
    requestedAt: "2026-11-20T08:00:00Z",
    updatedAt: "2026-11-22T09:00:00Z",
    paidAt: "2026-11-22T09:00:00Z",
    allocations: [
      {
        bookingId: "booking-001",
        paymentId: "payment-001",
        allocatedAmount: 2500.1,
      },
      {
        bookingId: "booking-002",
        paymentId: "payment-002",
        allocatedAmount: 5000.4,
      },
    ],
    totalAllocatedAmount: 7500.5,
    requestedAmount: 7500.5,
    paidAmount: 7500.5,
    downloadAvailable: true,
    ...overrides,
  };
}

function createNonPaidStatement(status, overrides = {}) {
  return createStatement({
    status,
    paidAt: null,
    paidAmount: status === "FAILED" ? 0 : null,
    downloadAvailable: false,
    ...overrides,
  });
}

function formatMoney(amount) {
  return new Intl.NumberFormat("en-LK", {
    style: "currency",
    currency: "LKR",
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
  })
    .format(amount)
    .replace(/\s+/g, " ")
    .trim();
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

function pageElement(payoutId = PAYOUT_ID) {
  return (
    <MemoryRouter
      initialEntries={[
        `${HISTORY_PATH}/${encodeURIComponent(payoutId)}/statement`,
      ]}
    >
      <Link to={`${HISTORY_PATH}/payout-002/statement`}>
        Open another statement
      </Link>

      <Routes>
        <Route
          path={STATEMENT_PATH}
          element={<ProviderPayoutStatementPage />}
        />
      </Routes>
    </MemoryRouter>
  );
}

function renderPage(payoutId = PAYOUT_ID) {
  return render(pageElement(payoutId));
}

function getDownloadButton() {
  return screen.getByRole("button", {
    name: "Download Statement",
  });
}

function getFinancialSummary() {
  return within(
    screen.getByRole("region", {
      name: "Payout financial summary",
    }),
  );
}

function getStatementDetails() {
  return within(
    screen.getByRole("region", {
      name: "Payout statement details",
    }),
  );
}

function createPdf() {
  return new Blob(["%PDF-1.7\nTest payout statement"], {
    type: "application/pdf",
  });
}

describe("ProviderPayoutStatementPage", () => {
  let createObjectURL;
  let revokeObjectURL;
  let anchorClick;

  let originalCreateObjectURL;
  let originalRevokeObjectURL;

  beforeEach(() => {
    vi.resetAllMocks();

    useAuth.mockReturnValue({
      user: PROVIDER,
      isLoading: false,
    });

    getProviderPayoutStatement.mockResolvedValue(createStatement());

    downloadProviderPayoutStatement.mockResolvedValue(createPdf());

    originalCreateObjectURL = Object.getOwnPropertyDescriptor(
      window.URL,
      "createObjectURL",
    );

    originalRevokeObjectURL = Object.getOwnPropertyDescriptor(
      window.URL,
      "revokeObjectURL",
    );

    createObjectURL = vi.fn(() => "blob:wp07-payout-statement");

    revokeObjectURL = vi.fn();

    Object.defineProperty(window.URL, "createObjectURL", {
      configurable: true,
      writable: true,
      value: createObjectURL,
    });

    Object.defineProperty(window.URL, "revokeObjectURL", {
      configurable: true,
      writable: true,
      value: revokeObjectURL,
    });

    anchorClick = vi
      .spyOn(HTMLAnchorElement.prototype, "click")
      .mockImplementation(() => {});
  });

  afterEach(() => {
    cleanup();

    vi.useRealTimers();
    vi.restoreAllMocks();

    if (originalCreateObjectURL) {
      Object.defineProperty(
        window.URL,
        "createObjectURL",
        originalCreateObjectURL,
      );
    } else {
      delete window.URL.createObjectURL;
    }

    if (originalRevokeObjectURL) {
      Object.defineProperty(
        window.URL,
        "revokeObjectURL",
        originalRevokeObjectURL,
      );
    } else {
      delete window.URL.revokeObjectURL;
    }
  });

  // Authentication and authorization

  it("does not request financial data while authentication loads", () => {
    useAuth.mockReturnValue({
      user: null,
      isLoading: true,
    });

    renderPage();

    expect(getProviderPayoutStatement).not.toHaveBeenCalled();

    expect(downloadProviderPayoutStatement).not.toHaveBeenCalled();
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

    expect(getProviderPayoutStatement).not.toHaveBeenCalled();

    expect(downloadProviderPayoutStatement).not.toHaveBeenCalled();
  });

  it("rejects a missing payout reference", () => {
    render(
      <MemoryRouter>
        <ProviderPayoutStatementPage />
      </MemoryRouter>,
    );

    expect(
      screen.getByText("A valid payout reference is required."),
    ).not.toBeNull();

    expect(getProviderPayoutStatement).not.toHaveBeenCalled();
  });

  it("requests the statement for the route payout reference", async () => {
    renderPage();

    await screen.findByText(PAYOUT_ID);

    expect(getProviderPayoutStatement).toHaveBeenCalledExactlyOnceWith(
      PAYOUT_ID,
    );
  });

  // Statement rendering

  it("renders verified payout information", async () => {
    renderPage();

    await screen.findByText(PAYOUT_ID);

    const details = getStatementDetails();

    expect(details.getByText("provider-profile-001")).not.toBeNull();

    expect(details.getByText("Paid")).not.toBeNull();

    expect(details.getAllByText("Manual")).toHaveLength(2);

    expect(details.getByText("Not recorded")).not.toBeNull();

    expect(details.getByText("Paid Date")).not.toBeNull();
  });

  it("renders actual booking and payment allocations", async () => {
    renderPage();

    await screen.findByText(PAYOUT_ID);

    const allocations = within(
      screen.getByRole("region", {
        name: "Itemized earnings included",
      }),
    );

    const booking = allocations.getByText("booking-001");

    const row = within(booking.closest("tr"));

    expect(row.getByText("payment-001")).not.toBeNull();

    expect(row.getByText(formatMoney(2500.1))).not.toBeNull();

    expect(allocations.getByText("booking-002")).not.toBeNull();

    expect(allocations.getByText(formatMoney(5000.4))).not.toBeNull();

    expect(allocations.getByText("2 allocations")).not.toBeNull();
  });

  it("renders the confirmed paid amount", async () => {
    renderPage();

    await screen.findByText(PAYOUT_ID);

    const summary = getFinancialSummary();

    const finalAmount = summary.getByText("Final Payout Amount").parentElement;

    expect(within(finalAmount).getByText(formatMoney(7500.5))).not.toBeNull();

    expect(getDownloadButton().disabled).toBe(false);
  });

  it("supports decimal-string financial amounts", async () => {
    getProviderPayoutStatement.mockResolvedValue(
      createStatement({
        requestedAmount: "7500.50",
        totalAllocatedAmount: "7500.50",
        paidAmount: "7500.50",
        allocations: [
          {
            bookingId: "booking-001",
            paymentId: "payment-001",
            allocatedAmount: "2500.10",
          },
          {
            bookingId: "booking-002",
            paymentId: "payment-002",
            allocatedAmount: "5000.40",
          },
        ],
      }),
    );

    renderPage();

    expect(await screen.findByText(PAYOUT_ID)).not.toBeNull();

    expect(getDownloadButton().disabled).toBe(false);
  });

  it("validates allocation totals using exact minor units", async () => {
    getProviderPayoutStatement.mockResolvedValue(
      createStatement({
        requestedAmount: 0.3,
        totalAllocatedAmount: 0.3,
        paidAmount: 0.3,
        allocations: [
          {
            bookingId: "booking-001",
            paymentId: "payment-001",
            allocatedAmount: 0.1,
          },
          {
            bookingId: "booking-002",
            paymentId: "payment-002",
            allocatedAmount: 0.2,
          },
        ],
      }),
    );

    renderPage();

    await screen.findByText(PAYOUT_ID);

    expect(getDownloadButton().disabled).toBe(false);
  });

  it("links back to payout history", async () => {
    renderPage();

    await screen.findByText(PAYOUT_ID);

    expect(
      screen
        .getByRole("link", {
          name: "Back to Payout History",
        })
        .getAttribute("href"),
    ).toBe(HISTORY_PATH);
  });

  // Payout lifecycle states

  it.each([
    ["PENDING", "In Review"],
    ["PROCESSING", "Processing"],
  ])("does not present %s as a confirmed payment", async (status, label) => {
    getProviderPayoutStatement.mockResolvedValue(
      createNonPaidStatement(status),
    );

    renderPage();

    await screen.findByText(PAYOUT_ID);

    expect(getStatementDetails().getByText(label)).not.toBeNull();

    expect(getFinancialSummary().getByText("Not confirmed")).not.toBeNull();

    expect(getStatementDetails().queryByText("Paid Date")).toBeNull();

    expect(getDownloadButton().disabled).toBe(true);

    fireEvent.click(getDownloadButton());

    expect(downloadProviderPayoutStatement).not.toHaveBeenCalled();
  });

  it("shows attempted amount and zero paid amount for failed payouts", async () => {
    getProviderPayoutStatement.mockResolvedValue(
      createNonPaidStatement("FAILED"),
    );

    renderPage();

    await screen.findByText(PAYOUT_ID);

    const summary = getFinancialSummary();

    expect(summary.getByText("Attempted Payout Amount")).not.toBeNull();

    const finalAmount = summary.getByText(
      "Successfully Paid Amount",
    ).parentElement;

    expect(within(finalAmount).getByText(formatMoney(0))).not.toBeNull();

    expect(getDownloadButton().disabled).toBe(true);

    fireEvent.click(getDownloadButton());

    expect(downloadProviderPayoutStatement).not.toHaveBeenCalled();
  });

  it("refreshes processing status and enables PDF after confirmed payment", async () => {
    getProviderPayoutStatement
      .mockResolvedValueOnce(createNonPaidStatement("PROCESSING"))
      .mockResolvedValueOnce(createStatement());

    renderPage();

    await screen.findByText(PAYOUT_ID);

    expect(getDownloadButton().disabled).toBe(true);

    fireEvent.click(
      screen.getByRole("button", {
        name: "Refresh Status",
      }),
    );

    await waitFor(() => {
      expect(getDownloadButton().disabled).toBe(false);
    });

    expect(getProviderPayoutStatement).toHaveBeenCalledTimes(2);

    expect(getStatementDetails().getByText("Paid")).not.toBeNull();
  });

  // Loading and structured errors

  it("disables PDF downloads while the statement loads", () => {
    const request = deferred();

    getProviderPayoutStatement.mockReturnValue(request.promise);

    renderPage();

    expect(getDownloadButton().disabled).toBe(true);

    expect(
      screen.queryByRole("region", {
        name: "Payout financial summary",
      }),
    ).toBeNull();
  });

  it.each([
    [{ status: 404 }, "This payout statement is not available."],
    [{ code: "PAYOUT_NOT_FOUND" }, "This payout statement is not available."],
    [{ status: 403 }, "You are not authorized to view this payout statement."],
    [{ status: 401 }, "You are not authorized to view this payout statement."],
    [
      {
        code: "PAYOUT_STATEMENT_INCOMPLETE",
      },
      "The financial records for this statement could not be verified.",
    ],
    [
      new Error("Network error"),
      "Unable to load the payout statement. Please try again.",
    ],
  ])("handles statement retrieval error: %j", async (error, message) => {
    getProviderPayoutStatement.mockRejectedValue(error);

    renderPage();

    expect(await screen.findByText(message)).not.toBeNull();

    expect(getDownloadButton().disabled).toBe(true);

    expect(
      screen.queryByRole("region", {
        name: "Payout financial summary",
      }),
    ).toBeNull();
  });

  it("supports retry after a statement retrieval failure", async () => {
    getProviderPayoutStatement
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(createStatement());

    renderPage();

    await screen.findByText(
      "Unable to load the payout statement. Please try again.",
    );

    fireEvent.click(
      screen.getByRole("button", {
        name: "Retry",
      }),
    );

    expect(await screen.findByText(PAYOUT_ID)).not.toBeNull();

    expect(getDownloadButton().disabled).toBe(false);
  });

  // PDF download behavior

  it("downloads the verified PDF using a safe filename", async () => {
    const pdf = createPdf();

    downloadProviderPayoutStatement.mockResolvedValue(pdf);

    let clickedFilename;
    let clickedUrl;

    anchorClick.mockImplementation(function () {
      clickedFilename = this.download;
      clickedUrl = this.href;
    });

    renderPage();

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(getDownloadButton());

    await waitFor(() => {
      expect(anchorClick).toHaveBeenCalledTimes(1);
    });

    expect(downloadProviderPayoutStatement).toHaveBeenCalledExactlyOnceWith(
      PAYOUT_ID,
    );

    expect(createObjectURL).toHaveBeenCalledExactlyOnceWith(pdf);

    expect(clickedFilename).toBe("payout-statement.pdf");

    expect(clickedUrl).toBe("blob:wp07-payout-statement");

    expect(
      document.querySelector('a[download="payout-statement.pdf"]'),
    ).toBeNull();
  });

  it("revokes the PDF object URL after download starts", async () => {
    renderPage();

    await screen.findByText(PAYOUT_ID);

    vi.useFakeTimers();

    try {
      await act(async () => {
        fireEvent.click(getDownloadButton());
      });

      expect(createObjectURL).toHaveBeenCalledTimes(1);

      expect(revokeObjectURL).not.toHaveBeenCalled();

      await act(async () => {
        vi.advanceTimersByTime(1000);
      });

      expect(revokeObjectURL).toHaveBeenCalledExactlyOnceWith(
        "blob:wp07-payout-statement",
      );
    } finally {
      vi.useRealTimers();
    }
  });

  it("prevents duplicate download requests", async () => {
    const request = deferred();

    downloadProviderPayoutStatement.mockReturnValue(request.promise);

    renderPage();

    await screen.findByText(PAYOUT_ID);

    const button = getDownloadButton();

    act(() => {
      fireEvent.click(button);
      fireEvent.click(button);
    });

    expect(downloadProviderPayoutStatement).toHaveBeenCalledTimes(1);

    expect(
      screen.getByRole("button", {
        name: "Downloading...",
      }).disabled,
    ).toBe(true);

    await act(async () => {
      request.resolve(createPdf());
    });

    await waitFor(() => {
      expect(getDownloadButton().disabled).toBe(false);
    });

    expect(anchorClick).toHaveBeenCalledTimes(1);
  });

  it.each([
    [
      {
        code: "PAYOUT_STATEMENT_NOT_DOWNLOADABLE",
      },
      "The PDF is available only for completed payouts.",
    ],
    [
      {
        code: "PAYOUT_STATEMENT_INCOMPLETE",
      },
      "The financial records for this statement could not be verified.",
    ],
    [{ status: 404 }, "This payout statement is no longer available."],
    [{ status: 403 }, "You are not authorized to download this statement."],
    [{ status: 401 }, "You are not authorized to download this statement."],
    [
      {
        code: "INVALID_PAYOUT_STATEMENT_PDF",
      },
      "The server returned an invalid PDF. Please try again.",
    ],
    [
      new Error("Network error"),
      "Unable to download the payout statement. Please try again.",
    ],
  ])("handles PDF download error: %j", async (error, message) => {
    downloadProviderPayoutStatement.mockRejectedValue(error);

    renderPage();

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(getDownloadButton());

    expect(await screen.findByText(message)).not.toBeNull();

    expect(createObjectURL).not.toHaveBeenCalled();

    expect(anchorClick).not.toHaveBeenCalled();

    expect(screen.getByText(PAYOUT_ID)).not.toBeNull();
  });

  it("allows retry after a PDF download failure", async () => {
    downloadProviderPayoutStatement
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(createPdf());

    renderPage();

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(getDownloadButton());

    await screen.findByText(
      "Unable to download the payout statement. Please try again.",
    );

    fireEvent.click(getDownloadButton());

    await waitFor(() => {
      expect(anchorClick).toHaveBeenCalledTimes(1);
    });

    expect(downloadProviderPayoutStatement).toHaveBeenCalledTimes(2);

    expect(
      screen.queryByText(
        "Unable to download the payout statement. Please try again.",
      ),
    ).toBeNull();
  });

  // Account and route isolation

  it("clears the previous statement when the account changes", async () => {
    const nextRequest = deferred();

    getProviderPayoutStatement
      .mockResolvedValueOnce(createStatement())
      .mockReturnValueOnce(nextRequest.promise);

    const view = renderPage();

    await screen.findByText(PAYOUT_ID);

    useAuth.mockReturnValue({
      user: {
        id: "provider-user-002",
        role: "PROVIDER",
      },
      isLoading: false,
    });

    view.rerender(pageElement());

    expect(screen.queryByText("provider-profile-001")).toBeNull();

    expect(getDownloadButton().disabled).toBe(true);

    await act(async () => {
      nextRequest.reject({ status: 404 });
    });

    expect(
      await screen.findByText("This payout statement is not available."),
    ).not.toBeNull();
  });

  it("ignores a stale response after the payout route changes", async () => {
    const oldRequest = deferred();
    const newRequest = deferred();

    getProviderPayoutStatement
      .mockReturnValueOnce(oldRequest.promise)
      .mockReturnValueOnce(newRequest.promise);

    renderPage();

    fireEvent.click(
      screen.getByRole("link", {
        name: "Open another statement",
      }),
    );

    await act(async () => {
      newRequest.resolve(
        createStatement({
          payoutId: "payout-002",
        }),
      );
    });

    expect(await screen.findByText("payout-002")).not.toBeNull();

    await act(async () => {
      oldRequest.resolve(createStatement());
    });

    expect(screen.queryByText(PAYOUT_ID)).toBeNull();

    expect(screen.getByText("payout-002")).not.toBeNull();
  });

  it("does not initiate a PDF download after account change", async () => {
    const request = deferred();

    downloadProviderPayoutStatement.mockReturnValue(request.promise);

    const view = renderPage();

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(getDownloadButton());

    useAuth.mockReturnValue({
      user: null,
      isLoading: false,
    });

    view.rerender(pageElement());

    await act(async () => {
      request.resolve(createPdf());
    });

    expect(createObjectURL).not.toHaveBeenCalled();

    expect(anchorClick).not.toHaveBeenCalled();
  });

  it("does not initiate a PDF download after payout route change", async () => {
    const request = deferred();

    getProviderPayoutStatement
      .mockResolvedValueOnce(createStatement())
      .mockResolvedValueOnce(
        createStatement({
          payoutId: "payout-002",
        }),
      );

    downloadProviderPayoutStatement.mockReturnValue(request.promise);

    renderPage();

    await screen.findByText(PAYOUT_ID);

    fireEvent.click(getDownloadButton());

    fireEvent.click(
      screen.getByRole("link", {
        name: "Open another statement",
      }),
    );

    await screen.findByText("payout-002");

    await act(async () => {
      request.resolve(createPdf());
    });

    expect(createObjectURL).not.toHaveBeenCalled();

    expect(anchorClick).not.toHaveBeenCalled();
  });

  // Financial statement integrity

  it.each([
    ["missing response", null],
    [
      "incorrect payout reference",
      createStatement({
        payoutId: "different-payout",
      }),
    ],
    ["missing provider ID", createStatement({ providerId: "" })],
    ["unsupported currency", createStatement({ currency: "USD" })],
    [
      "unsupported payout type",
      createStatement({
        payoutType: "SCHEDULED",
      }),
    ],
    ["unsupported status", createStatement({ status: "UNKNOWN" })],
    [
      "invalid requested date",
      createStatement({
        requestedAt: "invalid",
      }),
    ],
    [
      "invalid updated date",
      createStatement({
        updatedAt: null,
      }),
    ],
    [
      "reversed timeline",
      createStatement({
        updatedAt: "2026-11-19T08:00:00Z",
      }),
    ],
    ["missing allocations", createStatement({ allocations: null })],
    ["empty allocations", createStatement({ allocations: [] })],
    [
      "negative requested amount",
      createStatement({
        requestedAmount: -7500.5,
      }),
    ],
    [
      "boolean requested amount",
      createStatement({
        requestedAmount: true,
      }),
    ],
    [
      "zero requested amount",
      createStatement({
        requestedAmount: 0,
      }),
    ],
    [
      "excess monetary precision",
      createStatement({
        requestedAmount: 7500.501,
      }),
    ],
    [
      "amount above supported maximum",
      createStatement({
        requestedAmount: "1000000000000.00",
      }),
    ],
    [
      "mismatched allocated total",
      createStatement({
        totalAllocatedAmount: 7000,
      }),
    ],
    [
      "mismatched allocation sum",
      createStatement({
        allocations: [
          {
            bookingId: "booking-001",
            paymentId: "payment-001",
            allocatedAmount: 5000,
          },
        ],
      }),
    ],
    [
      "missing booking ID",
      createStatement({
        allocations: [
          {
            bookingId: "",
            paymentId: "payment-001",
            allocatedAmount: 7500.5,
          },
        ],
      }),
    ],
    [
      "missing payment ID",
      createStatement({
        allocations: [
          {
            bookingId: "booking-001",
            paymentId: "",
            allocatedAmount: 7500.5,
          },
        ],
      }),
    ],
    [
      "zero allocation",
      createStatement({
        allocations: [
          {
            bookingId: "booking-001",
            paymentId: "payment-001",
            allocatedAmount: 0,
          },
          {
            bookingId: "booking-002",
            paymentId: "payment-002",
            allocatedAmount: 7500.5,
          },
        ],
      }),
    ],
    [
      "duplicate allocation",
      createStatement({
        allocations: [
          {
            bookingId: "booking-001",
            paymentId: "payment-001",
            allocatedAmount: 2500.1,
          },
          {
            bookingId: "booking-001",
            paymentId: "payment-001",
            allocatedAmount: 5000.4,
          },
        ],
      }),
    ],
    ["missing paid date", createStatement({ paidAt: null })],
    [
      "paid date before request",
      createStatement({
        paidAt: "2026-11-19T08:00:00Z",
      }),
    ],
    [
      "paid date after last update",
      createStatement({
        paidAt: "2026-11-23T08:00:00Z",
      }),
    ],
    [
      "incorrect paid amount",
      createStatement({
        paidAmount: 5000,
      }),
    ],
    [
      "paid statement with unavailable PDF",
      createStatement({
        downloadAvailable: false,
      }),
    ],
    [
      "non-boolean download flag",
      createStatement({
        downloadAvailable: "true",
      }),
    ],
    [
      "processing payout with enabled PDF",
      createNonPaidStatement("PROCESSING", {
        downloadAvailable: true,
      }),
    ],
    [
      "pending payout with paid date",
      createNonPaidStatement("PENDING", {
        paidAt: "2026-11-22T09:00:00Z",
      }),
    ],
    [
      "processing payout with paid amount",
      createNonPaidStatement("PROCESSING", {
        paidAmount: 7500.5,
      }),
    ],
    [
      "failed payout with nonzero paid amount",
      createNonPaidStatement("FAILED", {
        paidAmount: 7500.5,
      }),
    ],
    [
      "failed payout with missing paid amount",
      createNonPaidStatement("FAILED", {
        paidAmount: null,
      }),
    ],
  ])("rejects malformed statement: %s", async (_, response) => {
    getProviderPayoutStatement.mockResolvedValue(response);

    renderPage();

    expect(
      await screen.findByText(
        "Unable to load the payout statement. Please try again.",
      ),
    ).not.toBeNull();

    expect(getDownloadButton().disabled).toBe(true);

    expect(
      screen.queryByRole("region", {
        name: "Payout financial summary",
      }),
    ).toBeNull();

    expect(downloadProviderPayoutStatement).not.toHaveBeenCalled();
  });
});
