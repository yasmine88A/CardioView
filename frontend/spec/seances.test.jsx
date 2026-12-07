import React from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import App from '../src/App.jsx'
import { AuthProvider } from '../src/auth/AuthProvider.jsx'
import { ApiError } from '../src/lib/httpClient.js'

afterEach(cleanup)

const operator = { id: 4, login: 'acteur', nom: 'Opérateur de test', roles: ['OPERATEUR_SUIVI'] }
const responsible = { ...operator, id: 3, roles: ['RESPONSABLE_DONNEES'] }
const imported = { id: 7, nomFichier: 'fixture.csv', source: 'IMPORTED', dateCreation: '2026-01-01T12:00:00Z', nbMesures: 4, dureeSecondes: 6 }
const simulated = { ...imported, id: 8, nomFichier: null, source: 'SIMULATED', nbMesures: 0, dureeSecondes: 120 }
const receipt = source => ({ id: 9, seanceId: source === 'IMPORTED' ? 7 : 8, source,
  etat: { etat: 'PREPARED', positionCourante: 0, dateDebut: null, dateFin: null } })
const deferred = () => { let resolve; const promise = new Promise(done => { resolve = done }); return { promise, resolve } }

function mount(path, { profile = operator, lists, writes, loginUser = operator } = {}) {
  const listeners = new Set()
  let current = profile
  const api = {
    request: vi.fn(async (path, options) => {
      if (path === '/auth/me') {
        if (!current) throw new ApiError(401, 'AUTHENTICATION_REQUIRED')
        return current
      }
      if (path === '/auth/login') return (current = loginUser)
      if (path.startsWith('/seances?')) {
        const q = new URLSearchParams(path.split('?')[1])
        const page = Number(q.get('page')), size = Number(q.get('size')), source = q.get('source')
        return lists ? lists({ page, size, source, signal: options.signal })
          : { content: [imported, simulated].filter(item => !source || item.source === source), page, size, hasNext: false }
      }
      if (options?.method === 'POST') {
        try { return writes ? await writes(path, options) : receipt(path === '/simulations' ? 'SIMULATED' : 'IMPORTED') }
        catch (error) {
          if (error.status === 401) { current = null; listeners.forEach(callback => callback()) }
          throw error
        }
      }
      throw new Error('Requête inattendue')
    }),
    onUnauthorized(callback) { listeners.add(callback); return () => listeners.delete(callback) },
  }
  render(<MemoryRouter initialEntries={[path]}><AuthProvider client={api}><App /></AuthProvider></MemoryRouter>)
  return api
}

function fillSimulation({ duration = '120', cadence = '2', bpm = '75,125', seed = '' } = {}) {
  for (const [label, value] of [['Durée (s)', duration], ['Cadence (s)', cadence], ['BPM initial', bpm], ['Graine (facultative)', seed]]) {
    fireEvent.change(screen.getByLabelText(label), { target: { value } })
  }
}

test('affiche les données du serveur, les sources, durées et mesures', async () => {
  const api = mount('/seances')
  expect(await screen.findByText('fixture.csv')).toBeTruthy()
  expect(within(screen.getByRole('table')).getByText('Simulée')).toBeTruthy()
  expect(screen.getByText('6 s')).toBeTruthy()
  expect(screen.getByText('120 s')).toBeTruthy()
  expect(screen.getByText('4')).toBeTruthy()
  expect(screen.getAllByRole('button', { name: /Préparer une exécution/ })).toHaveLength(1)
  expect(api.request).toHaveBeenCalledWith('/seances?page=0&size=20', expect.objectContaining({ signal: expect.any(AbortSignal) }))
})

test('pagine côté serveur puis réinitialise la page lorsque le filtre ou la taille change', async () => {
  const api = mount('/seances', { lists: ({ source, page, size }) => ({
    content: source === 'SIMULATED' ? [simulated] : [imported], page, size, hasNext: page === 0,
  }) })
  await screen.findByText('fixture.csv')
  fireEvent.click(screen.getByRole('button', { name: 'Suivante' }))
  await screen.findByText('Page 2')
  fireEvent.change(screen.getByLabelText('Source'), { target: { value: 'SIMULATED' } })
  await within(await screen.findByRole('table')).findByText('Simulée')
  expect(screen.getByText('Page 1')).toBeTruthy()
  expect(screen.queryByText('fixture.csv')).toBeNull()
  fireEvent.change(screen.getByLabelText('Séances par page'), { target: { value: '10' } })
  await within(await screen.findByRole('table')).findByText('Simulée')
  expect(api.request.mock.calls.map(([path]) => path)).toContain('/seances?page=0&size=10&source=SIMULATED')
})

test('écarte une réponse tardive de la liste après un changement de filtre', async () => {
  const previous = deferred()
  mount('/seances', { lists: ({ source, page, size }) => source
    ? { content: [simulated], page, size, hasNext: false } : previous.promise })
  await screen.findByText('Chargement des séances…')
  fireEvent.change(screen.getByLabelText('Source'), { target: { value: 'SIMULATED' } })
  await within(await screen.findByRole('table')).findByText('Simulée')
  await act(async () => previous.resolve({ content: [imported], page: 0, size: 20, hasNext: false }))
  expect(screen.queryByText('fixture.csv')).toBeNull()
})

test('une erreur de liste est suivie d’un état vide après nouvelle lecture', async () => {
  const lists = vi.fn().mockRejectedValueOnce(new ApiError(0, 'NETWORK_ERROR'))
    .mockResolvedValueOnce({ content: [], page: 0, size: 20, hasNext: false })
  mount('/seances', { lists })
  expect((await screen.findByRole('alert')).textContent).toContain('Impossible de joindre')
  fireEvent.click(screen.getByRole('button', { name: 'Réessayer la liste' }))
  expect(await screen.findByText(/Aucune séance sur cette page/)).toBeTruthy()
  expect(screen.getByRole('button', { name: 'Suivante' }).disabled).toBe(true)
})

test('la préparation importée exige une sélection, bloque les doubles clics et affiche la réponse', async () => {
  const pending = deferred()
  const writes = vi.fn(() => pending.promise)
  mount('/seances', { writes })
  fireEvent.click(await screen.findByRole('button', { name: 'Préparer une exécution pour la séance nº 7' }))
  expect(writes).not.toHaveBeenCalled()
  const confirm = screen.getByRole('button', { name: 'Préparer l’exécution' })
  fireEvent.click(confirm)
  fireEvent.click(confirm)
  expect(writes).toHaveBeenCalledTimes(1)
  expect(writes).toHaveBeenCalledWith('/seances/7/executions', expect.objectContaining({ method: 'POST' }))
  expect(writes.mock.calls[0][1].body).toBeUndefined()
  await act(async () => pending.resolve(receipt('IMPORTED')))
  expect(await screen.findByText('PREPARED')).toBeTruthy()
  expect(screen.getByText(/n’a pas démarré/)).toBeTruthy()
  expect(screen.getByRole('link', { name: 'Ouvrir le pilotage' }).getAttribute('href')).toBe('/suivi/9')
})

test('le formulaire transmet les décimales et une graine 64 bits sans arrondi', async () => {
  const writes = vi.fn(async () => receipt('SIMULATED'))
  mount('/simulations/nouvelle', { writes })
  await screen.findByRole('heading', { name: 'Nouvelle simulation' })
  fillSimulation({ seed: '9223372036854775807' })
  fireEvent.change(screen.getByLabelText('Scénario'), { target: { value: 'BAISSE' } })
  fireEvent.click(screen.getByRole('button', { name: 'Préparer la simulation' }))
  expect(await screen.findByText('PREPARED')).toBeTruthy()
  expect(writes).toHaveBeenCalledTimes(1)
  expect(writes.mock.calls[0][0]).toBe('/simulations')
  expect(writes.mock.calls[0][1].headers).toEqual({ 'Content-Type': 'application/json' })
  expect(writes.mock.calls[0][1].body).toBe('{"dureeSecondes":120,"intervalleSecondes":2,"scenario":"BAISSE","bpmInitial":75.125,"graine":9223372036854775807}')
  expect(screen.getByRole('button', { name: 'Préparer la simulation' }).disabled).toBe(true)
  expect(screen.getByRole('link', { name: 'Ouvrir le pilotage' }).getAttribute('href')).toBe('/suivi/9')
})

test.each([{ duration: '0' }, { cadence: '1.5' }, { bpm: '0' }, { seed: '9223372036854775808' }])(
  'les paramètres invalides ne partent pas au serveur (%o)', async fields => {
    const writes = vi.fn()
    mount('/simulations/nouvelle', { writes })
    await screen.findByRole('heading', { name: 'Nouvelle simulation' })
    fillSimulation(fields)
    fireEvent.click(screen.getByRole('button', { name: 'Préparer la simulation' }))
    expect(await screen.findByRole('alert')).toBeTruthy()
    expect(writes).not.toHaveBeenCalled()
  },
)

test.each([
  [400, 'INVALID_REQUEST', /refusé les paramètres/],
  [403, 'ACCESS_DENIED', /CSRF/],
  [0, 'TIMEOUT', /demande a pu aboutir/],
])('le formulaire signale une erreur %i sans répéter le POST', async (status, code, message) => {
  const writes = vi.fn().mockRejectedValue(new ApiError(status, code))
  mount('/simulations/nouvelle', { writes })
  await screen.findByRole('heading', { name: 'Nouvelle simulation' })
  fillSimulation()
  fireEvent.click(screen.getByRole('button', { name: 'Préparer la simulation' }))
  expect((await screen.findByRole('alert')).textContent).toMatch(message)
  expect(writes).toHaveBeenCalledTimes(1)
  expect(writes.mock.calls[0][1].body).not.toContain('graine')
  expect(screen.queryByText('PREPARED')).toBeNull()
})

test.each(['/seances', '/simulations/nouvelle'])('un responsable ne peut pas ouvrir %s', async path => {
  const api = mount(path, { profile: responsible })
  expect(await screen.findByRole('heading', { name: 'Accès refusé' })).toBeTruthy()
  expect(api.request.mock.calls.every(([route]) => route === '/auth/me')).toBe(true)
})

test('la session expirée pendant une préparation renvoie à la connexion', async () => {
  mount('/simulations/nouvelle', { writes: () => Promise.reject(new ApiError(401, 'AUTHENTICATION_REQUIRED')) })
  await screen.findByRole('heading', { name: 'Nouvelle simulation' })
  fillSimulation()
  fireEvent.click(screen.getByRole('button', { name: 'Préparer la simulation' }))
  expect(await screen.findByRole('heading', { name: 'Connexion', exact: true })).toBeTruthy()
  expect(screen.getByRole('alert').textContent).toMatch(/session a expiré/)
})

test('la connexion restaure une URL protégée de simulation', async () => {
  mount('/simulations/nouvelle', { profile: null })
  await screen.findByRole('heading', { name: 'Connexion', exact: true })
  await waitFor(() => expect(screen.getByLabelText('Identifiant').disabled).toBe(false))
  fireEvent.change(screen.getByLabelText('Identifiant'), { target: { value: 'acteur' } })
  fireEvent.change(screen.getByLabelText('Mot de passe'), { target: { value: 'fixture' } })
  fireEvent.click(screen.getByRole('button', { name: 'Se connecter', exact: true }))
  expect(await screen.findByRole('heading', { name: 'Nouvelle simulation' })).toBeTruthy()
})
