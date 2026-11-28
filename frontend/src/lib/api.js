const baseUrl = (import.meta.env.VITE_API_BASE_URL || '/api').replace(/\/$/, '')

// Point d'entrée REST commun aux futurs écrans. Les cookies restent sur la même origine.
export async function apiRequest(path, { signal, ...options } = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    ...options,
    credentials: 'include',
    signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(5000)]) : AbortSignal.timeout(5000),
    headers: { Accept: 'application/json', ...options.headers },
  })
  if (!response.ok) throw new Error(`Le serveur a répondu HTTP ${response.status}.`)
  if (response.status === 204) return null
  return response.json()
}
