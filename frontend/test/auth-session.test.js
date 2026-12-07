import test from 'node:test'
import assert from 'node:assert/strict'
import { ApiError, createApiClient } from '../src/lib/httpClient.js'
import { createSessionController, validateProfile, canAccessPage, safeReturnTo, errorMessage } from '../src/auth/session.js'

const profile = { id: 3, nom: 'Compte construit pour tests', login: 'acteur', roles: ['RESPONSABLE_DONNEES'] }
const operator = { ...profile, id: 4, roles: ['OPERATEUR_SUIVI'] }
const deferred = () => { let resolve; let reject; const promise = new Promise((a, b) => { resolve = a; reject = b }); return { promise, resolve, reject } }
const response = (status, body) => new Response(status === 204 ? null : JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })

test('cookie inclus, cache désactivé et origine API locale imposée', async () => {
  let options
  const client = createApiClient({ fetchImpl: async (url, init) => { assert.equal(url, '/api/auth/me'); options = init; return response(200, profile) } })
  assert.deepEqual(await client.request('/auth/me', { credentials: 'omit', cache: 'force-cache' }), profile)
  assert.equal(options.credentials, 'include'); assert.equal(options.cache, 'no-store'); assert.equal(options.redirect, 'error')
  for (const baseUrl of ['https://example.com', '//example.com', '/api?elsewhere', '/\\example.com']) assert.throws(() => createApiClient({ baseUrl }))
  await assert.rejects(client.request('https://example.com/auth/me'), /Chemin API/)
})
test('jeton CSRF frais avant chaque POST et aucune répétition automatique', async () => {
  const calls = []; let nonce = 0
  const client = createApiClient({ fetchImpl: async (url, init) => {
    calls.push([url, init])
    return url.endsWith('/csrf') ? response(200, { headerName: 'X-CSRF-TOKEN', token: `nonce-${++nonce}` }) : response(403, { code: 'ACCESS_DENIED' })
  } })
  for (let i = 0; i < 2; i++) await assert.rejects(client.request('/auth/logout', { method: 'POST' }), error => error.status === 403)
  assert.deepEqual(calls.map(call => call[0]), ['/api/auth/csrf', '/api/auth/logout', '/api/auth/csrf', '/api/auth/logout'])
  assert.equal(calls[1][1].headers['X-CSRF-TOKEN'], 'nonce-1'); assert.equal(calls[3][1].headers['X-CSRF-TOKEN'], 'nonce-2')
  assert.ok(calls.every(call => call[1].credentials === 'include'))
})
test('CSRF illisible ou refusé empêche entièrement le POST', async () => {
  for (const body of [{}, { headerName: 'X-OTHER', token: 'test' }, { headerName: 'X-CSRF-TOKEN', token: '' }]) {
    let calls = 0
    const client = createApiClient({ fetchImpl: async () => { calls++; return response(200, body) } })
    await assert.rejects(client.request('/auth/login', { method: 'POST' }), error => error.code === 'INVALID_RESPONSE')
    assert.equal(calls, 1)
  }
})
test('réponses 401 notifiées sauf flux explicite de connexion', async () => {
  let notifications = 0
  const client = createApiClient({ fetchImpl: async () => response(401, { code: 'INVALID_CREDENTIALS', message: 'information serveur non affichée' }) })
  const stop = client.onUnauthorized(() => notifications++)
  await assert.rejects(client.request('/auth/me')); assert.equal(notifications, 1)
  await assert.rejects(client.request('/auth/me', { authEvent: false })); assert.equal(notifications, 1)
  stop(); await assert.rejects(client.request('/auth/me')); assert.equal(notifications, 1)
})
test('erreurs réseau, HTML de proxy et JSON inattendu restent contrôlés', async () => {
  let client = createApiClient({ fetchImpl: async () => { throw new TypeError('détail privé de transport') } })
  await assert.rejects(client.request('/auth/me'), error => error.code === 'NETWORK_ERROR' && !error.message.includes('privé'))
  client = createApiClient({ fetchImpl: async () => new Response('<html>proxy</html>', { status: 502 }) })
  await assert.rejects(client.request('/auth/me'), error => error.status === 502)
  client = createApiClient({ fetchImpl: async () => new Response('<html>inattendu</html>', { status: 200 }) })
  await assert.rejects(client.request('/auth/me'), error => error.code === 'INVALID_RESPONSE')
})
test('204 de déconnexion ne nécessite aucun JSON', async () => {
  const client = createApiClient({ fetchImpl: async url => url.endsWith('/csrf') ? response(200, { headerName: 'X-CSRF-TOKEN', token: 'construit' }) : response(204) })
  assert.equal(await client.request('/auth/logout', { method: 'POST' }), null)
})
test('profil contrôlé, champs sensibles écartés et rôles non reconnus refusés', () => {
  const cleaned = validateProfile({ ...profile, passwordHash: 'valeur construite', password: 'test uniquement' })
  assert.deepEqual(Object.keys(cleaned), ['id', 'nom', 'login', 'roles']); assert.ok(Object.isFrozen(cleaned.roles))
  for (const roles of [[], ['ADMIN'], ['RESPONSABLE_DONNEES', 'RESPONSABLE_DONNEES']]) assert.throws(() => validateProfile({ ...profile, roles }))
  for (const id of [0, -1, '3', 1.5]) assert.throws(() => validateProfile({ ...profile, id }))
})
test('les deux rôles accèdent à l’import, le responsable ne peut pas ouvrir le suivi', () => {
  for (const user of [profile, operator, { ...profile, roles: ['RESPONSABLE_DONNEES', 'OPERATEUR_SUIVI'] }]) assert.equal(canAccessPage(user, '/importation'), true)
  assert.equal(canAccessPage(null, '/importation'), false)
  assert.equal(canAccessPage(profile, '/suivi/12'), false); assert.equal(canAccessPage(operator, '/suivi/12'), true)
  assert.equal(canAccessPage(profile, '/historique'), false)
})
test('retour après connexion limité aux pages locales réalisées', () => {
  assert.equal(safeReturnTo('/preparation'), '/preparation')
  assert.equal(safeReturnTo('/suivi'), '/suivi')
  assert.equal(safeReturnTo('/suivi/12'), '/suivi/12')
  for (const path of ['https://example.com', '//example.com', '/\\example.com', '/connexion', '/suivi/../seances', '/suivi/12?autre=1', '/suivi/0', null, {}]) assert.equal(safeReturnTo(path), '/importation')
})
test('restauration de session et absence de mot de passe dans l’état', async () => {
  const auth = createSessionController({ request: async () => profile })
  await auth.refresh()
  assert.equal(auth.getSnapshot().status, 'authenticated'); assert.equal(auth.getSnapshot().user.login, 'acteur')
  assert.equal('password' in auth.getSnapshot(), false); assert.equal('csrf' in auth.getSnapshot(), false)
})
test('session initiale absente et session devenue invalide distinguées', async () => {
  let allowed = false
  const auth = createSessionController({ request: async () => { if (!allowed) throw new ApiError(401, 'AUTHENTICATION_REQUIRED'); return profile } })
  await auth.refresh(); assert.equal(auth.getSnapshot().notice, null)
  allowed = true; await auth.refresh(); allowed = false; await auth.refresh()
  assert.equal(auth.getSnapshot().user, null); assert.equal(auth.getSnapshot().notice, 'SESSION_EXPIRED')
})
test('formulaire URL encodé, cookie géré par le client, secret non conservé', async () => {
  let received; let notifications = 0
  const auth = createSessionController({ request: async (path, options) => { received = [path, options]; return profile } }, { notifyOtherTabs: () => notifications++ })
  const syntheticPassword = 'Secret construit +&= test!'
  assert.equal(await auth.signIn(' acteur ', syntheticPassword), true)
  assert.equal(received[0], '/auth/login')
  assert.equal(new URLSearchParams(received[1].body).get('login'), 'acteur')
  assert.equal(new URLSearchParams(received[1].body).get('password'), syntheticPassword)
  assert.ok(!JSON.stringify(auth.getSnapshot()).includes(syntheticPassword)); assert.equal(notifications, 1)
})
test('mauvais identifiants, CSRF et réseau ont des messages distincts', async () => {
  for (const [error, expected] of [[new ApiError(401, 'INVALID_CREDENTIALS'), /incorrect/], [new ApiError(403, 'ACCESS_DENIED'), /sécurité/], [new ApiError(0, 'NETWORK_ERROR'), /joindre/]]) {
    const auth = createSessionController({ request: async () => { throw error } })
    assert.equal(await auth.signIn('acteur', 'secret de test'), false)
    assert.match(auth.getSnapshot().message, expected); assert.equal(auth.getSnapshot().user, null)
  }
  assert.match(errorMessage(new ApiError(403, 'ACCESS_DENIED')), /Accès refusé/)
})
test('les messages de refus restent visibles après vérification au retour sur l’onglet', async () => {
  const auth = createSessionController({ request: async () => { throw new ApiError(401, 'INVALID_CREDENTIALS') } })
  await auth.signIn('acteur', 'incorrect'); await auth.refresh()
  assert.match(auth.getSnapshot().message, /incorrect/)
})
test('aucune session restaurée à partir d’une réponse invalide ou d’un réseau indisponible', async () => {
  const auth = createSessionController({ request: async () => ({ roles: ['OPERATEUR_SUIVI'] }) })
  await auth.refresh(); assert.equal(auth.getSnapshot().status, 'unavailable'); assert.equal(auth.getSnapshot().user, null)
})
test('un échec de déconnexion ne prétend pas avoir fermé la session ; nouvelle tentative possible', async () => {
  let deny = false
  const auth = createSessionController({ request: async path => { if (path === '/auth/me') return profile; if (deny) throw new ApiError(0, 'NETWORK_ERROR'); return null } })
  await auth.refresh(); deny = true; assert.equal(await auth.signOut(), false)
  assert.equal(auth.getSnapshot().status, 'logout-error'); assert.match(auth.getSnapshot().message, /confirmée/)
  await auth.refresh(); assert.equal(auth.getSnapshot().status, 'logout-error')
  deny = false; assert.equal(await auth.signOut(), true); assert.equal(auth.getSnapshot().user, null); assert.equal(auth.getSnapshot().notice, 'SIGNED_OUT')
})
test('connexion refusée en double pendant la première tentative', async () => {
  const pending = deferred(); let calls = 0
  const auth = createSessionController({ request: () => { calls++; return pending.promise } })
  const first = auth.signIn('acteur', 'secret-test'); assert.equal(await auth.signIn('acteur', 'second-test'), false)
  pending.resolve(profile); await first; assert.equal(calls, 1)
})
test('vérifications simultanées regroupées sans heartbeat', async () => {
  const pending = deferred(); let calls = 0
  const auth = createSessionController({ request: () => { calls++; return pending.promise } })
  const first = auth.refresh(); const second = auth.refresh(); pending.resolve(profile); await Promise.all([first, second]); assert.equal(calls, 1)
})
test('une réponse de profil ancienne ne restaure pas une session après déconnexion', async () => {
  const pending = deferred(); let slow = false
  const auth = createSessionController({ request: async path => path === '/auth/logout' ? null : slow ? pending.promise : profile })
  await auth.refresh(); slow = true; const oldCheck = auth.refresh(); await auth.signOut(); pending.resolve(profile); await oldCheck
  assert.equal(auth.getSnapshot().status, 'anonymous'); assert.equal(auth.getSnapshot().user, null)
})
test('changement de session inter-onglets : une ancienne réponse ne remplace pas le nouveau profil', async () => {
  const old = deferred(); let calls = 0
  const auth = createSessionController({ request: () => ++calls === 1 ? old.promise : Promise.resolve(operator) })
  const first = auth.refresh(); await auth.refresh({ force: true }); old.resolve(profile); await first
  assert.equal(auth.getSnapshot().user.id, operator.id)
})
test('401 d’une API protégée invalide aussi les vérifications encore en vol', async () => {
  const pending = deferred()
  const auth = createSessionController({ request: () => pending.promise })
  const check = auth.refresh(); auth.expire(); pending.resolve(profile); await check
  assert.equal(auth.getSnapshot().notice, 'SESSION_EXPIRED'); assert.equal(auth.getSnapshot().user, null)
})
