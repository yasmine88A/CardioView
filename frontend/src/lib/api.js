import { createApiClient } from './httpClient.js'

export const apiClient = createApiClient({ baseUrl: import.meta.env?.VITE_API_BASE_URL || '/api' })
export const apiRequest = (path, options) => apiClient.request(path, options)
