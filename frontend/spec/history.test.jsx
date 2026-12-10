import React from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { cleanup, fireEvent, render, screen, within } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import App from '../src/App.jsx'
import { AuthProvider } from '../src/auth/AuthProvider.jsx'
import { createApiClient } from '../src/lib/httpClient.js'

const user = { id: 4, login: 'operateur', nom: 'Opérateur de test', roles: ['OPERATEUR_SUIVI'] }
const sessions = [
  { id: 2, source: 'SIMULATED', nomFichier: null, dateCreation: '2026-11-01T00:00:00Z', nbMesures: 0, dureeSecondes: 8 },
  { id: 1, source: 'IMPORTED', nomFichier: 'original.csv', dateCreation: '2026-11-01T00:00:00Z', nbMesures: 2, dureeSecondes: 5 },
]
const reply = (data, status = 200) => new Response(JSON.stringify(data), { status })
const row = (elapsedSeconds, bpm = 78) => ({ elapsedSeconds, bpm, qualite: 'VALIDATED', indexMesure: elapsedSeconds, csvLineNumber: 4 })
afterEach(cleanup)

function mount(history, profile = user) {
  const fetchImpl = vi.fn((path, options) => {
    if (path === '/api/auth/me') return reply(profile)
    if (path.startsWith('/api/seances?')) return reply({ content: sessions, page: 0, size: 20, hasNext: false })
    if (path.startsWith('/api/executions?')) return reply({ content: [
      { id: 6, seanceId: 2, source: 'SIMULATED', etat: 'STOPPED', positionCourante: 1,
        nomFichier: null, dateCreationSeance: '2026-11-01T00:00:00Z' },
    ], page: 0, size: 20, hasNext: false })
    return history(new URL(path, 'http://test.local'), options)
  })
  render(<MemoryRouter initialEntries={['/historique']}><AuthProvider client={createApiClient({ fetchImpl })}>
    <App />
  </AuthProvider></MemoryRouter>)
  return fetchImpl
}

function result(query, values, extras = {}) {
  return { seanceId: 1, executionId: null, source: 'IMPORTED', nomFichier: 'original.csv',
    dureeSecondes: 5, debut: Number(query.get('debut')), fin: Number(query.get('fin') || 5),
    disponibles: values.length, manquantes: null, courbe: values, content: values,
    page: Number(query.get('page')), size: 20, hasNext: false, ...extras }
}

test('applique une période inclusive et affiche les mesures et leur qualité sans écriture', async () => {
  const fetch = mount(url => {
    const q = url.searchParams
    return reply(result(q, q.has('fin') ? [row(2, 82.5)] : [row(2), row(5)]))
  })
  await screen.findByRole('option', { name: /original.csv/ })
  fireEvent.change(screen.getByLabelText('Séance'), { target: { value: '1' } })
  const table = await screen.findByRole('table', { name: 'Mesures de la période' })
  expect(within(table).getAllByRole('row')).toHaveLength(3)
  expect(screen.getByText('Indéterminables')).toBeTruthy()
  fireEvent.change(screen.getByLabelText('Début (s)'), { target: { value: '1,5' } })
  fireEvent.change(screen.getByLabelText('Fin (s)'), { target: { value: '2' } })
  fireEvent.click(screen.getByRole('button', { name: 'Appliquer' }))
  expect(await screen.findByText('82,5')).toBeTruthy()
  expect(screen.getByText('Période appliquée · 1,5 s à 2 s')).toBeTruthy()
  expect(screen.getByText('Validée (technique)')).toBeTruthy()
  expect(screen.queryByText('78', { exact: true })).toBeNull()
  fireEvent.change(screen.getByLabelText('Début (s)'), { target: { value: '3' } })
  fireEvent.click(screen.getByRole('button', { name: 'Appliquer' }))
  expect((await screen.findByRole('alert')).textContent).toMatch(/période valide/)
  expect(fetch.mock.calls.filter(([path]) => path.includes('/historique?'))).toHaveLength(2)
  expect(fetch.mock.calls.every(([, options]) => options.method === 'GET')).toBe(true)
})

test('demande une exécution précise pour une séance simulée et gère une période vide', async () => {
  const fetch = mount(url => reply(result(url.searchParams, [], {
    seanceId: 2, executionId: 6, source: 'SIMULATED', nomFichier: null, dureeSecondes: 8, fin: 8, manquantes: 0,
  })))
  await screen.findByRole('option', { name: /Simulée/ })
  fireEvent.change(screen.getByLabelText('Séance'), { target: { value: '2' } })
  await screen.findByRole('option', { name: /Arrêtée/ })
  expect(fetch.mock.calls.some(([path]) => path.includes('/historique?'))).toBe(false)
  fireEvent.change(screen.getByLabelText('Exécution simulée'), { target: { value: '6' } })
  expect(await screen.findByText('Données artificielles')).toBeTruthy()
  expect(screen.getByText('Aucune mesure enregistrée dans cette période.')).toBeTruthy()
  expect(fetch.mock.calls.some(([path]) => path.includes('/historique?') && path.includes('executionId=6'))).toBe(true)
})

test('refuse la page à un rôle sans permission', async () => {
  const fetch = mount(() => reply({}, 403), { ...user, roles: ['RESPONSABLE_DONNEES'] })
  expect(await screen.findByRole('heading', { name: 'Accès refusé' })).toBeTruthy()
  expect(fetch.mock.calls.some(([path]) => path.startsWith('/api/seances'))).toBe(false)
})
