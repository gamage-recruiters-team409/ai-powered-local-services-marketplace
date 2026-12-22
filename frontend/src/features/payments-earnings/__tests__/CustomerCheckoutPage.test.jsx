// @vitest-environment jsdom

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { MemoryRouter, Route, Routes } from "react-router-dom";

import CustomerCheckoutPage from "../pages/CustomerCheckoutPage";

import {
  getCheckoutBookingDetails,
  startCustomerCheckout,
  getRecurringPaymentQuote,
  startRecurringCheckout,
  getCustomerPaymentDetails,
} from "../services/paymentsEarningsApi";

vi.mock("../services/paymentsEarningsApi", () => ({
  getCheckoutBookingDetails: vi.fn(),
  startCustomerCheckout: vi.fn(),
  getRecurringPaymentQuote: vi.fn(),
  startRecurringCheckout: vi.fn(),
  getCustomerPaymentDetails: vi.fn(),
}));

vi.mock("../../../shared/layouts/customer", () => ({
  CustomerPage: ({ title, children }) => (
    <main>
      <h1>{title}</h1>
      {children}
    </main>
  ),
}));

function createBooking(overrides = {}) {
  return {
    id: "booking-001",
    ref: "BK-001",
    viewerRole: "CUSTOMER",
    status: "AWAITING_PAYMENT",
    serviceTitle: "Home Cleaning",
    providerId: "provider-001",
    seriesId: null,
    slotStart: "2026-12-10T04:30:00Z",
    acceptedAt: new Date(Date.now() - 60000).toISOString(),
    paymentDueAt: new Date(Date.now() + 3600000).toISOString(),
    price: {
      basePrice: 4000,
      totalPrice: 4500,
      currency: "LKR",
      addOns: [
        {
          addOnId: "addon-001",
          title: "Additional Cleaning",
          extraPrice: 500,
        },
      ],
    },
    ...overrides,
  };
}

function renderPage() {
  return render(
    <MemoryRouter initialEntries={["/customer/payments/checkout/booking-001"]}>
      <Routes>
        <Route
          path="/customer/payments/checkout/:bookingId"
          element={<CustomerCheckoutPage />}
        />
      </Routes>
    </MemoryRouter>,
  );
}

async function waitForBooking() {
  await screen.findByText("Home Cleaning");
}

function checkoutButton() {
  return screen.getByRole("button", {
    name: "Proceed to Secure Payment",
  });
}

describe("CustomerCheckoutPage", () => {
  beforeEach(() => {
    vi.resetAllMocks();

    getCheckoutBookingDetails.mockResolvedValue(createBooking());
  });

  afterEach(() => {
    cleanup();
  });

  it("loads booking details using the route booking ID", async () => {
    renderPage();

    await waitForBooking();

    expect(getCheckoutBookingDetails).toHaveBeenCalledWith("booking-001");

    expect(screen.getByText("BK-001")).toBeTruthy();
    expect(screen.getByText("provider-001")).toBeTruthy();
  });

  it("renders the authoritative booking price and add-ons", async () => {
    renderPage();

    await waitForBooking();

    expect(screen.getByText("Additional Cleaning")).toBeTruthy();

    expect(screen.getAllByText(/4,500\.00/).length).toBeGreaterThan(0);

    expect(checkoutButton().disabled).toBe(false);
  });

  it("renders the payment deadline countdown", async () => {
    renderPage();

    await waitForBooking();

    expect(screen.getByLabelText("Remaining payment time")).toBeTruthy();
  });

  it("disables checkout when the deadline has expired", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({
        paymentDueAt: new Date(Date.now() - 1000).toISOString(),
      }),
    );

    renderPage();

    await waitForBooking();

    expect(
      screen.getByRole("button", {
        name: "Payment Deadline Expired",
      }).disabled,
    ).toBe(true);

    expect(startCustomerCheckout).not.toHaveBeenCalled();
  });

  it("loads the recurring quote without initiating individual checkout", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ seriesId: "series-001" }),
    );

    getRecurringPaymentQuote.mockResolvedValue({
      seriesId: "series-001",
      currency: "LKR",
      totalAmount: 9000,
      paymentDueAt: new Date(Date.now() + 3600000).toISOString(),
      visits: [
        { bookingId: "booking-001", amount: 4500 },
        { bookingId: "booking-002", amount: 4500 },
      ],
    });

    renderPage();

    await screen.findByText("Total Series Amount");

    expect(screen.getByText(/9,000\.00/)).toBeTruthy();
    expect(getRecurringPaymentQuote).toHaveBeenCalledWith("series-001");
    expect(startCustomerCheckout).not.toHaveBeenCalled();
    expect(checkoutButton().disabled).toBe(false);
  });

  it("rejects inconsistent recurring quote totals", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ seriesId: "series-001" }),
    );

    getRecurringPaymentQuote.mockResolvedValue({
      seriesId: "series-001",
      currency: "LKR",
      totalAmount: 100,
      paymentDueAt: new Date(Date.now() + 3600000).toISOString(),
      visits: [{ bookingId: "booking-001", amount: 4500 }],
    });

    renderPage();

    await screen.findByRole("alert");

    expect(startRecurringCheckout).not.toHaveBeenCalled();
    expect(startCustomerCheckout).not.toHaveBeenCalled();
  });

  it("disables checkout for bookings not awaiting payment", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ status: "CONFIRMED" }),
    );

    renderPage();

    await waitForBooking();

    expect(checkoutButton().disabled).toBe(true);
  });

  it("disables checkout when the payment deadline is missing", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ paymentDueAt: null }),
    );

    renderPage();

    await waitForBooking();

    expect(checkoutButton().disabled).toBe(true);
  });

  it("disables checkout when trusted pricing is unavailable", async () => {
    getCheckoutBookingDetails.mockResolvedValue(createBooking({ price: null }));

    renderPage();

    await waitForBooking();

    expect(checkoutButton().disabled).toBe(true);
  });

  it("rejects a booking response belonging to another booking", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ id: "another-booking" }),
    );

    renderPage();

    await screen.findByText(
      "Unable to load booking details. Please try again.",
    );

    expect(startCustomerCheckout).not.toHaveBeenCalled();
  });

  it("rejects a non-customer booking response", async () => {
    getCheckoutBookingDetails.mockResolvedValue(
      createBooking({ viewerRole: "PROVIDER" }),
    );

    renderPage();

    await screen.findByText(
      "Unable to load booking details. Please try again.",
    );
  });

  it("supports retry after a booking retrieval error", async () => {
    getCheckoutBookingDetails
      .mockRejectedValueOnce(new Error("Network error"))
      .mockResolvedValueOnce(createBooking());

    renderPage();

    fireEvent.click(
      await screen.findByRole("button", {
        name: "Try Again",
      }),
    );

    await waitForBooking();

    expect(getCheckoutBookingDetails).toHaveBeenCalledTimes(2);
  });

  it("displays checkout errors and enables safe retry", async () => {
    startCustomerCheckout.mockRejectedValue({
      response: {
        data: {
          message: "Checkout recovery is pending. Retry later.",
        },
      },
    });

    renderPage();

    await waitForBooking();

    fireEvent.click(checkoutButton());

    await screen.findByText("Checkout recovery is pending. Retry later.");

    expect(
      screen.getByRole("button", {
        name: "Retry Secure Payment",
      }).disabled,
    ).toBe(false);

    expect(startCustomerCheckout).toHaveBeenCalledWith("booking-001");
  });

  it("prevents duplicate checkout submissions", async () => {
    let resolveCheckout;

    startCustomerCheckout.mockReturnValue(
      new Promise((resolve) => {
        resolveCheckout = resolve;
      }),
    );

    renderPage();

    await waitForBooking();

    fireEvent.click(checkoutButton());

    const pendingButton = screen.getByRole("button", {
      name: "Opening Secure Payment...",
    });

    expect(pendingButton.disabled).toBe(true);

    fireEvent.click(pendingButton);

    expect(startCustomerCheckout).toHaveBeenCalledTimes(1);

    resolveCheckout(null);

    await screen.findByText("Unable to Start Payment");
  });

  it("rejects an untrusted checkout redirect destination", async () => {
    startCustomerCheckout.mockResolvedValue({
      paymentId: "payment-001",
      state: "CHECKOUT_READY",
      checkoutUrl: "https://example.com/checkout",
    });

    renderPage();

    await waitForBooking();

    fireEvent.click(checkoutButton());

    await screen.findByText("Unable to Start Payment");
  });

  it("verifies pending payments through the backend", async () => {
    startCustomerCheckout.mockResolvedValue({
      paymentId: "payment-001",
      state: "PAYMENT_VERIFICATION_PENDING",
      checkoutUrl: null,
    });

    getCustomerPaymentDetails.mockResolvedValue({
      paymentId: "payment-001",
      bookingId: "booking-001",
      status: "CAPTURED",
    });

    renderPage();

    await waitForBooking();

    fireEvent.click(checkoutButton());

    await screen.findByText("Payment Status Verified");

    expect(getCustomerPaymentDetails).toHaveBeenCalledWith("payment-001");

    expect(checkoutButton().disabled).toBe(true);
  });

  it("does not report success while payment verification is pending", async () => {
    startCustomerCheckout.mockResolvedValue({
      paymentId: "payment-001",
      state: "PAYMENT_VERIFICATION_PENDING",
      checkoutUrl: null,
    });

    getCustomerPaymentDetails.mockResolvedValue({
      paymentId: "payment-001",
      bookingId: "booking-001",
      status: "INITIATED",
    });

    renderPage();

    await waitForBooking();

    fireEvent.click(checkoutButton());

    await screen.findByText("Processing Payment");

    await waitFor(() => {
      expect(getCustomerPaymentDetails).toHaveBeenCalledWith("payment-001");
    });

    expect(screen.queryByText("Payment Status Verified")).toBeNull();

    expect(
      screen.getByRole("button", {
        name: "Verifying Payment...",
      }).disabled,
    ).toBe(true);
  });

  it("displays a verified failed payment without enabling resubmission", async () => {
    startCustomerCheckout.mockResolvedValue({
      paymentId: "payment-001",
      state: "PAYMENT_VERIFICATION_PENDING",
      checkoutUrl: null,
    });

    getCustomerPaymentDetails.mockResolvedValue({
      paymentId: "payment-001",
      bookingId: "booking-001",
      status: "FAILED",
    });

    renderPage();

    await waitForBooking();

    fireEvent.click(checkoutButton());

    await screen.findByText("Payment Failed");

    expect(checkoutButton().disabled).toBe(true);
  });
});
