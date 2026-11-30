export class ApiError extends Error {
  constructor(status, code, payload = null) {
    super(code)
    this.name = 'ApiError'
    this.status = status
    this.code = code
    this.payload = payload
  }
}

export function createApiClient({ baseUrl = '/api', fetchImpl = (...args) => fetch(...args), timeoutMs = 10000 } = {}) {
  if (!baseUrl.startsWith('/') || baseUrl.startsWith('//') || /[?#\\]/.test(baseUrl)) throw new Error('API de même origine requise.')
  const base = baseUrl.replace(/\/$/, '')
  const unauthorized = new Set()

  async function send(path, { signal, headers, ...options } = {}) {
    if (!path.startsWith('/') || path.startsWith('//') || /[\\#\r\n]/.test(path)) throw new Error('Chemin API invalide.')
    let response
    try {
      response = await fetchImpl(`${base}${path}`, {
        ...options, credentials: 'include', cache: 'no-store', redirect: 'error',
        signal: signal ? AbortSignal.any([signal, AbortSignal.timeout(timeoutMs)]) : AbortSignal.timeout(timeoutMs),
        headers: { Accept: 'application/json', ...headers },
      })
    } catch (error) {
      if (signal?.aborted) throw error
      throw new ApiError(0, error.name === 'TimeoutError' ? 'TIMEOUT' : 'NETWORK_ERROR')
    }
    let body = null
    if (response.status !== 204) {
      try { body = await response.json() } catch { /* Un proxy peut répondre en HTML. */ }
    }
    if (!response.ok) throw new ApiError(response.status, typeof body?.code === 'string' ? body.code : 'HTTP_ERROR',
      path === '/seances/import' && response.status === 422 ? body : null)
    if (response.status !== 204 && body === null) throw new ApiError(response.status, 'INVALID_RESPONSE')
    return body
  }

  async function request(path, { authEvent = true, ...options } = {}) {
    const method = (options.method || 'GET').toUpperCase()
    try {
      if (!['GET', 'HEAD', 'OPTIONS'].includes(method)) {
        // Jeton frais pour chaque écriture : ne jamais rejouer un POST automatiquement.
        const csrf = await send('/auth/csrf', { signal: options.signal })
        if (csrf?.headerName !== 'X-CSRF-TOKEN' || typeof csrf.token !== 'string' || !csrf.token) throw new ApiError(200, 'INVALID_RESPONSE')
        options = { ...options, headers: { ...options.headers, [csrf.headerName]: csrf.token } }
      }
      return await send(path, { ...options, method })
    } catch (error) {
      if (authEvent && error.status === 401) unauthorized.forEach(listener => listener())
      throw error
    }
  }

  return { request, onUnauthorized(listener) { unauthorized.add(listener); return () => unauthorized.delete(listener) } }
}
