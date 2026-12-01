import apiClient from '../../../shared/services/apiClient';

/**
 * Retrieves paginated payments for the authenticated customer.
 *
 * @param {number} page zero-based page number
 * @param {number} size page size (default 10)
 * @returns {Promise<{content: Array, page: number, size: number, totalElements: number, totalPages: number}>}
 */
export async function getMyPayments(page = 0, size = 10) {
  const response = await apiClient.get(`/payments/me?page=${page}&size=${size}`);
  return response.data;
}

/**
 * Retrieves an issued receipt for a customer-owned payment.
 *
 * @param {string} paymentId
 * @returns {Promise<{
 *   receiptReference: string,
 *   paymentId: string,
 *   bookingId: string,
 *   amount: number,
 *   currency: string,
 *   paidAt: string
 * }>}
 */
export async function getReceipt(paymentId) {
  if (!paymentId) throw new Error('paymentId is required');
  const response = await apiClient.get(`/payments/${encodeURIComponent(paymentId)}/receipt`);
  return response.data;
}

/**
 * Downloads the PDF receipt for a customer-owned payment.
 *
 * @param {string} paymentId
 * @returns {Promise<Blob>}
 */
export async function downloadReceipt(paymentId) {
  if (!paymentId) throw new Error('paymentId is required');
  try {
    const response = await apiClient.get(`/payments/${encodeURIComponent(paymentId)}/receipt/download`, {
      headers: {
        Accept: 'application/pdf',
      },
      responseType: 'blob',
    });
    return response.data;
  } catch (error) {
    // apiClient's response interceptor passes AxiosError through normalizeError(),
    // which puts the raw AxiosError on error.originalError (not error.response).
    const rawResponse = error?.originalError?.response ?? error?.response;
    const data = rawResponse?.data;
    const status = error?.status ?? rawResponse?.status ?? null;
    let code = error?.code || 'HTTP_ERROR';

    if (data && typeof data.text === 'function') {
      try {
        const text = await data.text();
        const json = JSON.parse(text);
        if (json && typeof json === 'object') {
          code = json.code || json.error || code;
        }
      } catch {
        // Non-JSON blob; preserve fallback status and code
      }
    } else if (data && typeof data === 'object') {
      code = data.code || data.error || code;
    }

    const normalized = new Error('Failed to download receipt');
    normalized.status = status;
    normalized.code = code;
    throw normalized;
  }
}

/**
 * Retrieves paginated refund history for a customer-owned payment.
 *
 * @param {string} paymentId
 * @param {{ page?: number, size?: number }} [params]
 * @returns {Promise<{
 *   content: Array<{
 *     refundId: string,
 *     paymentId: string,
 *     bookingId: string,
 *     amount: number,
 *     currency: string,
 *     status: string,
 *     createdAt: string,
 *     updatedAt: string,
 *     completedAt: string
 *   }>,
 *   page: number,
 *   size: number,
 *   totalElements: number,
 *   totalPages: number
 * }>}
 */
export async function getRefunds(paymentId, { page = 0, size = 10 } = {}) {
  if (!paymentId) throw new Error('paymentId is required');
  const response = await apiClient.get(`/payments/${encodeURIComponent(paymentId)}/refunds?page=${page}&size=${size}`);
  return response.data;
}

export default {
  getMyPayments,
  getReceipt,
  downloadReceipt,
  getRefunds,
};
