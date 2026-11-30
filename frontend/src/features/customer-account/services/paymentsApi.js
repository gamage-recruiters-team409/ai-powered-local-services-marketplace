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
  const response = await apiClient.get(`/payments/${encodeURIComponent(paymentId)}/receipt/download`, {
    headers: {
      Accept: 'application/pdf',
    },
    responseType: 'blob',
  });
  return response.data;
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
