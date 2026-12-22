import apiClient from '../../../shared/services/apiClient'

export async function getNotificationPreferences({ signal } = {}) {
  const response = await apiClient.get('/notifications/preferences', { signal })
  return response.data
}

export async function updateNotificationPreferences(preferences, { signal } = {}) {
  const response = await apiClient.put('/notifications/preferences', { preferences }, { signal })
  return response.data
}

export function isRequestCancelled(error) {
  return (
    error?.code === 'ERR_CANCELED' ||
    error?.originalError?.code === 'ERR_CANCELED' ||
    error?.originalError?.name === 'CanceledError'
  )
}
