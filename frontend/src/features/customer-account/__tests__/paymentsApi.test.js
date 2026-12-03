import { AxiosError } from "axios";
import { afterEach, describe, expect, it, vi } from "vitest";

import apiClient from "../../../shared/services/apiClient";

import {
  getReceipt,
  downloadReceipt,
  getRefunds,
} from "../services/paymentsApi";

const PAYMENT_ID = "payment/123";

const originalAdapter = apiClient.defaults.adapter;

function mockResponse(data) {
  const adapter = vi.fn(async (config) => ({
    data,
    status: 200,
    statusText: "OK",
    headers: {},
    config,
  }));

  apiClient.defaults.adapter = adapter;
  return adapter;
}

function mockError(status, data) {
  apiClient.defaults.adapter = vi.fn(async (config) => {
    throw new AxiosError(
      "Request failed",
      AxiosError.ERR_BAD_REQUEST,
      config,
      null,
      {
        data,
        status,
        statusText: "Request failed",
        headers: {},
        config,
      },
    );
  });
}

afterEach(() => {
  apiClient.defaults.adapter = originalAdapter;
  vi.restoreAllMocks();
});

describe("Shared customer payment API", () => {
  it("retrieves receipts using an encoded payment identifier", async () => {
    const receipt = {
      paymentId: PAYMENT_ID,
      receiptReference: "RCPT-001",
    };

    const adapter = mockResponse(receipt);

    expect(await getReceipt(PAYMENT_ID)).toEqual(receipt);

    expect(adapter.mock.calls[0][0].url).toBe(
      "/payments/payment%2F123/receipt",
    );
  });

  it("downloads a PDF receipt using the correct request contract", async () => {
    const pdf = new Blob(["%PDF-1.4"], {
      type: "application/pdf",
    });

    const adapter = mockResponse(pdf);

    expect(await downloadReceipt(PAYMENT_ID)).toBe(pdf);

    const config = adapter.mock.calls[0][0];

    expect(config.url).toBe(
      "/payments/payment%2F123/receipt/download",
    );

    expect(config.responseType).toBe("blob");
    expect(config.headers.get("Accept")).toBe("application/pdf");
  });

  it.each([
    [409, "PRICE_SNAPSHOT_MISSING"],
    [404, "RECEIPT_NOT_FOUND"],
    [404, "PAYMENT_NOT_FOUND"],
  ])("normalizes PDF error %s %s", async (status, code) => {
    mockError(
      status,
      new Blob(
        [JSON.stringify({ error: code })],
        { type: "application/json" },
      ),
    );

    await expect(downloadReceipt(PAYMENT_ID)).rejects.toMatchObject({
      status,
      code,
      message: "Failed to download receipt",
    });
  });

  it("handles non-JSON PDF errors safely", async () => {
    mockError(
      500,
      new Blob(["Internal server details"], {
        type: "text/html",
      }),
    );

    await expect(downloadReceipt(PAYMENT_ID)).rejects.toMatchObject({
      status: 500,
      code: "HTTP_ERROR",
      message: "Failed to download receipt",
    });
  });

  it("retrieves refund history using the requested pagination", async () => {
    const page = {
      content: [],
      page: 1,
      size: 10,
      totalElements: 11,
      totalPages: 2,
    };

    const adapter = mockResponse(page);

    expect(
      await getRefunds(PAYMENT_ID, { page: 1, size: 10 }),
    ).toEqual(page);

    expect(adapter.mock.calls[0][0].url).toBe(
      "/payments/payment%2F123/refunds?page=1&size=10",
    );
  });
});