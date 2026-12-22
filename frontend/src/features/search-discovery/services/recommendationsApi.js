import apiClient from '../../../shared/services/apiClient.js';
import { getAccessToken } from '../../disputes-admin/services/authBridge';
import { mapProviderSearchResult } from './searchAdapter.js';

export async function fetchRecommendations() {
  if (!getAccessToken()) {
    return { results: [], basis: 'UNAUTHENTICATED' };
  }
  const response = await apiClient.get('/search/recommendations', { timeout: 10000 });
  const data = response?.data ?? {};
  return {
    results: Array.isArray(data.results) ? data.results.map(mapProviderSearchResult) : [],
    basis: typeof data.basis === 'string' ? data.basis : null,
  };
}
