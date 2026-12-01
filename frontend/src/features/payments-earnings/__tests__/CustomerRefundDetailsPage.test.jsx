// @vitest-environment jsdom

import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";

import { MemoryRouter, Route, Routes } from "react-router-dom";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import CustomerRefundDetailsPage from "../pages/CustomerRefundDetailsPage";

import {
  getCustomerPaymentDetails,
  getCustomerPaymentRefunds,
} from "../services/paymentsEarningsApi";

vi.mock("../services/paymentsEarningsApi", () => ({
  getCustomerPaymentDetails: vi.fn(),
  getCustomerPaymentRefunds: vi.fn(),
}));

const PAYMENT_ID = "payment-123";
const BOOKING_ID = "booking-456";

const PAYMENT = {
  paymentId: PAYMENT_ID,
  bookingId: BOOKING_ID,
  amount: 10000,
  currency: "LKR",
  status: "PARTIALLY_REFUNDED",
  refundedAmount: 5000,
};

function createRefund(overrides = {}) {
  return {
    refundId: "refund-123",
    paymentId: PAYMENT_ID,
    bookingId: BOOKING_ID,
    amount: 5000,
    currency: "LKR",
    status: "COMPLETED",
    createdAt: "2026-12-01T02:00:00Z",
    updatedAt: "2026-12-01T03:00:00Z",
    completedAt: "2026-12-01T03:00:00Z",
    ...overrides,
  };
}

function createPage(content = [createRefund()], overrides = {}) {
  return {
    content,
    page: 0,
    size: 10,
    totalElements: content.length,
    totalPages: content.length > 0 ? 1 : 0,
    ...overrides,
  };
}

function renderPage() {
  return render(
    <MemoryRouter
      initialEntries={[`/customer/account/payments/${PAYMENT_ID}/refunds`]}
    >
      <Routes>
        <Route
          path="/customer/account/payments/:paymentId/refunds"
          element={<CustomerRefundDetailsPage />}
        />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.resetAllMocks();

  getCustomerPaymentDetails.mockResolvedValue(PAYMENT);
  getCustomerPaymentRefunds.mockResolvedValue(createPage());
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("CustomerRefundDetailsPage", () => {
  it("retrieves the authorized payment and refund history", async () => {
    renderPage();

    expect(await screen.findByText("refund-123")).toBeTruthy();

    expect(getCustomerPaymentDetails).toHaveBeenCalledWith(PAYMENT_ID);

    expect(getCustomerPaymentRefunds).toHaveBeenCalledWith(PAYMENT_ID, 0, 10);
  });

  it("displays original payment and completed refund amounts", async () => {
    renderPage();

    await screen.findByText("refund-123");

    expect(screen.getByText(/10,000\.00/)).toBeTruthy();

    expect(screen.getByText(/5,000\.00/)).toBeTruthy();

    expect(screen.getByText("Completed Refund Amount")).toBeTruthy();
  });

  it.each([
    ["PROCESSING", "Processing"],
    ["UNDER_REVIEW", "Under Review"],
    ["COMPLETED", "Completed"],
    ["FAILED", "Failed"],
  ])("renders the %s refund status", async (status, label) => {
    getCustomerPaymentRefunds.mockResolvedValue(
      createPage([
        createRefund({
          status,
          completedAt: status === "COMPLETED" ? "2026-12-01T03:00:00Z" : null,
        }),
      ]),
    );

    renderPage();

    await screen.findByText("refund-123");

    expect(screen.getAllByText(label)).toHaveLength(2);

    expect(screen.getByText("Refund Recorded")).toBeTruthy();

    const finalState = status === "COMPLETED" || status === "FAILED";

    if (finalState) {
      expect(screen.queryByText("Final Refund Outcome")).toBeNull();
    } else {
      expect(screen.getByText("Final Refund Outcome")).toBeTruthy();
    }
  });

  it("does not fabricate unsupported refund milestones", async () => {
    renderPage();

    await screen.findByText("refund-123");

    expect(screen.queryByText("Refund Authorized")).toBeNull();

    expect(screen.queryByText("Refund Approved")).toBeNull();

    expect(screen.getByText("Not available")).toBeTruthy();
  });

  it("does not present an unfinished refund as completed", async () => {
    getCustomerPaymentRefunds.mockResolvedValue(
      createPage([
        createRefund({
          status: "UNDER_REVIEW",
          completedAt: null,
        }),
      ]),
    );

    renderPage();

    await screen.findByText("refund-123");

    expect(screen.getByText("Refund Operation Amount")).toBeTruthy();

    expect(screen.queryByText("Completed Refund Amount")).toBeNull();

    expect(screen.queryByText("Refund completed date")).toBeNull();
  });

  it("displays a loading state while retrieving refund details", () => {
    getCustomerPaymentRefunds.mockReturnValue(new Promise(() => {}));

    renderPage();

    expect(screen.getByText("Loading refund details...")).toBeTruthy();
  });

  it("displays an empty state when no refund operations exist", async () => {
    getCustomerPaymentRefunds.mockResolvedValue(createPage([]));

    renderPage();

    expect(await screen.findByText("No Refund Records")).toBeTruthy();
  });

  it("handles payment retrieval failures", async () => {
    getCustomerPaymentDetails.mockRejectedValue(
      new Error("Payment unavailable"),
    );

    renderPage();

    expect(
      await screen.findByText("Unable to Load Refund Details"),
    ).toBeTruthy();
  });

  it("handles refund retrieval failures", async () => {
    getCustomerPaymentRefunds.mockRejectedValue(
      new Error("Refund unavailable"),
    );

    renderPage();

    expect(
      await screen.findByText("Unable to Load Refund Details"),
    ).toBeTruthy();
  });

  it("allows retry after a temporary retrieval failure", async () => {
    getCustomerPaymentRefunds
      .mockRejectedValueOnce(new Error("Temporary error"))
      .mockResolvedValueOnce(createPage());

    renderPage();

    await screen.findByText("Unable to Load Refund Details");

    fireEvent.click(
      screen.getByRole("button", {
        name: "Try Again",
      }),
    );

    expect(await screen.findByText("refund-123")).toBeTruthy();

    expect(getCustomerPaymentRefunds).toHaveBeenCalledTimes(2);
  });

  it.each([
    ["paymentId", "different-payment"],
    ["bookingId", "different-booking"],
    ["currency", "USD"],
  ])("rejects inconsistent refund %s information", async (field, value) => {
    getCustomerPaymentRefunds.mockResolvedValue(
      createPage([
        createRefund({
          [field]: value,
        }),
      ]),
    );

    renderPage();

    expect(
      await screen.findByText("Unable to Load Refund Details"),
    ).toBeTruthy();

    expect(screen.queryByText("refund-123")).toBeNull();
  });

  it("rejects a payment response with a mismatched identifier", async () => {
    getCustomerPaymentDetails.mockResolvedValue({
      ...PAYMENT,
      paymentId: "different-payment",
    });

    renderPage();

    expect(
      await screen.findByText("Unable to Load Refund Details"),
    ).toBeTruthy();
  });

  it("rejects malformed refund history responses", async () => {
    getCustomerPaymentRefunds.mockResolvedValue({
      ...createPage(),
      content: null,
    });

    renderPage();

    expect(
      await screen.findByText("Unable to Load Refund Details"),
    ).toBeTruthy();
  });

  it("renders multiple refund operations independently", async () => {
    getCustomerPaymentRefunds.mockResolvedValue(
      createPage([
        createRefund(),
        createRefund({
          refundId: "refund-456",
          amount: 1000,
          status: "PROCESSING",
          completedAt: null,
        }),
      ]),
    );

    renderPage();

    expect(await screen.findByText("refund-123")).toBeTruthy();

    expect(screen.getByText("refund-456")).toBeTruthy();

    expect(screen.getAllByText("Refund Summary")).toHaveLength(2);
  });

  it("retrieves the next refund history page", async () => {
    getCustomerPaymentRefunds
      .mockResolvedValueOnce(
        createPage([createRefund()], {
          totalElements: 11,
          totalPages: 2,
        }),
      )
      .mockResolvedValueOnce(
        createPage(
          [
            createRefund({
              refundId: "refund-page-two",
            }),
          ],
          {
            page: 1,
            totalElements: 11,
            totalPages: 2,
          },
        ),
      );

    renderPage();

    await screen.findByText("refund-123");

    expect(
      screen.getByRole("button", {
        name: "Previous",
      }).disabled,
    ).toBe(true);

    fireEvent.click(
      screen.getByRole("button", {
        name: "Next",
      }),
    );

    expect(await screen.findByText("refund-page-two")).toBeTruthy();

    expect(getCustomerPaymentRefunds).toHaveBeenLastCalledWith(
      PAYMENT_ID,
      1,
      10,
    );

    expect(screen.getByText("Page 2 of 2")).toBeTruthy();

    expect(
      screen.getByRole("button", {
        name: "Next",
      }).disabled,
    ).toBe(true);
  });

  it("refreshes the refund status using backend information", async () => {
    getCustomerPaymentRefunds
      .mockResolvedValueOnce(
        createPage([
          createRefund({
            status: "PROCESSING",
            completedAt: null,
          }),
        ]),
      )
      .mockResolvedValueOnce(createPage());

    renderPage();

    await screen.findByText("refund-123");

    expect(screen.getByText("Refund Operation Amount")).toBeTruthy();

    fireEvent.click(
      screen.getByRole("button", {
        name: "Refresh Status",
      }),
    );

    await waitFor(() => {
      expect(screen.getByText("Completed Refund Amount")).toBeTruthy();
    });

    expect(getCustomerPaymentRefunds).toHaveBeenCalledTimes(2);
  });

  it("provides navigation back to payment history", async () => {
    renderPage();

    await screen.findByText("refund-123");

    expect(
      screen
        .getByRole("link", {
          name: "Back to Payments",
        })
        .getAttribute("href"),
    ).toBe("/customer/account/payments");
  });
});
