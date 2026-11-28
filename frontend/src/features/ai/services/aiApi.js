import apiClient from '../../../shared/services/apiClient';

/**
 * AI Service for calling AI-assisted features.
 */

/**
 * Requests an AI-generated summary for a dispute case.
 * Only accessible by ADMIN and SUPER_ADMIN.
 *
 * @param {string} disputeId
 * @returns {Promise<{
 *   disputeId: string,
 *   summary: string,
 *   generatedAt: string,
 *   cached: boolean,
 *   advisory: boolean,
 *   remainingToday: number
 * }>}
 */
export async function summarizeDispute(disputeId) {
  if (!disputeId) {
    throw new Error('disputeId is required');
  }

  const response = await apiClient.post(`/ai/disputes/${encodeURIComponent(disputeId)}/summary`);
  return response.data;
}

export default {
  summarizeDispute
};
