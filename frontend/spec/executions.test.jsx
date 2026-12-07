import React from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import App from '../src/App.jsx'
import { AuthProvider } from '../src/auth/AuthProvider.jsx'
import { createApiClient } from '../src/lib/httpClient.js'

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

function mount(path = '/suivi/9', { profile = operator, read = () => reply(view()), write, csrf } = {}) {
  let account = profile
  const fetchImpl = vi.fn((path, options) => {
    if (path === '/api/auth/me') return account ? reply(account) : reply({ code: 'AUTHENTICATION_REQUIRED' }, 401)
    if (path === '/api/auth/csrf') return csrf ? csrf() : reply({ headerName: 'X-CSRF-TOKEN', token: 'jeton-test' })
    if (path === '/api/auth/login') return reply(account = operator)
    if (path === '/api/seances?page=0&size=20') return reply({ content: [], page: 0, size: 20, hasNext: false })
    if (/^\/api\/executions\/\d+$/.test(path)) return read(path, options)
    if (path.startsWith('/api/executions/') && options.method === 'POST' && write) return write(path, options)
    throw new Error('Requête imprévue ' + path)
  })
  const client = createApiClient({ fetchImpl })
  render(<MemoryRouter initialEntries={[path]}><AuthProvider client={client}><App /></AuthProvider></MemoryRouter>)
  return fetchImpl
}

const action = name => screen.getByRole('button', { name })
const callsFor = (request, path) => request.mock.calls.filter(([url]) => url === path)
const tick = async ms => { await act(async () => { await vi.advanceTimersByTimeAsync(ms) }) }
const settle = async () => { await act(async () => {}) }

afterEach(() => {
  cleanup()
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
  expect(action('Démarrer').disabled).toBe(false)
  for (const name of ['Pause', 'Reprendre', 'Arrêter']) expect(action(name).disabled).toBe(true)

  fireEvent.click(action('Démarrer'))
  expect(await screen.findByText('En cours')).toBeTruthy()
  expect(action('Démarrer').disabled).toBe(true)
  expect(action('Reprendre').disabled).toBe(true)
  fireEvent.click(action('Pause'))
  expect(await screen.findByText('En pause')).toBeTruthy()
  expect(screen.getByText('72,125 BPM')).toBeTruthy()
  expect(screen.getByText('0,875 s')).toBeTruthy()
  expect(screen.getByText('Index d’origine 2 · ligne CSV 4')).toBeTruthy()
  expect(action('Pause').disabled).toBe(true)

  fireEvent.click(action('Reprendre'))
  expect(await screen.findByText('En cours')).toBeTruthy()
  fireEvent.click(action('Arrêter'))
  expect(await screen.findByText('Arrêtée')).toBeTruthy()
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
  expect(screen.queryByText(/BPM/)).toBeNull()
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
