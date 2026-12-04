import apiClient from '../../../shared/services/apiClient';
import {
  getReceipt,
  downloadReceipt,
  getRefunds,
} from '../../customer-account/services/paymentsApi';

const EARNINGS_PATH = '/provider/earnings';
const PROVIDER_PAYOUTS_PATH = '/provider/payouts';
const ADMIN_PAYOUTS_PATH = '/admin/payouts';

/**
 * Retrieves the authenticated provider's earnings summary.
 */
export async function getProviderEarningsSummary() {
  const { data } = await apiClient.get(`${EARNINGS_PATH}/me`);
  return data;
}

/**
 * Retrieves the authenticated provider's paginated ledger history.
 *
 * Amounts represent individual ledger movements, not aggregated
 * booking-level earnings. Pagination uses zero-based page indexes.
 */
export async function getProviderEarningsTransactions(page = 0, size = 10) {
  const { data } = await apiClient.get(`${EARNINGS_PATH}/transactions`, {
    params: { page, size },
  });

  return data;
}

/**
 * Retrieves the configured policy for new manual payout requests.
 * Final financial validation remains backend-authoritative.
 */
export async function getProviderPayoutPolicy() {
  const { data } = await apiClient.get(
    `${PROVIDER_PAYOUTS_PATH}/policy`,
  );

  return data;
}

/**
 * Creates a payout request for the authenticated provider.
 *
 * The caller must preserve the same request key when retrying
 * the same logical payout request.
 */
export async function requestProviderPayout({ requestKey, amount }) {
  const { data } = await apiClient.post(PROVIDER_PAYOUTS_PATH, {
    requestKey,
    amount,
  });

  return data;
}

/**
 * Retrieves the authenticated provider's paginated payout history.
 * Backend pagination uses zero-based page indexes.
 */
export async function getProviderPayoutHistory(page = 0, size = 10) {
  const { data } = await apiClient.get(`${PROVIDER_PAYOUTS_PATH}/me`, {
    params: { page, size },
  });

  return data;
}

/**
 * Retrieves filtered payout history and matching financial summaries
 * for the authenticated provider.
 *
 * Pagination is zero-based. Date boundaries are inclusive from
 * and exclusive to. Search matches the payout reference.
 */
export async function getFilteredProviderPayoutHistory(
  page = 0,
  size = 10,
  filters = {},
) {
  const params = { page, size };

  const search = filters.search?.trim();

  if (search) {
    params.search = search;
  }

  if (filters.status) {
    params.status = filters.status;
  }

  if (filters.from) {
    params.from = filters.from;
  }

  if (filters.to) {
    params.to = filters.to;
  }

  const { data } = await apiClient.get(
    `${PROVIDER_PAYOUTS_PATH}/history`,
    { params },
  );

  return data;
}

/**
 * Retrieves a verified statement for a provider-owned payout.
 * Financial values and download eligibility are backend-authoritative.
 */
export async function getProviderPayoutStatement(payoutId) {
  if (typeof payoutId !== 'string' || !payoutId.trim()) {
    throw new Error('payoutId is required');
  }

  const { data } = await apiClient.get(
    `${PROVIDER_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}/statement`,
  );

  return data;
}

/**
 * Downloads the backend-generated PDF for a confirmed paid payout.
 *
 * Structured JSON errors may arrive as blobs because the request
 * explicitly accepts PDF content.
 *
 * @returns {Promise<Blob>} Verified PDF response.
 */
export async function downloadProviderPayoutStatement(payoutId) {
  if (typeof payoutId !== 'string' || !payoutId.trim()) {
    throw new Error('payoutId is required');
  }

  let response;

  try {
    response = await apiClient.get(
      `${PROVIDER_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}/statement/download`,
      {
        headers: {
          Accept: 'application/pdf',
        },
        responseType: 'blob',
      },
    );
  } catch (error) {
    const rawResponse =
      error?.originalError?.response ?? error?.response;

    const data = rawResponse?.data;

    const status =
      error?.status ?? rawResponse?.status ?? null;

    let code = error?.code || 'HTTP_ERROR';

    if (data && typeof data.text === 'function') {
      try {
        const json = JSON.parse(await data.text());

        if (json && typeof json === 'object') {
          code = json.code || json.error || code;
        }
      } catch {
        // Preserve fallback error information for non-JSON responses.
      }
    } else if (data && typeof data === 'object') {
      code = data.code || data.error || code;
    }

    const normalized = new Error(
      'Failed to download payout statement',
    );

    normalized.status = status;
    normalized.code = code;

    throw normalized;
  }

  const pdf = response.data;

  if (
    !(pdf instanceof Blob) ||
    pdf.size === 0 ||
    pdf.type.toLowerCase().split(';')[0].trim() !== 'application/pdf'
  ) {
    const error = new Error(
      'Invalid payout statement PDF response',
    );

    error.code = 'INVALID_PAYOUT_STATEMENT_PDF';

    throw error;
  }

  return pdf;
}


/**
 * Retrieves a payout owned by the authenticated provider.
 * Ownership is enforced by the backend.
 */
export async function getProviderPayoutDetails(payoutId) {
  const { data } = await apiClient.get(
    `${PROVIDER_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}`,
  );

  return data;
}

/**
 * Retrieves global payout counts independently of list filters
 * and pagination.
 */
export async function getAdminPayoutSummary() {
  const { data } = await apiClient.get(
    `${ADMIN_PAYOUTS_PATH}/summary`,
  );

  return data;
}

/**
 * Retrieves paginated payout history for authorized admin users.
 *
 * Optional filters are applied by the backend across all payouts.
 * Search matches a payout ID or provider ID.
 * Date boundaries use an inclusive from and exclusive to timestamp.
 *
 * Existing callers may continue supplying only page and size.
 */
export async function getAdminPayoutHistory(
  page = 0,
  size = 10,
  filters = {},
) {
  const params = { page, size };

  const search = filters.search?.trim();

  if (search) {
    params.search = search;
  }

  if (filters.status) {
    params.status = filters.status;
  }

  if (filters.from) {
    params.from = filters.from;
  }

  if (filters.to) {
    params.to = filters.to;
  }

  const { data } = await apiClient.get(ADMIN_PAYOUTS_PATH, {
    params,
  });

  return data;
}

/**
 * Retrieves detailed payout information for authorized admin users.
 */
export async function getAdminPayoutDetails(payoutId) {
  const { data } = await apiClient.get(
    `${ADMIN_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}`,
  );

  return data;
}

/**
 * Marks a payout as processing.
 * The backend enforces finance-area edit permissions and state rules.
 */
export async function markPayoutProcessing(payoutId) {
  const { data } = await apiClient.post(
    `${ADMIN_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}/process`,
  );

  return data;
}

/**
 * Confirms that an external payout transfer has been completed.
 */
export async function markPayoutPaid(payoutId, transferReference) {
  const { data } = await apiClient.post(
    `${ADMIN_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}/paid`,
    { transferReference },
  );

  return data;
}

/**
 * Marks a payout as failed with the supplied failure reason.
 */
export async function markPayoutFailed(payoutId, reason) {
  const { data } = await apiClient.post(
    `${ADMIN_PAYOUTS_PATH}/${encodeURIComponent(payoutId)}/failed`,
    { reason },
  );

  return data;
}

/**
 * Retrieves paginated booking-level earnings for the authenticated provider.
 * Net earnings represent financial entitlement, not withdrawable balance.
 *
 * @param {number} page Zero-based page number.
 * @param {number} size Number of records per page.
 * @returns {Promise<Object>} Paginated itemized earnings response.
 */
export async function getProviderItemizedEarnings(page = 0, size = 10) {
  const { data } = await apiClient.get(`${EARNINGS_PATH}/itemized`, {
    params: { page, size },
  });
  return data;
}

/**
 * Retrieves booking details for the authenticated booking participant.
 */
export async function getCheckoutBookingDetails(bookingId) {
  const { data } = await apiClient.get(
    `/bookings/${encodeURIComponent(bookingId)}`,
  );
  return data;
}

/**
 * Creates or resumes secure Checkout using trusted backend pricing.
 */
export async function startCustomerCheckout(bookingId) {
  const { data } = await apiClient.post(
    `/payments/booking/${encodeURIComponent(bookingId)}/checkout`,
  );
  return data;
}

/**
 * Retrieves customer-authorized payment attempts for a booking.
 */
export async function getCustomerBookingPayments(bookingId) {
  const { data } = await apiClient.get(
    `/payments/booking/${encodeURIComponent(bookingId)}`,
  );
  return data;
}

/**
 * Retrieves the authoritative customer payment status.
 */
export async function getCustomerPaymentDetails(paymentId) {
  const { data } = await apiClient.get(
    `/payments/${encodeURIComponent(paymentId)}`,
  );
  return data;
}

/**
 * Retrieves an issued receipt for a customer-owned payment.
 */
export async function getCustomerPaymentReceiptDetails(paymentId) {
  const { data } = await apiClient.get(
    `/payments/${encodeURIComponent(paymentId)}/receipt/details`,
  );
  return data;
}

/**
 * Retrieves the verified customer payment receipt.
 */
export async function getCustomerPaymentReceipt(paymentId) {
  return getReceipt(paymentId);
}

/**
 * Downloads the verified payment receipt as a PDF blob.
 */
export async function downloadCustomerPaymentReceipt(paymentId) {
  return downloadReceipt(paymentId);
}

/**
 * Retrieves paginated refunds for a customer-owned payment.
 */
export async function getCustomerPaymentRefunds(
  paymentId,
  page = 0,
  size = 10,
) {
  return getRefunds(paymentId, { page, size });
}

/**
 * Retrieves paginated administrative transaction reports.
 * The reporting interval uses inclusive start and exclusive end timestamps.
 */
export async function getAdminTransactions({
  from,
  to,
  page = 0,
  size = 10,
}) {
  const { data } = await apiClient.get('/admin/transactions', {
    params: { from, to, page, size },
  });

  return data;
}

/**
 * Downloads transaction records for the selected reporting interval.
 */
export async function exportAdminTransactions({ from, to }) {
  const { data } = await apiClient.get('/admin/transactions/export', {
    params: { from, to },
    responseType: 'blob',
    headers: {
      Accept: 'text/csv',
    },
  });

  return data;
}


/**
 * Retrieves administrative refund operations and global status counts.
 * Filters are applied by the backend before pagination.
 */
export async function getAdminRefunds({
  status,
  search,
  from,
  to,
  page = 0,
  size = 10,
} = {}) {
  const params = { page, size };

  if (status) params.status = status;
  if (search) params.search = search;
  if (from) params.from = from;
  if (to) params.to = to;

  const response = await apiClient.get('/admin/refunds', { params });

  return response.data;
}

/**
 * Retrieves read-only details of a persisted refund operation.
 */
export async function getAdminRefundDetails(refundId) {
  const response = await apiClient.get(
    `/admin/refunds/${encodeURIComponent(refundId)}`
  );

  return response.data;
}

/**
 * Downloads transaction, refund and payout reconciliation records
 * for the selected reporting interval as a ZIP archive.
 */
export async function exportAdminReconciliation({ from, to }) {
  const response = await apiClient.get("/admin/reconciliation/export", {
    params: { from, to },
    responseType: "blob",
    headers: {
      Accept: "application/zip",
    },
  });

  return response.data;
}


export async function getRecurringPaymentQuote(seriesId) {
  const { data } = await apiClient.get('/payments/series/' + encodeURIComponent(seriesId) + '/quote');
  return data;
}

export async function startRecurringCheckout(seriesId) {
  const { data } = await apiClient.post('/payments/series/' + encodeURIComponent(seriesId) + '/checkout');
  return data;
}

export async function getRecurringPaymentStatus(seriesId) {
  const { data } = await apiClient.get('/payments/series/' + encodeURIComponent(seriesId) + '/status');
  return data;
}
