import apiClient from '../../../shared/services/apiClient';

/**
 * AI Service for calling AI-assisted features.
 */

/**
 * Requests an AI-generated summary for a dispute case (AI-005).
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

/**
 * Requests an AI-assisted service listing description suggestion (AI-003).
 * Only accessible by PROVIDER.
 *
 * @param {{
 *   title: string,
 *   categoryName?: string,
 *   keyPoints?: string,
 *   existingDescription?: string,
 *   tone?: 'PROFESSIONAL' | 'CASUAL' | 'DIRECT' | 'CONFIDENT',
 *   length?: 'SHORT' | 'MEDIUM' | 'LONG',
 *   regenerate?: boolean
 * }} payload
 * @returns {Promise<{
 *   description: string,
 *   generatedAt: string,
 *   cached: boolean,
 *   remainingToday: number,
 *   advisory: boolean,
 *   screeningIssues: string[]
 * }>}
 */
export async function generateListingDescription(payload) {
  if (!payload || !payload.title || !payload.title.trim()) {
    throw new Error('title is required');
  }

  const response = await apiClient.post('/ai/listings/description', payload);
  return response.data;
}

export default {
  summarizeDispute,
  generateListingDescription
};
