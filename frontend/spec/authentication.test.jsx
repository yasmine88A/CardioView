import React from 'react'
import { afterEach, expect, test, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import App from '../src/App.jsx'
import { AuthProvider } from '../src/auth/AuthProvider.jsx'
import { ApiError } from '../src/lib/httpClient.js'

afterEach(cleanup)
const responsible = { id: 3, login: 'acteur', nom: 'Responsable de test', roles: ['RESPONSABLE_DONNEES'] }
const operator = { ...responsible, id: 4, nom: 'Opérateur de test', roles: ['OPERATEUR_SUIVI'] }
function server({ user = null, loginError = null, logoutError = null } = {}) {
  const listeners = new Set()
  let current = user
  return {
    request: vi.fn(async path => {
      if (path === '/auth/login') { if (loginError) throw loginError; return (current = responsible) }
      if (path === '/auth/logout') { if (logoutError) throw logoutError; current = null; return null }
      if (path === '/auth/me') { if (!current) throw new ApiError(401, 'AUTHENTICATION_REQUIRED'); return current }
      return { status: 'UP' }
    }),
    onUnauthorized(callback) { listeners.add(callback); return () => listeners.delete(callback) },
    expire() { current = null; listeners.forEach(callback => callback()) },
    closeElsewhere() { current = null },
  }
}
function show(client, path = '/connexion') {
  return render(<MemoryRouter initialEntries={[path]}><AuthProvider client={client}><App /></AuthProvider></MemoryRouter>)
}
async function fillAndSubmit() {
  await waitFor(() => expect(screen.getByLabelText('Identifiant').disabled).toBe(false))
  fireEvent.change(screen.getByLabelText('Identifiant'), { target: { value: 'acteur' } })
  fireEvent.change(screen.getByLabelText('Mot de passe'), { target: { value: 'Secret-test-construit!' } })
  fireEvent.click(screen.getByRole('button', { name: 'Se connecter', exact: true }))
}
test('la connexion expose des labels et masque le mot de passe', async () => {
  show(server())
  expect(await screen.findByRole('heading', { name: 'Connexion', exact: true })).toBeTruthy()
  expect(screen.getByLabelText('Mot de passe').type).toBe('password')
  expect(screen.getByLabelText('Mot de passe').autocomplete).toBe('current-password')
  expect(screen.queryByText('Importer des mesures')).toBeNull()
})
test('accès direct à l’import sans session redirigé vers connexion', async () => {
  show(server(), '/importation')
  expect(await screen.findByRole('heading', { name: 'Connexion', exact: true })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Importer des mesures' })).toBeNull()
})
test.each([responsible, operator])('chaque rôle ouvre l’import et affiche son rôle : $roles', async user => {
  show(server({ user }), '/importation')
  expect(await screen.findByRole('heading', { name: 'Importer des mesures' })).toBeTruthy()
  expect(screen.getByText(user.nom)).toBeTruthy()
  expect(screen.getByText(user.id === 3 ? 'Responsable des données' : 'Opérateur de suivi')).toBeTruthy()
})
test('la session existante est restaurée et le formulaire n’est pas réaffiché', async () => {
  show(server({ user: responsible }))
  expect(await screen.findByRole('heading', { name: 'Importer des mesures' })).toBeTruthy()
  expect(screen.queryByLabelText('Mot de passe')).toBeNull()
})
test('connexion correcte mène à l’import sans garder un champ mot de passe', async () => {
  const client = server(); show(client)
  await fillAndSubmit()
  expect(await screen.findByRole('heading', { name: 'Importer des mesures' })).toBeTruthy()
  expect(screen.queryByLabelText('Mot de passe')).toBeNull()
  expect(client.request.mock.calls.some(([path, options]) => path === '/auth/login' && new URLSearchParams(options.body).get('login') === 'acteur')).toBe(true)
})
test.each([[401, /Identifiant ou mot de passe incorrect/], [403, /vérification de sécurité/], [0, /Impossible de joindre le serveur/]])('erreur de connexion %i affichée et mot de passe effacé', async (status, message) => {
  show(server({ loginError: new ApiError(status, status ? 'REFUSED' : 'NETWORK_ERROR') }))
  await fillAndSubmit()
  expect((await screen.findByRole('alert')).textContent).toMatch(message)
  // Le message du store peut etre rendu avant le setState qui efface le champ.
  await waitFor(() => expect(screen.getByLabelText('Mot de passe').value).toBe(''))
})
test('déconnexion confirmée revient au formulaire et retire le profil', async () => {
  show(server({ user: responsible }), '/importation')
  await screen.findByRole('heading', { name: 'Importer des mesures' })
  fireEvent.click(screen.getByRole('button', { name: 'Se déconnecter' }))
  await screen.findByRole('heading', { name: 'Connexion', exact: true })
  expect(screen.getByText('Vous êtes déconnecté(e).')).toBeTruthy()
  expect(screen.queryByText(responsible.nom)).toBeNull()
})
test('session invalidée retire immédiatement la page privée et explique le refus', async () => {
  const client = server({ user: responsible }); show(client, '/importation')
  await screen.findByRole('heading', { name: 'Importer des mesures' })
  act(() => client.expire())
  await screen.findByRole('heading', { name: 'Connexion', exact: true })
  expect(screen.getByRole('alert').textContent).toMatch(/session a expiré ou a été fermée/)
  expect(screen.queryByRole('heading', { name: 'Importer des mesures' })).toBeNull()
})
test('un responsable est refusé sur l’URL de suivi sans développer cette fonction', async () => {
  show(server({ user: responsible }), '/suivi')
  expect(await screen.findByRole('heading', { name: 'Accès refusé' })).toBeTruthy()
  expect(screen.getByRole('alert').textContent).toMatch(/Votre rôle/)
})
test('une page restaurée du cache navigateur revérifie la session serveur', async () => {
  const client = server({ user: responsible }); show(client, '/importation')
  await screen.findByRole('heading', { name: 'Importer des mesures' })
  client.closeElsewhere()
  const event = new Event('pageshow')
  Object.defineProperty(event, 'persisted', { value: true })
  act(() => window.dispatchEvent(event))
  expect(await screen.findByRole('heading', { name: 'Connexion', exact: true })).toBeTruthy()
  expect(screen.getByRole('alert').textContent).toMatch(/session a expiré ou a été fermée/)
})
test('l’échec de vérification bloque la page privée et propose un nouvel essai', async () => {
  const client = server(); client.request.mockRejectedValue(new ApiError(0, 'NETWORK_ERROR'))
  show(client, '/importation')
  expect(await screen.findByRole('heading', { name: 'Connexion au serveur interrompue' })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Importer des mesures' })).toBeNull()
  expect(screen.getByRole('button', { name: 'Réessayer', exact: true })).toBeTruthy()
})
test('déconnexion non confirmée masque l’espace et permet de réessayer', async () => {
  show(server({ user: responsible, logoutError: new ApiError(0, 'NETWORK_ERROR') }), '/importation')
  await screen.findByRole('heading', { name: 'Importer des mesures' })
  fireEvent.click(screen.getByRole('button', { name: 'Se déconnecter' }))
  expect(await screen.findByRole('heading', { name: 'Déconnexion non confirmée' })).toBeTruthy()
  expect(screen.queryByRole('heading', { name: 'Importer des mesures' })).toBeNull()
})
