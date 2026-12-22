// @vitest-environment jsdom

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";

import { MemoryRouter } from "react-router-dom";

import CustomerPaymentResultPage from "../pages/CustomerPaymentResultPage";

import {
  getCheckoutBookingDetails,
  getCustomerPaymentDetails,
  getRecurringPaymentStatus,
} from "../services/paymentsEarningsApi";

vi.mock("../services/paymentsEarningsApi", () => ({
  getCheckoutBookingDetails: vi.fn(),
  getCustomerPaymentDetails: vi.fn(),
  getRecurringPaymentStatus: vi.fn(),
}));

vi.mock("../../../shared/layouts/customer", () => ({
  CustomerPage: ({ title, children }) => (
    <main>
      <h1>{title}</h1>
      {children}
    </main>
  ),
}));

const CONTEXT_KEY = "wp07.customer.checkout";

function createBooking(overrides = {}) {
  return {
    id: "booking-001",
    ref: "BK-001",
    viewerRole: "CUSTOMER",
    status: "CONFIRMED",
    seriesId: null,
    paymentDueAt: new Date(Date.now() + 3600000).toISOString(),
    ...overrides,
  };
}

function createPayment(overrides = {}) {
  return {
    paymentId: "payment-001",
    bookingId: "booking-001",
    status: "CAPTURED",
    amount: 4500,
    currency: "LKR",
    paidAt: "2026-12-01T03:00:00Z",
    ...overrides,
  };
}

function saveContext(overrides = {}) {
  window.sessionStorage.setItem(
    CONTEXT_KEY,
    JSON.stringify({
      bookingId: "booking-001",
      paymentId: "payment-001",
      ...overrides,
    }),
  );
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={["/customer/account/payments/result"]}>
      <CustomerPaymentResultPage />
    </MemoryRouter>,
  );
}

describe("CustomerPaymentResultPage", () => {
  beforeEach(() => {
    vi.resetAllMocks();
    window.sessionStorage.clear();

    saveContext();

    getCheckoutBookingDetails.mockResolvedValue(createBooking());

    getCustomerPaymentDetails.mockResolvedValue(createPayment());
  });

  afterEach(() => {
    cleanup();
    window.sessionStorage.clear();
    vi.useRealTimers();
  });

  it("verifies both payment and booking using stored references", async () => {
    renderPage();

    await screen.findByText("Payment Successful");

    expect(getCustomerPaymentDetails).toHaveBeenCalledWith("payment-001");

    expect(getCheckoutBookingDetails).toHaveBeenCalledWith("booking-001");
  });

  it("shows success only after payment capture and booking confirmation", async () => {
    renderPage();

    await screen.findByText("Payment Successful");

    expect(screen.getByText("BOOKING CONFIRMED")).toBeTruthy();

    expect(screen.getByText("BK-001")).toBeTruthy();

    expect(screen.getByText("payment-001")).toBeTruthy();

    expect(screen.getByText(/4,500\.00/)).toBeTruthy();
  });

  it("supports verified released payments", async () => {
    getCustomerPaymentDetails.mockResolvedValue(
      createPayment({ status: "RELEASED" }),
    );

    renderPage();

    await screen.findByText("Payment Successful");
  });

  it.each(["INITIATED", "AUTHORIZED"])(
    "keeps %s payments pending while booking awaits payment",
    async (status) => {
      getCustomerPaymentDetails.mockResolvedValue(
        createPayment({ status, paidAt: null }),
      );

      getCheckoutBookingDetails.mockResolvedValue(
        createBooking({ status: "AWAITING_PAYMENT" }),
      );

      renderPage();

      await screen.findByRole("button", {
        name: "Check Status",
      });

      expect(screen.getByText("Payment Pending Verification")).toBeTruthy();

      expect(screen.queryByText("Payment Successful")).toBeNull();

      expect(screen.queryByText("Retry Payment")).toBeNull();
    },
  );

  it("does not show success before booking confirmation", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ status: "AWAITING_PAYMENT" }),
    );

    renderPage();

    await screen.findByRole("button", {
      name: "Check Status",
    });

    expect(screen.queryByText("Payment Successful")).toBeNull();
  });

  it("supports manual verification from pending to successful", async () => {
    getCustomerPaymentDetails
      .mockResolvedValueOnce(createPayment({ status: "INITIATED" }))
      .mockResolvedValueOnce(createPayment());

    getCheckoutBookingDetails
      .mockResolvedValueOnce(createBooking({ status: "AWAITING_PAYMENT" }))
      .mockResolvedValueOnce(createBooking());

    renderPage();

    fireEvent.click(
      await screen.findByRole("button", {
        name: "Check Status",
      }),
    );

    await screen.findByText("Payment Successful");

    expect(getCustomerPaymentDetails).toHaveBeenCalledTimes(2);
  });

  it("allows retry for failed payments within a valid payment window", async () => {
    getCustomerPaymentDetails.mockResolvedValue(
      createPayment({ status: "FAILED", paidAt: null }),
    );

    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ status: "AWAITING_PAYMENT" }),
    );

    renderPage();

    await screen.findByText("Payment Failed");

    expect(
      screen
        .getByRole("link", {
          name: "Retry Payment",
        })
        .getAttribute("href"),
    ).toBe("/customer/payments/checkout/booking-001");
  });

  it("blocks retry after the payment deadline", async () => {
    getCustomerPaymentDetails.mockResolvedValue(
      createPayment({ status: "FAILED" }),
    );

    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({
        status: "AWAITING_PAYMENT",
        paymentDueAt: new Date(Date.now() - 1000).toISOString(),
      }),
    );

    renderPage();

    await screen.findByText("Payment Failed");

    expect(screen.queryByText("Retry Payment")).toBeNull();
  });

  it("blocks individual retry for recurring bookings", async () => {
    getCustomerPaymentDetails.mockResolvedValue(
      createPayment({ status: "FAILED" }),
    );

    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({
        status: "AWAITING_PAYMENT",
        seriesId: "series-001",
      }),
    );

    renderPage();

    await screen.findByText("Payment Failed");

    expect(screen.queryByText("Retry Payment")).toBeNull();
  });

  it("displays expired bookings without reporting payment success", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ status: "EXPIRED" }),
    );

    renderPage();

    await screen.findByText("Payment Verification Expired");

    expect(screen.queryByText("Payment Successful")).toBeNull();

    expect(screen.queryByText("Retry Payment")).toBeNull();
  });

  it.each(["REFUND_PENDING", "PARTIALLY_REFUNDED", "REFUNDED"])(
    "shows an updated status for %s payments",
    async (status) => {
      getCustomerPaymentDetails.mockResolvedValue(createPayment({ status }));

      renderPage();

      await screen.findByText("Payment Status Updated");

      expect(screen.queryByText("Payment Successful")).toBeNull();
    },
  );

  it("handles verification errors and supports manual recovery", async () => {
    getCustomerPaymentDetails
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(createPayment());

    renderPage();

    await screen.findByText("Unable to Verify Payment Status");

    expect(screen.queryByText("Retry Payment")).toBeNull();

    fireEvent.click(
      screen.getByRole("button", {
        name: "Check Status Again",
      }),
    );

    await screen.findByText("Payment Successful");
  });

  it("rejects a mismatched payment reference", async () => {
    getCustomerPaymentDetails.mockResolvedValue(
      createPayment({ paymentId: "another-payment" }),
    );

    renderPage();

    await screen.findByText("Unable to Verify Payment Status");
  });

  it("rejects a payment belonging to another booking", async () => {
    getCustomerPaymentDetails.mockResolvedValue(
      createPayment({ bookingId: "another-booking" }),
    );

    renderPage();

    await screen.findByText("Unable to Verify Payment Status");
  });

  it("rejects a non-customer booking response", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ viewerRole: "PROVIDER" }),
    );

    renderPage();

    await screen.findByText("Unable to Verify Payment Status");
  });

  it("handles missing checkout context without calling payment APIs", () => {
    window.sessionStorage.clear();

    renderPage();

    expect(screen.getByText(/Payment reference is unavailable/)).toBeTruthy();

    expect(getCustomerPaymentDetails).not.toHaveBeenCalled();

    expect(getCheckoutBookingDetails).not.toHaveBeenCalled();
  });

  it("handles invalid stored checkout context safely", () => {
    window.sessionStorage.setItem(CONTEXT_KEY, "invalid-json");

    renderPage();

    expect(screen.getByText("Unable to Verify Payment Status")).toBeTruthy();

    expect(getCustomerPaymentDetails).not.toHaveBeenCalled();
  });

  it("recovers the payment reference after page remount", async () => {
    const firstRender = renderPage();

    await screen.findByText("Payment Successful");

    firstRender.unmount();

    renderPage();

    await screen.findByText("Payment Successful");

    expect(getCustomerPaymentDetails).toHaveBeenCalledTimes(2);
  });

  it("automatically rechecks pending payment status", async () => {
    vi.useFakeTimers({
      toFake: ["setTimeout", "clearTimeout"],
    });

    getCustomerPaymentDetails
      .mockResolvedValueOnce(createPayment({ status: "INITIATED" }))
      .mockResolvedValueOnce(createPayment());

    getCheckoutBookingDetails
      .mockResolvedValueOnce(createBooking({ status: "AWAITING_PAYMENT" }))
      .mockResolvedValueOnce(createBooking());

    renderPage();

    await vi.advanceTimersByTimeAsync(0);

    expect(getCustomerPaymentDetails).toHaveBeenCalledTimes(1);

    await vi.advanceTimersByTimeAsync(5000);

    expect(getCustomerPaymentDetails).toHaveBeenCalledTimes(2);

    vi.useRealTimers();

    await waitFor(() => {
      expect(screen.getByText("Payment Successful")).toBeTruthy();
    });
  });

  it("verifies recurring capture and all booking confirmations", async () => {
    saveContext({ seriesId: "series-001" });

    getRecurringPaymentStatus.mockResolvedValue({
      paymentId: "payment-001",
      seriesId: "series-001",
      parentStatus: "CAPTURED",
      currency: "LKR",
      totalAmount: 9000,
      visits: [
        { bookingId: "booking-001", paymentId: "child-001", amount: 4500, refundedAmount: 0, status: "CAPTURED" },
        { bookingId: "booking-002", paymentId: "child-002", amount: 4500, refundedAmount: 0, status: "CAPTURED" },
      ],
    });

    getCheckoutBookingDetails.mockImplementation(async id =>
      createBooking({ id, seriesId: "series-001" })
    );

    renderPage();

    await screen.findByText("ALL VISITS CONFIRMED");

    expect(getRecurringPaymentStatus).toHaveBeenCalledWith("series-001");
    expect(getCheckoutBookingDetails).toHaveBeenCalledWith("booking-002");
    expect(getCustomerPaymentDetails).not.toHaveBeenCalled();
  });

  it("rejects mismatched recurring payment references", async () => {
    saveContext({ seriesId: "series-001" });

    getRecurringPaymentStatus.mockResolvedValue({
      paymentId: "wrong-payment",
      seriesId: "series-001",
      parentStatus: "CAPTURED",
    });

    renderPage();

    await waitFor(() => {
      expect(screen.queryByText("Checking payment status...")).toBeNull();
    });

    expect(screen.queryByText("ALL VISITS CONFIRMED")).toBeNull();
    expect(getCheckoutBookingDetails).not.toHaveBeenCalled();
  });
});
