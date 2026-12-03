// @vitest-environment jsdom

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";

import AdminRefundsPage from "../pages/AdminRefundsPage";

import {
  getAdminRefunds,
  getAdminRefundDetails,
} from "../services/paymentsEarningsApi";

vi.mock("../services/paymentsEarningsApi", () => ({
  getAdminRefunds: vi.fn(),
  getAdminRefundDetails: vi.fn(),
}));

const REFUND = {
  refundId: "refund-001",
  paymentId: "payment-001",
  bookingId: "booking-001",
  disputeId: null,
  amount: 4500,
  currency: "LKR",
  status: "PROCESSING",
  gatewayRefundReference: null,
  createdAt: "2026-11-25T10:00:00Z",
  updatedAt: "2026-11-25T11:00:00Z",
  completedAt: null,
};

const SUMMARY = {
  processingRefunds: 3,
  completedRefunds: 8,
  failedRefunds: 2,
  pendingRefunds: 4,
  reconciliationRequired: 1,
};

function createPage(content = [REFUND], overrides = {}) {
  return {
    content,
    page: 0,
    size: 10,
    totalElements: content.length,
    totalPages: content.length ? 1 : 0,
    summary: SUMMARY,
    ...overrides,
  };
}

async function openDetails() {
  fireEvent.click(
    await screen.findByRole("button", {
      name: "View Details",
    }),
  );
}

describe("AdminRefundsPage", () => {
  beforeEach(() => {
    vi.resetAllMocks();

    getAdminRefunds.mockResolvedValue(createPage());
    getAdminRefundDetails.mockResolvedValue(REFUND);
  });

  afterEach(() => {
    cleanup();
  });

  it("loads refund records using default pagination", async () => {
    render(<AdminRefundsPage />);

    expect(await screen.findByText("refund-001")).toBeTruthy();

    expect(getAdminRefunds).toHaveBeenCalledWith({
      page: 0,
      size: 10,
    });

    expect(screen.getByText("booking-001")).toBeTruthy();
    expect(screen.getByText("payment-001")).toBeTruthy();
    expect(screen.getByText("LKR 4,500.00")).toBeTruthy();
  });

  it("displays global summary counts from the backend", async () => {
    render(<AdminRefundsPage />);

    const summary = await screen.findByRole("region", {
      name: "Global refund status summary",
    });

    expect(summary.textContent).toContain("Processing Refunds3");
    expect(summary.textContent).toContain("Completed Refunds8");
    expect(summary.textContent).toContain("Failed Refunds2");
    expect(summary.textContent).toContain("Pending Refunds4");
    expect(summary.textContent).toContain("Requires Reconciliation1");
  });

  it("displays the loading state while awaiting the API", () => {
    getAdminRefunds.mockReturnValue(new Promise(() => {}));

    render(<AdminRefundsPage />);

    expect(screen.getByText("Loading refund records...")).toBeTruthy();
  });

  it("displays an empty state for an empty refund list", async () => {
    getAdminRefunds.mockResolvedValue(createPage([]));

    render(<AdminRefundsPage />);

    expect(await screen.findByText("No refund records found.")).toBeTruthy();
  });

  it("handles list retrieval failure and supports refresh", async () => {
    getAdminRefunds
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(createPage());

    render(<AdminRefundsPage />);

    expect(
      await screen.findByText(
        "Unable to load refund records. Please try again.",
      ),
    ).toBeTruthy();

    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));

    expect(await screen.findByText("refund-001")).toBeTruthy();
  });

  it("applies exact reference and status filters", async () => {
    render(<AdminRefundsPage />);

    await screen.findByText("refund-001");

    fireEvent.change(screen.getByLabelText("Search reference"), {
      target: { value: " booking-001 " },
    });

    fireEvent.change(screen.getByLabelText("Status"), {
      target: { value: "PROCESSING" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Apply Filters" }));

    await waitFor(() => {
      expect(getAdminRefunds).toHaveBeenLastCalledWith({
        search: "booking-001",
        status: "PROCESSING",
        page: 0,
        size: 10,
      });
    });
  });

  it("converts calendar dates to Colombo reporting boundaries", async () => {
    render(<AdminRefundsPage />);

    await screen.findByText("refund-001");

    fireEvent.change(screen.getByLabelText("Start date"), {
      target: { value: "2026-11-01" },
    });

    fireEvent.change(screen.getByLabelText("End date"), {
      target: { value: "2026-11-30" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Apply Filters" }));

    await waitFor(() => {
      expect(getAdminRefunds).toHaveBeenLastCalledWith({
        search: "",
        status: "",
        from: "2026-10-31T18:30:00.000Z",
        to: "2026-11-30T18:30:00.000Z",
        page: 0,
        size: 10,
      });
    });
  });

  it("rejects a reversed date range without sending a request", async () => {
    render(<AdminRefundsPage />);

    await screen.findByText("refund-001");

    const previousCalls = getAdminRefunds.mock.calls.length;

    fireEvent.change(screen.getByLabelText("Start date"), {
      target: { value: "2026-12-01" },
    });

    fireEvent.change(screen.getByLabelText("End date"), {
      target: { value: "2026-11-01" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Apply Filters" }));

    expect(screen.getByText("Please select a valid date range.")).toBeTruthy();

    expect(getAdminRefunds).toHaveBeenCalledTimes(previousCalls);
  });

  it("resets selected filters", async () => {
    render(<AdminRefundsPage />);

    await screen.findByText("refund-001");

    fireEvent.change(screen.getByLabelText("Search reference"), {
      target: { value: "booking-001" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Reset Filters" }));

    await waitFor(() => {
      expect(getAdminRefunds).toHaveBeenLastCalledWith({
        page: 0,
        size: 10,
      });
    });

    expect(screen.getByLabelText("Search reference").value).toBe("");
  });

  it("rejects malformed global summary data", async () => {
    getAdminRefunds.mockResolvedValue(createPage([REFUND], { summary: null }));

    render(<AdminRefundsPage />);

    expect(
      await screen.findByText(
        "Unable to load refund records. Please try again.",
      ),
    ).toBeTruthy();

    expect(screen.queryByText("refund-001")).toBeNull();
  });

  it("retrieves refund details through the dedicated API", async () => {
    render(<AdminRefundsPage />);

    await openDetails();

    expect(await screen.findByText("Refund Summary")).toBeTruthy();

    expect(getAdminRefundDetails).toHaveBeenCalledWith("refund-001");

    expect(screen.getByText("refund-001")).toBeTruthy();

    expect(screen.getByText("Completion not confirmed")).toBeTruthy();
  });

  it.each([
    ["PENDING", "Pending"],
    ["PROCESSING", "Processing"],
    ["SUCCEEDED", "Completed"],
    ["FAILED", "Failed"],
    ["REQUIRES_RECONCILIATION", "Requires Reconciliation"],
  ])("renders the actual %s refund status", async (status, label) => {
    const refund = {
      ...REFUND,
      status,
      completedAt: status === "SUCCEEDED" ? "2026-11-25T11:00:00Z" : null,
    };

    getAdminRefunds.mockResolvedValue(createPage([refund]));
    getAdminRefundDetails.mockResolvedValue(refund);

    render(<AdminRefundsPage />);

    await openDetails();
    await screen.findByText("Refund Summary");

    expect(screen.getAllByText(label).length).toBeGreaterThan(0);

    if (status === "SUCCEEDED") {
      expect(screen.queryByText("Completion not confirmed")).toBeNull();
    } else {
      expect(screen.getByText("Completion not confirmed")).toBeTruthy();
    }
  });

  it("rejects details belonging to a different refund", async () => {
    getAdminRefundDetails.mockResolvedValue({
      ...REFUND,
      refundId: "different-refund",
    });

    render(<AdminRefundsPage />);

    await openDetails();

    expect(
      await screen.findByText(
        "Unable to load refund details. Please try again.",
      ),
    ).toBeTruthy();

    expect(screen.queryByText("Refund Summary")).toBeNull();
  });

  it("supports retrying failed detail retrieval", async () => {
    getAdminRefundDetails
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(REFUND);

    render(<AdminRefundsPage />);

    await openDetails();

    await screen.findByText("Unable to load refund details. Please try again.");

    fireEvent.click(screen.getByRole("button", { name: "Refresh" }));

    expect(await screen.findByText("Refund Summary")).toBeTruthy();
  });

  it("preserves applied filters when returning from details", async () => {
    render(<AdminRefundsPage />);

    await screen.findByText("refund-001");

    fireEvent.change(screen.getByLabelText("Search reference"), {
      target: { value: "booking-001" },
    });

    fireEvent.click(screen.getByRole("button", { name: "Apply Filters" }));

    await openDetails();
    await screen.findByText("Refund Summary");

    fireEvent.click(screen.getByRole("button", { name: "Back to Refunds" }));

    await screen.findByText("refund-001");

    expect(screen.getByLabelText("Search reference").value).toBe("booking-001");

    expect(getAdminRefunds).toHaveBeenLastCalledWith({
      search: "booking-001",
      status: "",
      page: 0,
      size: 10,
    });
  });

  it("does not expose unauthorized financial mutation controls", async () => {
    render(<AdminRefundsPage />);

    await openDetails();
    await screen.findByText("Refund Summary");

    expect(
      screen.queryByRole("button", {
        name: /approve|reject|execute refund|change amount/i,
      }),
    ).toBeNull();

    expect(screen.getByText(/This page is read-only/)).toBeTruthy();
  });
});
