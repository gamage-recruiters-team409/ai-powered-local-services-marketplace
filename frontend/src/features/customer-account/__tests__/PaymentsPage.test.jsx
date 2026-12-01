// @vitest-environment jsdom
import { cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { AxiosError } from 'axios';
import { MemoryRouter } from 'react-router-dom';
import { afterEach, describe, expect, it, vi } from 'vitest';
import apiClient from '../../../shared/services/apiClient';
import { PaymentsPage } from '../pages/PaymentsPage';
import * as paymentsApi from '../services/paymentsApi';

vi.mock('../services/paymentsApi');

afterEach(() => {
  cleanup();
  vi.clearAllMocks();
});

const mockPaymentsResponse = {
  content: [
    {
      paymentId: 'pay-1',
      bookingId: 'bk-1042',
      amount: 6500,
      currency: 'LKR',
      status: 'CAPTURED',
      refundedAmount: 0,
      paidAt: '2026-10-12T10:00:00Z',
      receiptReference: 'RCPT-2026-001',
      refundStatus: null,
      refundReference: null,
      createdAt: '2026-10-12T09:50:00Z',
    },
    {
      paymentId: 'pay-2',
      bookingId: 'bk-1038',
      amount: 12000,
      currency: 'LKR',
      status: 'REFUND_PENDING',
      refundedAmount: 12000,
      paidAt: '2026-09-28T14:35:00Z',
      receiptReference: 'RCPT-2026-002',
      refundStatus: 'PROCESSING',
      refundReference: 'REF-REV-8801',
      createdAt: '2026-09-28T14:30:00Z',
    },
    {
      paymentId: 'pay-3',
      bookingId: 'bk-1027',
      amount: 9500,
      currency: 'LKR',
      status: 'PARTIALLY_REFUNDED',
      refundedAmount: 3000,
      paidAt: '2026-09-02T09:20:00Z',
      receiptReference: 'RCPT-2026-003',
      refundStatus: 'COMPLETED',
      refundReference: 'REF-REV-8802',
      createdAt: '2026-09-02T09:15:00Z',
    },
    {
      paymentId: 'pay-4',
      bookingId: 'bk-1019',
      amount: 15200,
      currency: 'LKR',
      status: 'FAILED',
      refundedAmount: 0,
      paidAt: null,
      receiptReference: null,
      refundStatus: null,
      refundReference: null,
      createdAt: '2026-08-18T16:00:00Z',
    },
    {
      paymentId: 'pay-5',
      bookingId: 'bk-1050',
      amount: 4800,
      currency: 'LKR',
      status: 'INITIATED',
      refundedAmount: 0,
      paidAt: null,
      receiptReference: null,
      refundStatus: null,
      refundReference: null,
      createdAt: '2026-08-01T12:00:00Z',
    },
  ],
  page: 0,
  size: 5,
  totalElements: 14,
  totalPages: 3,
};

describe('PaymentsPage', () => {
  it('renders empty state when there are no payments', async () => {
    paymentsApi.getMyPayments.mockResolvedValueOnce({
      content: [],
      page: 0,
      size: 10,
      totalElements: 0,
      totalPages: 0,
    });

    render(
      <MemoryRouter>
        <PaymentsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText(/no payments yet/i)).toBeTruthy();
      expect(screen.getByRole('link', { name: /browse services/i }).getAttribute('href')).toBe('/search');
    });
  });

  it('renders payment rows with correct status mappings and disabled links', async () => {
    paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);

    render(
      <MemoryRouter>
        <PaymentsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      expect(screen.getByText(/#BK-1027/i)).toBeTruthy();
      expect(screen.getByText(/#BK-1019/i)).toBeTruthy();
    });

    // Payment status mappings
    expect(screen.getAllByText('Paid').length).toBeGreaterThan(0);
    expect(screen.getByText('Partially refunded')).toBeTruthy();
    expect(screen.getByText('Failed')).toBeTruthy();
    expect(screen.getByText('Pending')).toBeTruthy();

    // Refund status mappings
    expect(screen.getByText('Processing')).toBeTruthy();
    expect(screen.getByText(/requested 12,000 lkr/i)).toBeTruthy();
    expect(screen.getByText(/refunded 3,000 of 9,500 lkr/i)).toBeTruthy();

    // Receipt references
    expect(screen.getByText('RCPT-2026-001')).toBeTruthy();
    expect(screen.getByText('RCPT-2026-002')).toBeTruthy();

    // Refund references
    expect(screen.getByText('REF-REV-8801')).toBeTruthy();
    expect(screen.getByText('REF-REV-8802')).toBeTruthy();

    // Date (paidAt) formatting
    expect(screen.getByText('12 Oct 2026')).toBeTruthy();

    // Receipt buttons: enabled for CAPTURED, REFUND_PENDING (receipt ref exists), PARTIALLY_REFUNDED
    const receiptBtns = screen.getAllByTestId('Link_ViewReceipt');
    // pay-1 (CAPTURED) -> enabled
    expect(receiptBtns[0].hasAttribute('disabled')).toBe(false);
    // pay-2 (REFUND_PENDING) -> NOT in RECEIPT_ELIGIBLE -> disabled
    expect(receiptBtns[1].hasAttribute('disabled')).toBe(true);
    expect(receiptBtns[1].getAttribute('title')).toBe('Not available yet');
    // pay-3 (PARTIALLY_REFUNDED) -> enabled
    expect(receiptBtns[2].hasAttribute('disabled')).toBe(false);
    // pay-4 (FAILED) -> disabled
    expect(receiptBtns[3].hasAttribute('disabled')).toBe(true);
    // pay-5 (INITIATED) -> disabled
    expect(receiptBtns[4].hasAttribute('disabled')).toBe(true);

    // Refund details buttons: enabled for pay-2 (REFUND_PENDING) and pay-3 (PARTIALLY_REFUNDED)
    const refundDetailBtns = screen.getAllByTestId('Link_ViewRefundDetails');
    // pay-2 (REFUND_PENDING) -> enabled
    expect(refundDetailBtns[0].hasAttribute('disabled')).toBe(false);
    // pay-3 (PARTIALLY_REFUNDED) -> enabled
    expect(refundDetailBtns[1].hasAttribute('disabled')).toBe(false);

    // Pagination summary
    expect(screen.getByText(/showing 1-5 of 14 payments/i)).toBeTruthy();
  });

  it('navigates to next page on pagination click', async () => {
    paymentsApi.getMyPayments.mockResolvedValue(mockPaymentsResponse);

    render(
      <MemoryRouter>
        <PaymentsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
    });

    const nextBtn = screen.getByRole('button', { name: /next page/i });
    fireEvent.click(nextBtn);

    await waitFor(() => {
      expect(paymentsApi.getMyPayments).toHaveBeenCalledWith(1, 10);
    });
  });

  it('renders all refundStatus values and handles unknown refundStatus gracefully', async () => {
    paymentsApi.getMyPayments.mockResolvedValueOnce({
      content: [
        {
          paymentId: 'pay-rev',
          bookingId: 'bk-1',
          amount: 5000,
          currency: 'LKR',
          status: 'PARTIALLY_REFUNDED',
          refundedAmount: 1000,
          paidAt: '2026-10-01T10:00:00Z',
          receiptReference: 'RCPT-REV',
          refundStatus: 'UNDER_REVIEW',
          refundReference: 'REF-REV',
          createdAt: '2026-10-01T09:00:00Z',
        },
        {
          paymentId: 'pay-fail',
          bookingId: 'bk-2',
          amount: 6000,
          currency: 'LKR',
          status: 'CAPTURED',
          refundedAmount: 0,
          paidAt: '2026-10-02T10:00:00Z',
          receiptReference: 'RCPT-FAIL',
          refundStatus: 'FAILED',
          refundReference: 'REF-FAIL',
          createdAt: '2026-10-02T09:00:00Z',
        },
        {
          paymentId: 'pay-unk',
          bookingId: 'bk-3',
          amount: 7000,
          currency: 'LKR',
          status: 'CAPTURED',
          refundedAmount: 0,
          paidAt: '2026-10-03T10:00:00Z',
          receiptReference: 'RCPT-UNK',
          refundStatus: 'ESCALATED_TO_SUPPORT',
          refundReference: 'REF-UNK',
          createdAt: '2026-10-03T09:00:00Z',
        },
      ],
      page: 0,
      size: 10,
      totalElements: 3,
      totalPages: 1,
    });

    render(
      <MemoryRouter>
        <PaymentsPage />
      </MemoryRouter>
    );

    await waitFor(() => {
      expect(screen.getByText('Under review')).toBeTruthy();
      expect(screen.getByText('Failed')).toBeTruthy();
      expect(screen.getByText('Escalated To Support')).toBeTruthy();
    });
  });

  describe('ReceiptModal integration', () => {
    it('opens receipt modal when clicking View receipt on an eligible payment', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getReceipt.mockResolvedValueOnce({
        receiptReference: 'RCPT-2026-001',
        paymentId: 'pay-1',
        bookingId: 'bk-1042',
        amount: 6500,
        currency: 'LKR',
        paidAt: '2026-10-12T10:00:00Z',
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      // Click the first enabled receipt button (pay-1, CAPTURED)
      const receiptBtns = screen.getAllByTestId('Link_ViewReceipt');
      fireEvent.click(receiptBtns[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /payment receipt/i })).toBeTruthy();
      });

      expect(paymentsApi.getReceipt).toHaveBeenCalledWith('pay-1');

      const dialog = screen.getByRole('dialog', { name: /payment receipt/i });
      await waitFor(() => {
        expect(within(dialog).getByText('RCPT-2026-001')).toBeTruthy();
        expect(within(dialog).getByText(/6,500/)).toBeTruthy();
      });
    });

    it('shows 404 message when receipt is not found', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getReceipt.mockRejectedValueOnce({ status: 404 });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      const receiptBtns = screen.getAllByTestId('Link_ViewReceipt');
      fireEvent.click(receiptBtns[0]);

      await waitFor(() => {
        const dialog = screen.getByRole('dialog', { name: /payment receipt/i });
        expect(within(dialog).getByText('No receipt is available for this payment yet.')).toBeTruthy();
      });
    });

    it('downloads PDF when clicking Download PDF button', async () => {
      const fakeBlob = new Blob(['fake-pdf'], { type: 'application/pdf' });
      const fakeUrl = 'blob:http://localhost/fake-pdf-url';

      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getReceipt.mockResolvedValueOnce({
        receiptReference: 'RCPT-2026-001',
        paymentId: 'pay-1',
        bookingId: 'bk-1042',
        amount: 6500,
        currency: 'LKR',
        paidAt: '2026-10-12T10:00:00Z',
      });
      paymentsApi.downloadReceipt.mockResolvedValueOnce(fakeBlob);

      const createObjectURLSpy = vi.fn(() => fakeUrl);
      const revokeObjectURLSpy = vi.fn();
      window.URL.createObjectURL = createObjectURLSpy;
      window.URL.revokeObjectURL = revokeObjectURLSpy;

      const clickSpy = vi.fn();
      const originalCreateElement = document.createElement.bind(document);
      vi.spyOn(document, 'createElement').mockImplementation((tag) => {
        const el = originalCreateElement(tag);
        if (tag === 'a') {
          el.click = clickSpy;
        }
        return el;
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      const receiptBtns = screen.getAllByTestId('Link_ViewReceipt');
      fireEvent.click(receiptBtns[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /payment receipt/i })).toBeTruthy();
      });

      const dialog = screen.getByRole('dialog', { name: /payment receipt/i });
      await waitFor(() => {
        expect(within(dialog).getByText('RCPT-2026-001')).toBeTruthy();
      });

      const downloadBtn = within(dialog).getByRole('button', { name: /download pdf/i });
      fireEvent.click(downloadBtn);

      await waitFor(() => {
        expect(paymentsApi.downloadReceipt).toHaveBeenCalledWith('pay-1');
        expect(createObjectURLSpy).toHaveBeenCalledWith(fakeBlob);
        expect(clickSpy).toHaveBeenCalled();
        expect(revokeObjectURLSpy).toHaveBeenCalledWith(fakeUrl);
      });

      document.createElement.mockRestore();
    });

    async function runRealDownloadFailureTest({
      status,
      statusText,
      contentType,
      body,
      expectedMessage,
      absentPattern,
    }) {
      const textBody = typeof body === 'string' ? body : JSON.stringify(body);
      const errorBlob = new Blob([textBody], { type: contentType });
      if (typeof errorBlob.text !== 'function') {
        errorBlob.text = async () => textBody;
      }

      const { downloadReceipt: realDownloadReceipt } = await vi.importActual('../services/paymentsApi');
      paymentsApi.downloadReceipt.mockImplementationOnce(realDownloadReceipt);

      const previousAdapter = apiClient.defaults.adapter;
      apiClient.defaults.adapter = (config) =>
        Promise.reject(
          new AxiosError(
            `Request failed with status code ${status}`,
            status >= 400 && status < 500 ? AxiosError.ERR_BAD_REQUEST : AxiosError.ERR_BAD_RESPONSE,
            config,
            {},
            {
              status,
              statusText,
              headers: { 'content-type': contentType },
              data: errorBlob,
              config,
            }
          )
        );

      try {
        paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
        paymentsApi.getReceipt.mockResolvedValueOnce({
          receiptReference: 'RCPT-2026-001',
          paymentId: 'pay-1',
          bookingId: 'bk-1042',
          amount: 6500,
          currency: 'LKR',
          paidAt: '2026-10-12T10:00:00Z',
        });

        render(
          <MemoryRouter>
            <PaymentsPage />
          </MemoryRouter>
        );

        await waitFor(() => {
          expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
        });

        fireEvent.click(screen.getAllByTestId('Link_ViewReceipt')[0]);

        await waitFor(() => {
          expect(screen.getByRole('dialog', { name: /payment receipt/i })).toBeTruthy();
        });

        const dialog = screen.getByRole('dialog', { name: /payment receipt/i });
        await waitFor(() => {
          expect(within(dialog).getByText('RCPT-2026-001')).toBeTruthy();
        });

        fireEvent.click(within(dialog).getByRole('button', { name: /download pdf/i }));

        await waitFor(() => {
          expect(within(dialog).getByText(expectedMessage)).toBeTruthy();
        });
        if (absentPattern) {
          expect(within(dialog).queryByText(absentPattern)).toBeNull();
        }
      } finally {
        apiClient.defaults.adapter = previousAdapter;
      }
    }

    it('shows friendly message when receipt download returns 409 PRICE_SNAPSHOT_MISSING blob through real apiClient', async () => {
      await runRealDownloadFailureTest({
        status: 409,
        statusText: 'Conflict',
        contentType: 'application/json',
        body: {
          status: 409,
          error: 'PRICE_SNAPSHOT_MISSING',
          message: 'This booking has no captured price and cannot be paid',
        },
        expectedMessage: "The PDF for this receipt isn't available yet.",
        absentPattern: /captured price/i,
      });
    });

    it('shows friendly message when receipt download returns 404 RECEIPT_NOT_FOUND blob through real apiClient', async () => {
      await runRealDownloadFailureTest({
        status: 404,
        statusText: 'Not Found',
        contentType: 'application/json',
        body: {
          status: 404,
          error: 'RECEIPT_NOT_FOUND',
          message: 'Payment receipt is not available',
        },
        expectedMessage: 'No receipt is available for this payment yet.',
        absentPattern: /Payment receipt is not available/i,
      });
    });

    it('shows generic message when receipt download returns 500 non-JSON blob through real apiClient', async () => {
      await runRealDownloadFailureTest({
        status: 500,
        statusText: 'Internal Server Error',
        contentType: 'text/html',
        body: '<html>500 Internal Server Error</html>',
        expectedMessage: 'Failed to download receipt. Please try again.',
        absentPattern: /Internal Server Error/i,
      });
    });

    it('closes receipt modal when Close is clicked', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getReceipt.mockResolvedValueOnce({
        receiptReference: 'RCPT-2026-001',
        paymentId: 'pay-1',
        bookingId: 'bk-1042',
        amount: 6500,
        currency: 'LKR',
        paidAt: '2026-10-12T10:00:00Z',
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      fireEvent.click(screen.getAllByTestId('Link_ViewReceipt')[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /payment receipt/i })).toBeTruthy();
      });

      const dialog = screen.getByRole('dialog', { name: /payment receipt/i });
      const closeBtn = within(dialog).getByRole('button', { name: /close receipt dialog/i });
      fireEvent.click(closeBtn);

      await waitFor(() => {
        expect(screen.queryByRole('dialog', { name: /payment receipt/i })).toBeNull();
      });
    });

    it('closes receipt modal when clicking the backdrop', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getReceipt.mockResolvedValueOnce({
        receiptReference: 'RCPT-2026-001',
        paymentId: 'pay-1',
        bookingId: 'bk-1042',
        amount: 6500,
        currency: 'LKR',
        paidAt: '2026-10-12T10:00:00Z',
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      fireEvent.click(screen.getAllByTestId('Link_ViewReceipt')[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /payment receipt/i })).toBeTruthy();
      });

      const backdrop = screen.getByTestId('receipt-modal-backdrop');
      fireEvent.click(backdrop);

      await waitFor(() => {
        expect(screen.queryByRole('dialog', { name: /payment receipt/i })).toBeNull();
      });
    });
  });

  describe('RefundDetailsModal integration', () => {
    it('opens refund modal when clicking View refund details on an eligible payment', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockResolvedValueOnce({
        content: [
          {
            refundId: 'ref-1',
            paymentId: 'pay-2',
            bookingId: 'bk-1038',
            amount: 12000,
            currency: 'LKR',
            status: 'PROCESSING',
            createdAt: '2026-09-28T15:00:00Z',
            completedAt: null,
          },
        ],
        page: 0,
        size: 5,
        totalElements: 1,
        totalPages: 1,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      });

      // Click the first enabled refund details button (pay-2, REFUND_PENDING)
      const refundBtns = screen.getAllByTestId('Link_ViewRefundDetails');
      fireEvent.click(refundBtns[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /refund details/i })).toBeTruthy();
      });

      expect(paymentsApi.getRefunds).toHaveBeenCalledWith('pay-2', { page: 0, size: 5 });

      const dialog = screen.getByRole('dialog', { name: /refund details/i });
      await waitFor(() => {
        expect(within(dialog).getByText('12,000')).toBeTruthy();
        expect(within(dialog).getByText('Processing')).toBeTruthy();
      });
    });

    it('shows empty message when no refunds exist', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockResolvedValueOnce({
        content: [],
        page: 0,
        size: 5,
        totalElements: 0,
        totalPages: 0,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      });

      const refundBtns = screen.getAllByTestId('Link_ViewRefundDetails');
      fireEvent.click(refundBtns[0]);

      await waitFor(() => {
        const dialog = screen.getByRole('dialog', { name: /refund details/i });
        expect(within(dialog).getByText('No refunds for this payment.')).toBeTruthy();
      });
    });

    it('shows error message when refund API fails', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockRejectedValueOnce(new Error('Network error'));

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      });

      const refundBtns = screen.getAllByTestId('Link_ViewRefundDetails');
      fireEvent.click(refundBtns[0]);

      await waitFor(() => {
        const dialog = screen.getByRole('dialog', { name: /refund details/i });
        expect(within(dialog).getByText('Network error')).toBeTruthy();
      });
    });

    it('closes refund modal when Close is clicked', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockResolvedValueOnce({
        content: [],
        page: 0,
        size: 5,
        totalElements: 0,
        totalPages: 0,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      });

      fireEvent.click(screen.getAllByTestId('Link_ViewRefundDetails')[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /refund details/i })).toBeTruthy();
      });

      const dialog = screen.getByRole('dialog', { name: /refund details/i });
      const closeBtn = within(dialog).getByRole('button', { name: /close refund dialog/i });
      fireEvent.click(closeBtn);

      await waitFor(() => {
        expect(screen.queryByRole('dialog', { name: /refund details/i })).toBeNull();
      });
    });

    it('shows custom message when refund API returns PAYMENT_NOT_FOUND', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockRejectedValueOnce({
        response: { data: { error: 'PAYMENT_NOT_FOUND' } },
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      });

      fireEvent.click(screen.getAllByTestId('Link_ViewRefundDetails')[0]);

      await waitFor(() => {
        const dialog = screen.getByRole('dialog', { name: /refund details/i });
        expect(within(dialog).getByText("We couldn't find refund details for this payment.")).toBeTruthy();
      });
    });

    it('closes refund modal when clicking the backdrop', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockResolvedValueOnce({
        content: [],
        page: 0,
        size: 5,
        totalElements: 0,
        totalPages: 0,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1038/i)).toBeTruthy();
      });

      fireEvent.click(screen.getAllByTestId('Link_ViewRefundDetails')[0]);

      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /refund details/i })).toBeTruthy();
      });

      const backdrop = screen.getByTestId('refund-modal-backdrop');
      fireEvent.click(backdrop);

      await waitFor(() => {
        expect(screen.queryByRole('dialog', { name: /refund details/i })).toBeNull();
      });
    });

    it('leaves only one dialog in document when opening refund details while receipt modal is open', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getReceipt.mockResolvedValueOnce({
        receiptReference: 'RCPT-2026-001',
        paymentId: 'pay-1',
        bookingId: 'bk-1042',
        amount: 6500,
        currency: 'LKR',
        paidAt: '2026-10-12T10:00:00Z',
      });
      paymentsApi.getRefunds.mockResolvedValueOnce({
        content: [
          {
            refundId: 'ref-1',
            paymentId: 'pay-2',
            bookingId: 'bk-1038',
            amount: 12000,
            currency: 'LKR',
            status: 'PROCESSING',
            createdAt: '2026-09-28T15:00:00Z',
            completedAt: null,
          },
        ],
        page: 0,
        size: 5,
        totalElements: 1,
        totalPages: 1,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      // 1. Open receipt modal
      fireEvent.click(screen.getAllByTestId('Link_ViewReceipt')[0]);
      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /payment receipt/i })).toBeTruthy();
      });
      expect(screen.getAllByRole('dialog')).toHaveLength(1);

      // 2. Open refund details modal
      fireEvent.click(screen.getAllByTestId('Link_ViewRefundDetails')[0]);
      await waitFor(() => {
        expect(screen.getByRole('dialog', { name: /refund details/i })).toBeTruthy();
      });

      // 3. Confirm only one dialog exists and previous receipt dialog is gone
      expect(screen.getAllByRole('dialog')).toHaveLength(1);
      expect(screen.queryByRole('dialog', { name: /payment receipt/i })).toBeNull();
    });

    it('shows refund status badges with correct mapping', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);
      paymentsApi.getRefunds.mockResolvedValueOnce({
        content: [
          {
            refundId: 'ref-a',
            amount: 3000,
            currency: 'LKR',
            status: 'COMPLETED',
            createdAt: '2026-09-02T10:00:00Z',
            completedAt: '2026-09-03T10:00:00Z',
          },
          {
            refundId: 'ref-b',
            amount: 1000,
            currency: 'LKR',
            status: 'FAILED',
            createdAt: '2026-09-04T10:00:00Z',
            completedAt: null,
          },
        ],
        page: 0,
        size: 5,
        totalElements: 2,
        totalPages: 1,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1027/i)).toBeTruthy();
      });

      // Click on PARTIALLY_REFUNDED payment's refund details (second button)
      const refundBtns = screen.getAllByTestId('Link_ViewRefundDetails');
      fireEvent.click(refundBtns[1]);

      await waitFor(() => {
        const dialog = screen.getByRole('dialog', { name: /refund details/i });
        expect(within(dialog).getByText('3,000')).toBeTruthy();
        expect(within(dialog).getByText('1,000')).toBeTruthy();
        expect(within(dialog).getByText('Completed')).toBeTruthy();
      });
    });
  });

  describe('button eligibility by payment status', () => {
    it('disables receipt button for FAILED and INITIATED statuses', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1019/i)).toBeTruthy();
      });

      const receiptBtns = screen.getAllByTestId('Link_ViewReceipt');
      // pay-4 (FAILED) -> index 3 -> disabled
      expect(receiptBtns[3].hasAttribute('disabled')).toBe(true);
      // pay-5 (INITIATED) -> index 4 -> disabled
      expect(receiptBtns[4].hasAttribute('disabled')).toBe(true);
    });

    it('enables receipt button for CAPTURED and PARTIALLY_REFUNDED statuses', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce(mockPaymentsResponse);

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-1042/i)).toBeTruthy();
      });

      const receiptBtns = screen.getAllByTestId('Link_ViewReceipt');
      // pay-1 (CAPTURED) -> index 0 -> enabled
      expect(receiptBtns[0].hasAttribute('disabled')).toBe(false);
      // pay-3 (PARTIALLY_REFUNDED) -> index 2 -> enabled
      expect(receiptBtns[2].hasAttribute('disabled')).toBe(false);
    });

    it('shows refund details button only for payments with refund activity', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce({
        content: [
          {
            paymentId: 'pay-no-refund',
            bookingId: 'bk-clean',
            amount: 5000,
            currency: 'LKR',
            status: 'CAPTURED',
            refundedAmount: 0,
            paidAt: '2026-10-12T10:00:00Z',
            receiptReference: 'RCPT-CLEAN',
            refundStatus: null,
            refundReference: null,
            createdAt: '2026-10-12T09:00:00Z',
          },
        ],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-CLEAN/i)).toBeTruthy();
      });

      // No refund section rendered (returns "—")
      expect(screen.queryByTestId('Link_ViewRefundDetails')).toBeNull();
    });

    it('enables refund details for RELEASED payment with positive refundedAmount', async () => {
      paymentsApi.getMyPayments.mockResolvedValueOnce({
        content: [
          {
            paymentId: 'pay-released-refund',
            bookingId: 'bk-rlsd',
            amount: 8000,
            currency: 'LKR',
            status: 'RELEASED',
            refundedAmount: 2000,
            paidAt: '2026-10-10T10:00:00Z',
            receiptReference: 'RCPT-RLSD',
            refundStatus: 'COMPLETED',
            refundReference: 'REF-RLSD',
            createdAt: '2026-10-10T09:00:00Z',
          },
        ],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
      });

      render(
        <MemoryRouter>
          <PaymentsPage />
        </MemoryRouter>
      );

      await waitFor(() => {
        expect(screen.getByText(/#BK-RLSD/i)).toBeTruthy();
      });

      const refundBtns = screen.getAllByTestId('Link_ViewRefundDetails');
      // RELEASED is NOT in REFUND_ELIGIBLE but refundedAmount > 0 -> enabled
      expect(refundBtns[0].hasAttribute('disabled')).toBe(false);
    });
  });
});
