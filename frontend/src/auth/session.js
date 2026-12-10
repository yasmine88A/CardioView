import { ApiError } from '../lib/httpClient.js'

export const ROLE_LABELS = Object.freeze({ RESPONSABLE_DONNEES: 'Responsable des données', OPERATEUR_SUIVI: 'Opérateur de suivi' })
const ROLE_CODES = Object.keys(ROLE_LABELS)

export function validateProfile(value) {
  if (!value || !Number.isSafeInteger(value.id) || value.id < 1 || typeof value.nom !== 'string'
    || !value.nom || value.nom.length > 120 || typeof value.login !== 'string' || !value.login || value.login.length > 80
    || !Array.isArray(value.roles) || !value.roles.length || !value.roles.every(role => ROLE_CODES.includes(role))
    || new Set(value.roles).size !== value.roles.length) throw new ApiError(200, 'INVALID_RESPONSE')
  return Object.freeze({ id: value.id, nom: value.nom, login: value.login, roles: Object.freeze([...value.roles]) })
}

export function canAccessPage(user, path) {
  if (!user?.roles?.some(role => ROLE_CODES.includes(role))) return false
  if (/^\/(suivi|simulation|simulations|historique|analyses|seances)(\/|$)/.test(path)) return user.roles.includes('OPERATEUR_SUIVI')
  return true
}

export function safeReturnTo(path) {
  if (typeof path === 'string' && /^\/suivi(?:\/[1-9]\d{0,15})?$/.test(path)) return path
  return ['/', '/preparation', '/importation', '/seances', '/simulations/nouvelle', '/historique'].includes(path) ? path : '/importation'
}

export function errorMessage(error, context = 'request') {
  if (error.code === 'INVALID_RESPONSE') return 'La réponse du serveur est inattendue. Réessayez dans un instant.'
  if (error.status === 401) return context === 'login' ? 'Identifiant ou mot de passe incorrect.' : 'Votre session a expiré ou a été fermée. Reconnectez-vous.'
  if (error.status === 403) return context === 'login' ? 'La vérification de sécurité a échoué. Réessayez la connexion.' : 'Accès refusé. Vous ne disposez pas des droits nécessaires.'
  if (error.code === 'TIMEOUT') return 'Le serveur met trop de temps à répondre. Réessayez.'
  if (!error.status || error.status >= 500) return 'Impossible de joindre le serveur. Vérifiez votre connexion et réessayez.'
  return 'La demande n’a pas pu être traitée. Réessayez.'
}

/** État en mémoire uniquement. Ni mot de passe, ni cookie, ni jeton CSRF n'y sont conservés. */
export function createSessionController(client, { now = Date.now, notifyOtherTabs = () => {} } = {}) {
  let state = Object.freeze({ status: 'checking', user: null, notice: null, message: '', verifiedAt: 0 })
  const listeners = new Set()
  let generation = 0
  let checking = null
  const update = patch => { state = Object.freeze({ ...state, ...patch }); listeners.forEach(listener => listener()) }
  const announce = () => { try { notifyOtherTabs() } catch { /* La session reste vérifiable sans canal inter-onglets. */ } }
  function expire() {
    generation++
    checking = null
    update({ status: 'anonymous', user: null, notice: 'SESSION_EXPIRED', message: 'Votre session a expiré ou a été fermée. Reconnectez-vous.', verifiedAt: 0 })
  }
  async function refresh({ force = false } = {}) {
    if (['signing-in', 'signing-out', 'logout-error'].includes(state.status)) return state
    if (force) { generation++; checking = null }
    if (checking) return checking
    const current = generation
    const previousUser = state.user
    const previousNotice = state.notice
    const previousMessage = state.message
    if (!previousUser || force) update({ status: 'checking' })
    const task = (async () => {
      try {
        const user = validateProfile(await client.request('/auth/me', { authEvent: false }))
        if (current === generation) update({ status: 'authenticated', user, notice: null, message: '', verifiedAt: now() })
      } catch (error) {
        if (current !== generation) return state
        if (error.status === 401) {
          const expired = Boolean(previousUser) || previousNotice === 'SESSION_EXPIRED'
          update({ status: 'anonymous', user: null, notice: expired ? 'SESSION_EXPIRED' : previousNotice,
            message: expired ? errorMessage(error) : ['LOGIN_ERROR', 'SIGNED_OUT'].includes(previousNotice) ? previousMessage : '', verifiedAt: 0 })
        } else update({ status: 'unavailable', user: null, message: errorMessage(error), verifiedAt: 0 })
      }
      return state
    })()
    checking = task
    try { return await task } finally { if (checking === task) checking = null }
  }
  async function signIn(login, password) {
    if (['signing-in', 'signing-out'].includes(state.status)) return false
    const current = ++generation
    checking = null
    update({ status: 'signing-in', user: null, notice: null, message: '', verifiedAt: 0 })
    try {
      const user = validateProfile(await client.request('/auth/login', {
        method: 'POST', authEvent: false,
        headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
        body: new URLSearchParams({ login: login.trim(), password }).toString(),
      }))
      if (current !== generation) return false
      update({ status: 'authenticated', user, notice: null, message: '', verifiedAt: now() })
      announce()
      return true
    } catch (error) {
      if (current === generation) update({ status: 'anonymous', user: null, notice: 'LOGIN_ERROR', message: errorMessage(error, 'login') })
      return false
    }
  }
  async function signOut() {
    if (state.status === 'signing-out') return false
    const current = ++generation
    checking = null
    update({ status: 'signing-out', message: '' })
    try {
      await client.request('/auth/logout', { method: 'POST', authEvent: false })
      if (current !== generation) return false
      update({ status: 'anonymous', user: null, notice: 'SIGNED_OUT', message: 'Vous êtes déconnecté(e).', verifiedAt: 0 })
      announce()
      return true
    } catch (error) {
      if (current !== generation) return false
      if (error.status === 401) { expire(); announce(); return true }
      update({ status: 'logout-error', message: 'La déconnexion n’a pas pu être confirmée. Réessayez pour fermer votre session.' })
      return false
    }
  }
  return { getSnapshot: () => state, subscribe(listener) { listeners.add(listener); return () => listeners.delete(listener) }, refresh, signIn, signOut, expire }
}
