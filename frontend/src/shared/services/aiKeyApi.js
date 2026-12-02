import apiClient from './apiClient';

export async function getAiKeyStatus() {
  const response = await apiClient.get('/users/me/ai-key');
  return response.data;
}

export async function saveAiKey(apiKey) {
  const response = await apiClient.put('/users/me/ai-key', { apiKey });
  return response.data;
}

export async function removeAiKey() {
  await apiClient.delete('/users/me/ai-key');
}
