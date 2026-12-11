import React from 'react'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import App from '../src/App.jsx'
import { AuthProvider } from '../src/auth/AuthProvider.jsx'
import { ApiError, createApiClient } from '../src/lib/httpClient.js'
import { executionCommandError } from '../src/lib/executionApi.js'

test('distingue la liaison IoT indisponible du refus du planificateur', () => {
  expect(executionCommandError(new ApiError(503, 'IOT_UNAVAILABLE'))).toMatch(/simulateur IoT est indisponible/)
  expect(executionCommandError(new ApiError(503, 'SIMULATION_UNAVAILABLE'))).toMatch(/planificateur de cette exécution/)
})

const operator = { id: 4, login: 'operateur', nom: 'Opérateur de test', roles: ['OPERATEUR_SUIVI'] }
const responsible = { id: 5, login: 'responsable', nom: 'Responsable de test', roles: ['RESPONSABLE_DONNEES'] }
const original = { id: 12, indexMesure: 2, elapsedSeconds: 0.875, bpm: 72.125, qualite: 'VALIDATED', csvLineNumber: 4 }
const reply = (body, status = 200) => new Response(JSON.stringify(body), { status })
const deferred = () => { let resolve; const promise = new Promise(done => { resolve = done }); return { promise, resolve } }

function view(state = 'PREPARED', { id = 9, source = 'IMPORTED', position = 0, point, owner = operator.id } = {}) {
  return {
    id, source, operateurId: owner, seanceId: 7, configuration: null, bilanImport: null,
    etat: { etat: state, positionCourante: position, dateDebut: null, dateFin: null },
    ...(point ? { derniereMesureRelue: point } : {}),
  }
}

function page(etat, positionCourante, {
  id = 9, source = 'IMPORTED', nextPosition = positionCourante, points = [],
} = {}) {
  return { executionId: id, source, etat, positionCourante, nextPosition, points }
}

function mount(path = '/suivi/9', { profile = operator, read = () => reply(view()), write, csrf, history, list } = {}) {
  let account = profile
  let lastView
  const fetchImpl = vi.fn((path, options) => {
    if (path === '/api/auth/me') return account ? reply(account) : reply({ code: 'AUTHENTICATION_REQUIRED' }, 401)
    if (path === '/api/auth/csrf') return csrf ? csrf() : reply({ headerName: 'X-CSRF-TOKEN', token: 'jeton-test' })
    if (path === '/api/auth/login') return reply(account = operator)
    if (path === '/api/seances?page=0&size=20') return reply({ content: [], page: 0, size: 20, hasNext: false })
    if (path.startsWith('/api/executions?')) {
      if (list) return list(new URLSearchParams(path.split('?')[1]), options)
      return reply({ content: [], page: 0, size: 20, hasNext: false })
    }
    if (/^\/api\/executions\/\d+$/.test(path)) return Promise.resolve(read(path, options)).then(async response => {
      if (response.ok) lastView = await response.clone().json()
      return response
    })
    if (path.endsWith('/surveillance')) return reply({
      executionId: lastView.id, seanceId: lastView.seanceId, source: lastView.source,
      position: lastView.etat.positionCourante, status: 'NON_EVALUABLE', bpm: null, elapsedSeconds: null,
      reasons: [lastView.etat.positionCourante === 0 ? 'AUCUNE_MESURE' : 'MESURE_MANQUANTE'],
      variation: null, rules: { minBpm: 70, maxBpm: 110, variationBpm: 20, maxIntervalSeconds: 5 }, experimental: true,
    })
    if (path.includes('/mesures?')) {
      const after = Number(new URLSearchParams(path.split('?')[1]).get('afterPosition'))
      if (history) return history(after, options)
      const known = Math.max(after, lastView.etat.positionCourante)
      return reply(page(lastView.etat.etat, known, { id: lastView.id, source: lastView.source }))
    }
    if (path.startsWith('/api/executions/') && options.method === 'POST' && write) return write(path, options)
    throw new Error('Requête imprévue ' + path)
  })
  const client = createApiClient({ fetchImpl })
  render(<MemoryRouter initialEntries={[path]}><AuthProvider client={client}><App /></AuthProvider></MemoryRouter>)
  return fetchImpl
}

function analysisResponse(overrides = {}) {
  return {
    executionId: 9, seanceId: 7, source: 'IMPORTED', position: 60, forecastAt: 59,
    horizonSeconds: 10, experimental: true,
    arima: { model: 'ARIMA', version: 'bidmc-arima-v1', status: 'OK', bpm: 73.25, trend: null, reason: null },
    xgboost: { model: 'XGBOOST', version: 'bidmc-xgboost-v1', status: 'OK', bpm: null, trend: 'HAUSSE', reason: null },
    ...overrides,
  }
}

test('déclenche une seule analyse sur clic avec CSRF et rend les deux résultats réels', async () => {
  const response = deferred()
  const network = mount('/suivi/9', { read: () => reply(view('STOPPED', { position: 60 })), write: () => response.promise })
  const button = await screen.findByRole('button', { name: 'Lancer l’analyse' })
  const panel = screen.getByRole('region', { name: 'Analyse de la fréquence cardiaque' })
  expect(callsFor(network, '/api/executions/9/analyses')).toHaveLength(0)
  await subscribed()
  expect(callsFor(network, '/api/executions/9/analyses')).toHaveLength(0)

  fireEvent.click(button)
  fireEvent.click(button)
  expect(button.disabled).toBe(true)
  expect(within(panel).getByText('Calcul en cours…')).toBeTruthy()
  await waitFor(() => expect(callsFor(network, '/api/executions/9/analyses')).toHaveLength(1))
  const options = callsFor(network, '/api/executions/9/analyses')[0][1]
  expect(options.method).toBe('POST')
  expect(options.headers['X-CSRF-TOKEN']).toBe('jeton-test')
  expect(options.body).toBeUndefined()
  response.resolve(reply(analysisResponse()))
  expect(await within(panel).findByText('73,25 BPM')).toBeTruthy()
  expect(within(panel).getByText('HAUSSE')).toBeTruthy()
  expect(within(panel).getByText(/Horizon \+10 s.*Référence 59 s.*Position 60/)).toBeTruthy()
  expect(within(panel).getByText(/Résultats expérimentaux/)).toBeTruthy()
})

test('refuse un résultat destiné à une autre exécution', async () => {
  mount('/suivi/9', { write: () => reply(analysisResponse({ executionId: 112 })) })
  fireEvent.click(await screen.findByRole('button', { name: 'Lancer l’analyse' }))
  expect((await screen.findByRole('alert')).textContent).toMatch(/réponse du serveur est inattendue/)
  expect(screen.queryByText('HAUSSE')).toBeNull()
})

test('présente les données insuffisantes et une panne FastAPI sans valeur de remplacement', async () => {
  const valid = analysisResponse()
  mount('/suivi/9', { write: () => reply(analysisResponse({
    arima: { ...valid.arima, status: 'INSUFFICIENT_DATA', bpm: null, reason: 'HISTORY_GAP_TOO_LONG' },
    xgboost: { ...valid.xgboost, status: 'SERVICE_UNAVAILABLE', trend: null, reason: 'FASTAPI_TIMEOUT' },
  })) })
  const button = await screen.findByRole('button', { name: 'Lancer l’analyse' })
  const panel = screen.getByRole('region', { name: 'Analyse de la fréquence cardiaque' })
  fireEvent.click(button)
  expect(await within(panel).findByText('Une lacune dépasse deux secondes.')).toBeTruthy()
  expect(within(panel).getByText(/délai de réponse du service d’analyse est dépassé/)).toBeTruthy()
  expect(within(panel).getAllByText('—')).toHaveLength(2)
})

test('annule la requête lorsque l’opérateur quitte le suivi', async () => {
  const response = deferred()
  const network = mount('/suivi/9', { write: () => response.promise })
  fireEvent.click(await screen.findByRole('button', { name: 'Lancer l’analyse' }))
  await waitFor(() => expect(callsFor(network, '/api/executions/9/analyses')).toHaveLength(1))
  fireEvent.click(screen.getByRole('link', { name: 'Ouvrir une autre exécution' }))
  expect(callsFor(network, '/api/executions/9/analyses')[0][1].signal.aborted).toBe(true)
  await act(async () => response.resolve(reply(analysisResponse())))
  expect(screen.queryByText('73,25 BPM')).toBeNull()
})

test('affiche le refus Spring sans valeur de modèle', async () => {
  mount('/suivi/9', { write: () => reply({ code: 'ACCESS_DENIED' }, 403) })
  fireEvent.click(await screen.findByRole('button', { name: 'Lancer l’analyse' }))
  expect((await screen.findByRole('alert')).textContent).toMatch(/Accès refusé/)
  expect(screen.queryByText('HAUSSE')).toBeNull()
})

const action = name => screen.getByRole('button', { name })
const callsFor = (request, path) => request.mock.calls.filter(([url]) => url === path)
const tick = async ms => { await act(async () => { await vi.advanceTimersByTimeAsync(ms) }) }
const settle = async () => { await act(async () => {}) }

const sockets = []
class TestSocket {
  constructor(url) { this.url = url; sockets.push(this) }
  message(value) { this.onmessage?.({ data: JSON.stringify(value) }) }
  serverClose(code = 1006) { this.onclose?.({ code }) }
  close = vi.fn()
}

const subscribed = async (id = 9) => {
  await act(async () => {})
  await act(async () => sockets.at(-1).message({ type: 'SUBSCRIBED', executionId: id }))
}

beforeEach(() => {
  sockets.length = 0
  vi.stubGlobal('WebSocket', TestSocket)
})
afterEach(() => {
  cleanup()
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

test('ouvre une exécution existante par son numéro et refuse un identifiant invalide', async () => {
  const network = mount('/suivi', { read: () => reply(view('PREPARED', { id: 12 })) })
  const ref = await screen.findByLabelText('Numéro d’exécution')
  fireEvent.change(ref, { target: { value: '3.5' } })
  fireEvent.click(action('Ouvrir'))
  expect(screen.getByRole('alert').textContent).toMatch(/entier et positif/)
  expect(network.mock.calls.some(([path]) => path.startsWith('/api/executions/'))).toBe(false)

  fireEvent.change(ref, { target: { value: '12' } })
  fireEvent.click(action('Ouvrir'))
  expect(await screen.findByRole('heading', { name: 'Suivi de l’exécution nº 12' })).toBeTruthy()
  expect(await screen.findByText('Préparée')).toBeTruthy()
  expect(callsFor(network, '/api/executions/12')).toHaveLength(1)
})

test('liste les deux sources, filtre, pagine et ouvre une exécution en lecture seule', async () => {
  const item = (id, source = 'SIMULATED') => ({
    id, seanceId: id + 20, source, etat: source === 'SIMULATED' ? 'PREPARED' : 'STOPPED',
    positionCourante: source === 'SIMULATED' ? 0 : 7,
    nomFichier: source === 'IMPORTED' ? 'session.csv' : null, dateCreationSeance: '2026-12-09T21:00:00Z',
  })
  const simulated = item(21)
  const imported = item(20, 'IMPORTED')
  const network = mount('/suivi', {
    read: () => reply(view('STOPPED', { id: 20, position: 7 })),
    list: params => {
      const page = Number(params.get('page'))
      const source = params.get('source')
      const content = source ? [source === 'SIMULATED' ? simulated : imported]
        : page ? [item(1)] : [simulated, imported, ...Array.from({ length: 18 }, (_, i) => item(19 - i))]
      return reply({ content, page, size: 20, hasNext: !source && page === 0 })
    },
  })
  const table = await screen.findByRole('table', { name: 'Exécutions de l’opérateur' })
  const rows = within(table).getAllByRole('row')
  expect(within(rows[1]).getByRole('rowheader').textContent).toBe('nº 21')
  expect(within(rows[2]).getByText('session.csv')).toBeTruthy()
  expect(within(rows[2]).getByText('nº 40')).toBeTruthy()
  expect(within(rows[2]).getByText('7')).toBeTruthy()
  expect(within(rows[2]).getByText('Arrêtée')).toBeTruthy()
  fireEvent.click(action('Suivante'))
  expect(await screen.findByText('Page 2')).toBeTruthy()
  expect(action('Suivante').disabled).toBe(true)
  fireEvent.change(screen.getByLabelText('Source des exécutions'), { target: { value: 'SIMULATED' } })
  expect(await screen.findByText('Page 1')).toBeTruthy()
  expect(screen.queryByText('session.csv')).toBeNull()
  fireEvent.change(screen.getByLabelText('Source des exécutions'), { target: { value: 'IMPORTED' } })
  expect(await screen.findByText('session.csv')).toBeTruthy()
  expect(screen.queryByText('Simulée')).toBeNull()
  fireEvent.click(screen.getByRole('link', { name: 'Ouvrir le suivi de l’exécution nº 20' }))
  expect(await screen.findByRole('heading', { name: 'Suivi de l’exécution nº 20' })).toBeTruthy()
  expect(await screen.findByText('Exécution arrêtée.')).toBeTruthy()
  expect(action('Démarrer').disabled).toBe(true)
  expect(callsFor(network, '/api/executions?page=1&size=20')).toHaveLength(1)
  expect(callsFor(network, '/api/executions?page=0&size=20&source=IMPORTED')).toHaveLength(1)
  expect(network.mock.calls.every(([, options]) => options.method === 'GET')).toBe(true)
})

test('affiche le refus de consultation et permet de relancer la liste', async () => {
  let first = true
  mount('/suivi', { list: () => {
    if (first) {
      first = false
      return reply({ code: 'ACCESS_DENIED' }, 403)
    }
    return reply({ content: [], page: 0, size: 20, hasNext: false })
  } })
  expect((await screen.findByRole('alert')).textContent).toMatch(/pas accès à la liste/)
  fireEvent.click(action('Réessayer la liste'))
  expect(await screen.findByText('Aucune exécution sur cette page.')).toBeTruthy()
})

test('pilote les quatre commandes selon l’état et consulte le point après les POST', async () => {
  let current = view()
  const states = { demarrer: 'RUNNING', pause: 'PAUSED', reprendre: 'RUNNING', arreter: 'STOPPED' }
  const network = mount('/suivi/9', { read: () => reply(current), write: path => {
    const name = path.split('/').pop()
    current = view(states[name], name === 'demarrer' ? {} : { position: 2, point: original })
    const { derniereMesureRelue, ...commandReply } = current
    return reply(commandReply)
  } })
  expect(await screen.findByText('Préparée')).toBeTruthy()
  expect(action('Démarrer').disabled).toBe(true)
  await subscribed()
  expect(action('Démarrer').disabled).toBe(false)
  for (const name of ['Pause', 'Reprendre', 'Arrêter']) expect(action(name).disabled).toBe(true)

  fireEvent.click(action('Démarrer'))
  expect(await screen.findByText('En cours')).toBeTruthy()
  expect(action('Démarrer').disabled).toBe(true)
  expect(action('Reprendre').disabled).toBe(true)
  fireEvent.click(action('Pause'))
  expect(await screen.findByText('En pause')).toBeTruthy()
  expect(screen.getByText('Exécution en pause.')).toBeTruthy()
  expect(screen.getByText('72,125 BPM')).toBeTruthy()
  expect(screen.getByText('0,875 s')).toBeTruthy()
  expect(screen.getByText('Index d’origine 2 · ligne CSV 4')).toBeTruthy()
  expect(action('Pause').disabled).toBe(true)

  fireEvent.click(action('Reprendre'))
  expect(await screen.findByText('En cours')).toBeTruthy()
  fireEvent.click(action('Arrêter'))
  expect(await screen.findByText('Arrêtée')).toBeTruthy()
  expect(screen.getByText('Exécution arrêtée.')).toBeTruthy()
  expect(screen.queryByText('Exécution terminée.')).toBeNull()
  for (const name of ['Démarrer', 'Pause', 'Reprendre', 'Arrêter']) expect(action(name).disabled).toBe(true)
  expect(screen.getByText('72,125 BPM')).toBeTruthy()

  for (const command of Object.keys(states)) {
    const [[, options]] = callsFor(network, '/api/executions/9/' + command)
    expect(options).toMatchObject({
      method: 'POST', credentials: 'include', cache: 'no-store', headers: { 'X-CSRF-TOKEN': 'jeton-test' },
    })
    expect(options.body).toBeUndefined()
  }
  expect(callsFor(network, '/api/auth/csrf')).toHaveLength(4)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(5)
})

test('une commande en cours bloque les doubles clics et un conflit relit l’état sans rejeu', async () => {
  const pending = deferred()
  let current = view()
  const write = vi.fn(() => pending.promise)
  const network = mount('/suivi/9', { read: () => reply(current), write })
  await screen.findByText('Préparée')
  await subscribed()
  const start = action('Démarrer')
  fireEvent.click(start)
  fireEvent.click(start)
  expect(start.disabled).toBe(true)
  expect(await screen.findByText('Vérification de la commande…')).toBeTruthy()

  current = view('RUNNING', { position: 1 })
  await act(async () => pending.resolve(reply({ code: 'INVALID_EXECUTION_TRANSITION' }, 409)))
  expect(await screen.findByText('En cours')).toBeTruthy()
  expect(screen.getByRole('alert').textContent).toMatch(/incompatible/)
  expect(write).toHaveBeenCalledTimes(1)
  expect(callsFor(network, '/api/executions/9/demarrer')).toHaveLength(1)
  expect(action('Démarrer').disabled).toBe(true)
})

test('un refus du jeton CSRF empêche le POST et laisse l’opérateur vérifier l’état', async () => {
  const network = mount('/suivi/9', { csrf: () => reply({ code: 'ACCESS_DENIED' }, 403) })
  await screen.findByText('Préparée')
  await subscribed()
  fireEvent.click(action('Démarrer'))
  expect((await screen.findByRole('alert')).textContent).toMatch(/CSRF/)
  await waitFor(() => expect(action('Démarrer').disabled).toBe(false))
  expect(callsFor(network, '/api/executions/9/demarrer')).toHaveLength(0)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(2)
})

test('le Responsable des données est refusé avant toute lecture ou commande', async () => {
  const network = mount('/suivi/9', { profile: responsible })
  expect(await screen.findByRole('heading', { name: 'Accès refusé' })).toBeTruthy()
  expect(network.mock.calls.map(([path]) => path).filter(path => path.startsWith('/api/executions/'))).toEqual([])
  expect(screen.queryByRole('button', { name: 'Démarrer' })).toBeNull()
})

test('le retour après connexion conserve l’identifiant de l’exécution', async () => {
  mount('/suivi/9', { profile: null })
  await screen.findByRole('heading', { name: 'Connexion' })
  fireEvent.change(screen.getByLabelText('Identifiant'), { target: { value: 'operateur' } })
  fireEvent.change(screen.getByLabelText('Mot de passe'), { target: { value: 'mot-de-passe-de-test' } })
  fireEvent.submit(screen.getByLabelText('Identifiant').form)
  expect(await screen.findByText('Préparée')).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'Suivi de l’exécution nº 9' })).toBeTruthy()
})

test('une lecture refusée signale l’accès et n’affiche aucune commande', async () => {
  mount('/suivi/9', { read: () => reply({ code: 'ACCESS_DENIED' }, 403) })
  expect((await screen.findByRole('alert')).textContent).toMatch(/inaccessible/)
  expect(screen.queryByRole('button', { name: 'Démarrer' })).toBeNull()
  expect(sockets).toHaveLength(0)
})

test('une réponse incohérente est rejetée puis le nouvel essai affiche l’exécution', async () => {
  const read = vi.fn().mockImplementationOnce(() => reply(view('PREPARED', { owner: 88 })))
    .mockImplementation(() => reply(view()))
  mount('/suivi/9', { read })
  expect((await screen.findByRole('alert')).textContent).toMatch(/réponse du serveur est inattendue/)
  expect(screen.queryByRole('button', { name: 'Démarrer' })).toBeNull()
  fireEvent.click(action('Réessayer'))
  expect(await screen.findByText('Préparée')).toBeTruthy()
})

test('l’actualisation REST se répète pendant la lecture puis s’arrête en état terminal', async () => {
  vi.useFakeTimers()
  let current = view('RUNNING')
  const network = mount('/suivi/9', { read: () => reply(current) })
  await settle()
  expect(screen.getByText('En cours')).toBeTruthy()
  expect(screen.getByText('Aucune mesure relue pour le moment.')).toBeTruthy()
  await subscribed()

  current = view('RUNNING', { position: 1, point: original })
  await tick(1000)
  expect(screen.getByText('72,125 BPM')).toBeTruthy()
  expect(callsFor(network, '/api/executions/9')).toHaveLength(2)
  await tick(1000)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(3)

  current = view('FINISHED', { position: 2, point: original })
  await tick(1000)
  expect(screen.getByText('Terminée')).toBeTruthy()
  await tick(5000)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(4)
  expect(network.mock.calls.every(([path]) => !path.startsWith('/ws'))).toBe(true)
})

test('une lecture ancienne annulée par Pause ne peut pas réafficher l’état En cours', async () => {
  vi.useFakeTimers()
  const late = deferred()
  let current = view('RUNNING', { position: 1, point: original })
  const read = vi.fn().mockImplementationOnce(() => reply(current))
    .mockImplementationOnce(() => late.promise)
    .mockImplementation(() => reply(current))
  const network = mount('/suivi/9', { read, write: () => {
    current = view('PAUSED', { position: 1, point: original })
    return reply(view('PAUSED', { position: 1 }))
  } })
  await settle()
  await tick(1000)
  const [, oldRead] = callsFor(network, '/api/executions/9')[1]
  expect(oldRead.signal.aborted).toBe(false)
  await act(async () => fireEvent.click(action('Pause')))
  expect(screen.getByText('En pause')).toBeTruthy()
  expect(oldRead.signal.aborted).toBe(true)
  await act(async () => late.resolve(reply(view('RUNNING', { position: 1, point: original }))))
  expect(screen.getByText('En pause')).toBeTruthy()
  expect(screen.queryByText('En cours')).toBeNull()
})

test('une coupure garde le dernier état confirmé et suspend les commandes jusqu’à la relecture', async () => {
  vi.useFakeTimers()
  const read = vi.fn().mockImplementationOnce(() => reply(view('RUNNING', { position: 1, point: original })))
    .mockRejectedValueOnce(new TypeError('Connexion interrompue'))
    .mockImplementation(() => reply(view('FINISHED', { position: 2, point: original })))
  const network = mount('/suivi/9', { read })
  await settle()
  await tick(1000)
  expect(screen.getByRole('alert').textContent).toMatch(/Impossible de joindre/)
  expect(screen.getByText('72,125 BPM')).toBeTruthy()
  expect(action('Pause').disabled).toBe(true)
  await tick(5000)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(2)
  await act(async () => fireEvent.click(action('Actualiser')))
  expect(screen.getByText('Terminée')).toBeTruthy()
})

test('la fenêtre d’observation se ferme sans interaction et une actualisation la rouvre', async () => {
  vi.useFakeTimers()
  const network = mount('/suivi/9', { read: () => reply(view('RUNNING', { source: 'SIMULATED' })) })
  await settle()
  expect(screen.queryByText(/^\d.* BPM$/)).toBeNull()
  await tick(59_999)
  await tick(1001)
  expect(screen.getByText(/Actualisation automatique en pause/)).toBeTruthy()
  const before = callsFor(network, '/api/executions/9').length
  await tick(5000)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(before)
  await act(async () => fireEvent.click(action('Actualiser')))
  expect(screen.getByText(/Actualisation REST toutes les secondes/)).toBeTruthy()
  await tick(1000)
  expect(callsFor(network, '/api/executions/9')).toHaveLength(before + 2)
})

test.each(['IMPORTED', 'SIMULATED'])('affiche le BPM %s en direct et dédoublonne les points', async source => {
  mount('/suivi/9', { read: () => reply(view('RUNNING', { source })) })
  await screen.findByText('En cours')
  await subscribed()
  const point = { type: 'POINT', executionId: 9, position: 1, index: 4, source, etat: 'RUNNING',
    elapsedSeconds: 1.25, bpm: 78.5928 }
  await act(async () => { sockets.at(-1).message(point); sockets.at(-1).message(point) })
  expect(screen.getByText('78,5928 BPM')).toBeTruthy()
  expect(screen.getByText('1 point affiché')).toBeTruthy()
  expect(screen.getByRole('region', { name: 'Fréquence cardiaque' }).querySelector('svg')).toBeTruthy()
})

test('le démarrage exige un SUBSCRIBED pour cette exécution', async () => {
  mount()
  await screen.findByText('Préparée')
  expect(sockets.at(-1).url).toMatch(/\/ws\/suivi\?executionId=9$/)
  expect(action('Démarrer').disabled).toBe(true)
  await subscribed(8)
  expect(screen.getByText(/Réponse du suivi en direct invalide/)).toBeTruthy()
  expect(action('Démarrer').disabled).toBe(true)
  fireEvent.click(action('Reconnecter le suivi'))
  await subscribed()
  expect(action('Démarrer').disabled).toBe(false)
})

test('la coupure WebSocket préserve les commandes REST, une révocation efface le graphique', async () => {
  mount('/suivi/9', { read: () => reply(view('RUNNING', { source: 'SIMULATED' })) })
  await screen.findByText('En cours')
  await subscribed()
  await act(async () => sockets.at(-1).message({ type: 'POINT', executionId: 9, position: 1, index: 0,
    source: 'SIMULATED', etat: 'RUNNING', elapsedSeconds: 1, bpm: 83 }))
  await act(async () => sockets.at(-1).serverClose())
  expect(screen.getByText('Connexion au suivi interrompue.')).toBeTruthy()
  expect(action('Pause').disabled).toBe(false)
  expect(within(screen.getByText('BPM actuel').parentElement).getByText('83 BPM')).toBeTruthy()
  fireEvent.click(action('Reconnecter le suivi'))
  await subscribed()
  await act(async () => sockets.at(-1).serverClose(1008))
  expect(screen.queryByText('83 BPM')).toBeNull()
  expect(screen.getByText('Le serveur a fermé l’accès au suivi.')).toBeTruthy()
})

test('reprend au dernier curseur et fusionne en ordre les points reçus pendant le rattrapage', async () => {
  vi.useFakeTimers()
  const waiting = deferred()
  let current = view('RUNNING', { source: 'SIMULATED', position: 1 })
  const first = { position: 1, index: 0, elapsedSeconds: 1, bpm: 78 }
  const second = { position: 2, index: 1, elapsedSeconds: 2, bpm: 81 }
  const third = { position: 3, index: 2, elapsedSeconds: 3, bpm: 83 }
  const history = vi.fn(after => after === 0
    ? reply(page('RUNNING', 1, { source: 'SIMULATED', points: [first] })) : waiting.promise)
  mount('/suivi/9', { read: () => reply(current), history })
  await settle()
  await subscribed()
  expect(screen.getByText('1 point affiché')).toBeTruthy()

  const disconnected = sockets.at(-1)
  await act(async () => disconnected.serverClose())
  await tick(1000)
  expect(sockets.at(-1)).not.toBe(disconnected)
  await subscribed()
  expect(screen.getByText('Récupération des mesures…')).toBeTruthy()
  expect(history.mock.calls.map(([cursor]) => cursor)).toEqual([0, 1])

  const frame = { type: 'POINT', etat: 'RUNNING', executionId: 9, source: 'SIMULATED' }
  await act(async () => sockets.at(-1).message({ ...frame, ...third }))
  current = view('RUNNING', { source: 'SIMULATED', position: 3 })
  await act(async () => waiting.resolve(reply(page('RUNNING', 3, { source: 'SIMULATED', points: [second, third] }))))
  await act(async () => sockets.at(-1).message({ ...frame, ...second }))
  expect(screen.getByText('3 points affichés')).toBeTruthy()
  const value = within(screen.getByText('BPM actuel').parentElement)
  expect(value.getByText('83 BPM')).toBeTruthy()
  expect(screen.getByText('Suivi en direct')).toBeTruthy()
})

test('le rechargement récupère toutes les pages et signale les positions historiques sans mesure', async () => {
  const history = vi.fn(after => reply(page('FINISHED', 251, { source: 'SIMULATED',
    nextPosition: after === 0 ? 250 : 251, points: after === 0 ? []
      : [{ position: 251, index: 250, elapsedSeconds: 251, bpm: 79 }],
  })))
  mount('/suivi/9', { read: () => reply(view('FINISHED', { source: 'SIMULATED', position: 251 })), history })
  await screen.findByText('Terminée')
  await subscribed()
  expect(history.mock.calls.map(([cursor]) => cursor)).toEqual([0, 250])
  expect(screen.getByText('1 point affiché')).toBeTruthy()
  expect(screen.getByText(/positions historiques/)).toBeTruthy()
  expect(screen.getByText('Exécution terminée.')).toBeTruthy()
})

test('une fin signalée sans point réconcilie l’état REST', async () => {
  let current = view('RUNNING')
  const network = mount('/suivi/9', { read: () => reply(current) })
  await screen.findByText('En cours')
  await subscribed()
  current = view('FINISHED')
  await act(async () => sockets.at(-1).message({ type: 'STATE', executionId: 9, source: 'IMPORTED',
    etat: 'FINISHED', position: 0 }))
  expect(await screen.findByText('Terminée')).toBeTruthy()
  expect(screen.getByText('Exécution terminée.')).toBeTruthy()
  expect(callsFor(network, '/api/executions/9')).toHaveLength(2)
})

test('un rattrapage refusé ne révèle aucune mesure et ne se reconnecte pas automatiquement', async () => {
  vi.useFakeTimers()
  const history = vi.fn(() => reply({ code: 'ACCESS_DENIED' }, 403))
  mount('/suivi/9', { history })
  await settle()
  await subscribed()
  expect(screen.getByText('Le serveur a fermé l’accès au suivi.')).toBeTruthy()
  expect(screen.queryByText(/points affichés/)).toBeNull()
  expect(action('Démarrer').disabled).toBe(true)
  await tick(12_000)
  expect(sockets).toHaveLength(1)
  expect(history).toHaveBeenCalledTimes(1)
})

test('une session expirée pendant la lecture retourne à la connexion', async () => {
  vi.useFakeTimers()
  const read = vi.fn().mockImplementationOnce(() => reply(view('RUNNING')))
    .mockImplementation(() => reply({ code: 'AUTHENTICATION_REQUIRED' }, 401))
  mount('/suivi/9', { read })
  await settle()
  expect(screen.getByText('En cours')).toBeTruthy()
  await tick(1000)
  expect(screen.getByRole('heading', { name: 'Connexion' })).toBeTruthy()
  expect(screen.getByRole('alert').textContent).toMatch(/session a expiré/)
})
