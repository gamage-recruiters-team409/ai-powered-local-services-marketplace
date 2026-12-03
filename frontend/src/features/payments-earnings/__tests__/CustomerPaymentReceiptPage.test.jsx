// @vitest-environment jsdom

import {
  act,
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";

import { MemoryRouter, Route, Routes, useNavigate } from "react-router-dom";

import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

import CustomerPaymentReceiptPage from "../pages/CustomerPaymentReceiptPage";

import {
  getCustomerPaymentReceiptDetails,
  downloadCustomerPaymentReceipt,
} from "../services/paymentsEarningsApi";

vi.mock("../services/paymentsEarningsApi", () => ({
  getCustomerPaymentReceiptDetails: vi.fn(),
  downloadCustomerPaymentReceipt: vi.fn(),
}));

const PAYMENT_ID = "payment-123";

const RECEIPT_DETAILS = {
  receipt: {
    receiptReference: "RCPT-2026-001",
    paymentId: PAYMENT_ID,
    bookingId: "booking-456",
    amount: 2500,
    currency: "LKR",
    paidAt: "2026-12-01T03:00:00Z",
  },
  bookingReference: "BK-456",
  serviceTitle: null,
  serviceCategory: null,
  customerName: null,
  providerName: null,
  providerId: "provider-123",
  paymentMethod: null,
  items: [
    {
      description: "Verified booking payment",
      amount: 2500,
    },
  ],
};

function renderPage() {
  return render(
    <MemoryRouter
      initialEntries={[`/customer/account/payments/${PAYMENT_ID}/receipt`]}
    >
      <Routes>
        <Route
          path="/customer/account/payments/:paymentId/receipt"
          element={<CustomerPaymentReceiptPage />}
        />
      </Routes>
    </MemoryRouter>,
  );
}

function ReceiptNavigationTest() {
  const navigate = useNavigate();

  return (
    <>
      <button
        onClick={() =>
          navigate("/customer/account/payments/payment-456/receipt")
        }
      >
        Switch Payment
      </button>
      <CustomerPaymentReceiptPage />
    </>
  );
}

function renderNavigationPage() {
  return render(
    <MemoryRouter
      initialEntries={[`/customer/account/payments/${PAYMENT_ID}/receipt`]}
    >
      <Routes>
        <Route
          path="/customer/account/payments/:paymentId/receipt"
          element={<ReceiptNavigationTest />}
        />
      </Routes>
    </MemoryRouter>,
  );
}

beforeEach(() => {
  vi.resetAllMocks();

  getCustomerPaymentReceiptDetails.mockResolvedValue(RECEIPT_DETAILS);
});

afterEach(() => {
  cleanup();
  vi.restoreAllMocks();
});

describe("CustomerPaymentReceiptPage", () => {
  it("loads the receipt using the route payment identifier", async () => {
    renderPage();

    expect(await screen.findByText("RCPT-2026-001")).toBeTruthy();

    expect(getCustomerPaymentReceiptDetails).toHaveBeenCalledWith(PAYMENT_ID);
  });

  it("renders verified booking and provider identifiers", async () => {
    renderPage();

    expect(await screen.findByText("BK-456")).toBeTruthy();

    expect(screen.getByText("provider-123")).toBeTruthy();

    expect(screen.getByText(PAYMENT_ID)).toBeTruthy();
  });

  it("renders the verified payment breakdown and total", async () => {
    renderPage();

    expect(await screen.findByText("Verified booking payment")).toBeTruthy();

    expect(screen.getByText("Total Paid")).toBeTruthy();

    expect(screen.getAllByText(/2,500\.00/)).toHaveLength(2);
  });

  it("does not fabricate unavailable receipt information", async () => {
    renderPage();

    await screen.findByText("RCPT-2026-001");

    expect(screen.getAllByText("Not available")).toHaveLength(5);

    expect(screen.queryByText("Platform Fee")).toBeNull();

    expect(screen.queryByText("Taxes")).toBeNull();
  });

  it("displays a loading state while awaiting receipt details", () => {
    getCustomerPaymentReceiptDetails.mockReturnValue(new Promise(() => {}));

    renderPage();

    expect(screen.getByText("Loading payment receipt...")).toBeTruthy();

    expect(
      screen.queryByRole("button", {
        name: "Download PDF Receipt",
      }),
    ).toBeNull();
  });

  it("displays an error when receipt retrieval fails", async () => {
    getCustomerPaymentReceiptDetails.mockRejectedValue(
      new Error("Receipt unavailable"),
    );

    renderPage();

    expect(await screen.findByText("Unable to Load Receipt")).toBeTruthy();

    expect(
      screen.queryByRole("button", {
        name: "Download PDF Receipt",
      }),
    ).toBeNull();
  });

  it.each(["RECEIPT_NOT_FOUND", "PAYMENT_NOT_FOUND"])(
    "handles receipt retrieval error %s safely",
    async (code) => {
      getCustomerPaymentReceiptDetails.mockRejectedValue({
        status: 404,
        code,
        message: "Internal backend error details",
      });

      renderPage();

      expect(
        await screen.findByText(
          "No receipt is available for this payment yet.",
        ),
      ).toBeTruthy();

      expect(screen.queryByText("Internal backend error details")).toBeNull();

      expect(
        screen.queryByRole("button", { name: "Download PDF Receipt" }),
      ).toBeNull();
    },
  );

  it("allows retry after a receipt retrieval failure", async () => {
    getCustomerPaymentReceiptDetails
      .mockRejectedValueOnce(new Error("Temporary error"))
      .mockResolvedValueOnce(RECEIPT_DETAILS);

    renderPage();

    await screen.findByText("Unable to Load Receipt");

    fireEvent.click(
      screen.getByRole("button", {
        name: "Try Again",
      }),
    );

    expect(await screen.findByText("RCPT-2026-001")).toBeTruthy();

    expect(getCustomerPaymentReceiptDetails).toHaveBeenCalledTimes(2);
  });

  it("rejects receipt details belonging to another payment", async () => {
    getCustomerPaymentReceiptDetails.mockResolvedValue({
      ...RECEIPT_DETAILS,
      receipt: {
        ...RECEIPT_DETAILS.receipt,
        paymentId: "different-payment",
      },
    });

    renderPage();

    expect(await screen.findByText("Unable to Load Receipt")).toBeTruthy();

    expect(screen.queryByText("RCPT-2026-001")).toBeNull();
  });

  it("rejects malformed receipt breakdown data", async () => {
    getCustomerPaymentReceiptDetails.mockResolvedValue({
      ...RECEIPT_DETAILS,
      items: null,
    });

    renderPage();

    expect(await screen.findByText("Unable to Load Receipt")).toBeTruthy();
  });

  it("ignores a superseded receipt response after navigation", async () => {
    let resolveOldReceipt;

    getCustomerPaymentReceiptDetails
      .mockReturnValueOnce(new Promise((resolve) => {
        resolveOldReceipt = resolve;
      }))
      .mockResolvedValueOnce({
        ...RECEIPT_DETAILS,
        receipt: {
          ...RECEIPT_DETAILS.receipt,
          paymentId: "payment-456",
          receiptReference: "RCPT-2026-002",
        },
      });

    renderNavigationPage();

    fireEvent.click(screen.getByRole("button", {
      name: "Switch Payment",
    }));

    await screen.findByText("RCPT-2026-002");

    await act(async () => {
      resolveOldReceipt(RECEIPT_DETAILS);
    });

    expect(screen.getByText("RCPT-2026-002")).toBeTruthy();
    expect(screen.queryByText("RCPT-2026-001")).toBeNull();
  });

  it("clears previous receipt data when the payment identifier changes", async () => {
    let resolveNextReceipt;

    const nextReceipt = {
      ...RECEIPT_DETAILS,
      receipt: {
        ...RECEIPT_DETAILS.receipt,
        paymentId: "payment-456",
        receiptReference: "RCPT-2026-002",
      },
    };

    getCustomerPaymentReceiptDetails
      .mockResolvedValueOnce(RECEIPT_DETAILS)
      .mockReturnValueOnce(new Promise((resolve) => {
        resolveNextReceipt = resolve;
      }));

    renderNavigationPage();

    await screen.findByText("RCPT-2026-001");

    fireEvent.click(screen.getByRole("button", {
      name: "Switch Payment",
    }));

    expect(screen.queryByText("RCPT-2026-001")).toBeNull();
    expect(screen.getByText("Loading payment receipt...")).toBeTruthy();
    expect(screen.queryByRole("button", {
      name: "Download PDF Receipt",
    })).toBeNull();

    await act(async () => {
      resolveNextReceipt(nextReceipt);
    });

    expect(await screen.findByText("RCPT-2026-002")).toBeTruthy();
    expect(screen.queryByText("RCPT-2026-001")).toBeNull();
    expect(getCustomerPaymentReceiptDetails).toHaveBeenLastCalledWith("payment-456");
    expect(screen.getByRole("button", {
      name: "Download PDF Receipt",
    }).disabled).toBe(false);
  });

  it("provides navigation back to payment history", async () => {
    renderPage();

    await screen.findByText("RCPT-2026-001");

    expect(
      screen
        .getByRole("link", {
          name: "Back to Payments",
        })
        .getAttribute("href"),
    ).toBe("/customer/account/payments");
  });

  it("downloads the PDF receipt returned by the backend", async () => {
    const originalCreate = Object.getOwnPropertyDescriptor(
      window.URL,
      "createObjectURL",
    );

    const originalRevoke = Object.getOwnPropertyDescriptor(
      window.URL,
      "revokeObjectURL",
    );

    const createObjectURL = vi.fn(() => "blob:verified-receipt");

    const revokeObjectURL = vi.fn();

    Object.defineProperty(window.URL, "createObjectURL", {
      configurable: true,
      value: createObjectURL,
    });

    Object.defineProperty(window.URL, "revokeObjectURL", {
      configurable: true,
      value: revokeObjectURL,
    });

    const clickSpy = vi
      .spyOn(HTMLAnchorElement.prototype, "click")
      .mockImplementation(() => {});

    const pdf = new Blob(["%PDF-1.4 test receipt"], {
      type: "application/pdf",
    });

    downloadCustomerPaymentReceipt.mockResolvedValue(pdf);

    try {
      renderPage();

      fireEvent.click(
        await screen.findByRole("button", {
          name: "Download PDF Receipt",
        }),
      );

      await waitFor(() => {
        expect(downloadCustomerPaymentReceipt).toHaveBeenCalledWith(PAYMENT_ID);

        expect(createObjectURL).toHaveBeenCalledWith(pdf);
        expect(clickSpy).toHaveBeenCalledTimes(1);
      });

      await waitFor(
        () => {
          expect(revokeObjectURL).toHaveBeenCalledWith("blob:verified-receipt");
        },
        { timeout: 2000 },
      );
    } finally {
      if (originalCreate) {
        Object.defineProperty(window.URL, "createObjectURL", originalCreate);
      } else {
        delete window.URL.createObjectURL;
      }

      if (originalRevoke) {
        Object.defineProperty(window.URL, "revokeObjectURL", originalRevoke);
      } else {
        delete window.URL.revokeObjectURL;
      }
    }
  });

  it("rejects a non-PDF download response", async () => {
    downloadCustomerPaymentReceipt.mockResolvedValue(
      new Blob(['{"error":"Receipt unavailable"}'], {
        type: "application/json",
      }),
    );

    renderPage();

    fireEvent.click(
      await screen.findByRole("button", {
        name: "Download PDF Receipt",
      }),
    );

    expect(
      await screen.findByText(
        "Unable to download the PDF receipt. Please try again.",
      ),
    ).toBeTruthy();
  });

  it("handles a failed PDF download request", async () => {
    downloadCustomerPaymentReceipt.mockRejectedValue(
      new Error("Download failed"),
    );

    renderPage();

    fireEvent.click(
      await screen.findByRole("button", {
        name: "Download PDF Receipt",
      }),
    );

    expect(
      await screen.findByText(
        "Unable to download the PDF receipt. Please try again.",
      ),
    ).toBeTruthy();
  });

  it.each([
    [409, "PRICE_SNAPSHOT_MISSING", "The PDF for this receipt isn't available yet."],
    [404, "RECEIPT_NOT_FOUND", "No receipt is available for this payment yet."],
    [404, "PAYMENT_NOT_FOUND", "No receipt is available for this payment yet."],
  ])("handles PDF download error %s %s safely", async (status, code, message) => {
    downloadCustomerPaymentReceipt.mockRejectedValue({
      status,
      code,
      message: "Internal backend error details",
    });

    renderPage();

    fireEvent.click(
      await screen.findByRole("button", {
        name: "Download PDF Receipt",
      }),
    );

    expect(await screen.findByText(message)).toBeTruthy();
    expect(screen.queryByText("Internal backend error details")).toBeNull();
    expect(screen.getByRole("button", {
      name: "Download PDF Receipt",
    }).disabled).toBe(false);
  });

  it("prevents duplicate download requests while downloading", async () => {
    downloadCustomerPaymentReceipt.mockReturnValue(new Promise(() => {}));

    renderPage();

    const button = await screen.findByRole("button", {
      name: "Download PDF Receipt",
    });

    fireEvent.click(button);
    fireEvent.click(button);

    expect(button.disabled).toBe(true);

    expect(downloadCustomerPaymentReceipt).toHaveBeenCalledTimes(1);
  });
});
