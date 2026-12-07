import React from 'react'
import { afterEach, beforeEach, expect, test, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen, waitFor, configure } from '@testing-library/react'
import { MemoryRouter } from 'react-router-dom'
import { webcrypto, createHash } from 'node:crypto'
import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import App from '../src/App.jsx'
import { AuthProvider } from '../src/auth/AuthProvider.jsx'
import { createApiClient } from '../src/lib/httpClient.js'

// Attendre les etats asynchrones sans imposer un delai d'une seconde au poste.
configure({ asyncUtilTimeout: 5000 })
beforeEach(() => vi.stubGlobal('crypto', webcrypto))

afterEach(() => { cleanup(); vi.unstubAllGlobals() })
const text = 'Time [s],HR\n0,94\n1,95\n'
const sha = createHash('sha256').update(text).digest('hex')
const receipt = (status = 'IMPORTED') => ({ status, seanceId: 8, createurId: 3, fileName: 'construit.csv', sha256: sha,
  rowsInserted: status === 'ALREADY_IMPORTED' ? 0 : 2,
  validation: { canProceed: true, allRowsRead: true, rowsRead: 2, rowsAccepted: 2, rowsRejected: 0,
    columns: ['Time [s]', 'HR'], blockingErrors: [], rejectedRows: [], warnings: [] } })
const response = (status, body) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
function file(name = 'construit.csv', value = text) {
  const f = new File([value], name, { type: name.endsWith('.json') ? 'application/json' : 'text/csv' })
  f.arrayBuffer = async () => new TextEncoder().encode(value).buffer
  return f
}
function deferred() { let resolve; const promise = new Promise(r => { resolve = r }); return { promise, resolve } }
function show({ role = 'RESPONSABLE_DONNEES', upload = async () => response(201, receipt()) } = {}) {
  const requests = []
  const client = createApiClient({ fetchImpl: async (url, options) => {
    requests.push({ url, options })
    if (url.endsWith('/auth/me')) return response(200, { id: 3, login: 'acteur', nom: 'Compte construit', roles: [role] })
    if (url.endsWith('/auth/csrf')) return response(200, { headerName: 'X-CSRF-TOKEN', token: 'construit' })
    if (url.endsWith('/actuator/health')) return response(200, { status: 'UP' })
    if (url.endsWith('/seances/import')) return upload(options)
    throw new Error('Route inattendue')
  } })
  const view = render(<React.StrictMode><MemoryRouter initialEntries={['/importation']}><AuthProvider client={client}><App /></AuthProvider></MemoryRouter></React.StrictMode>)
  return { ...view, requests }
}
async function select(f = file()) {
  const input = await screen.findByLabelText('Fichier CSV')
  const button = await screen.findByRole('button', { name: 'Vérifier et importer' })
  await act(async () => fireEvent.change(input, { target: { files: [f] } }))
  // Le noeud est stable : ne pas recalculer toute l'accessibilite a chaque polling.
  await waitFor(() => expect(button.disabled).toBe(false))
  return f
}
const submit = () => fireEvent.click(screen.getByRole('button', { name: 'Vérifier et importer' }))
for (const role of ['RESPONSABLE_DONNEES', 'OPERATEUR_SUIVI']) {
  test(`import actif pour ${role} : fichier original, CSRF et bilan reçu affiché`, async () => {
    const { requests } = show({ role })
    const original = await select(); submit()
    expect(await screen.findByRole('heading', { name: 'Import enregistré par le serveur' })).toBeTruthy()
    const uploads = requests.filter(r => r.url.endsWith('/import'))
    expect(uploads).toHaveLength(1)
    expect(uploads[0].options.body.get('file')).toBe(original)
    expect(uploads[0].options.credentials).toBe('include')
    expect(uploads[0].options.headers['X-CSRF-TOKEN']).toBe('construit')
    expect(uploads[0].options.headers['Content-Type']).toBeUndefined()
    expect(screen.getByText('lignes lues')).toBeTruthy()
    expect(screen.getByText('lignes valides')).toBeTruthy()
    expect(screen.getByText('Réponse serveur')).toBeTruthy()
  })
}
test('reimport 200 affiche zero nouvelle mesure', async () => {
  show({ upload: async () => response(200, receipt('ALREADY_IMPORTED')) }); await select(); submit()
  expect(await screen.findByRole('heading', { name: /Fichier déjà importé/ })).toBeTruthy()
  expect(screen.getByText(/réimport sans nouvelle mesure/)).toBeTruthy()
})
test('422 affiche le bilan bloquant, ses candidates et motifs sans succes invente', async () => {
  const issue = { code: 'BACKWARDS_TIME', line: 3, column: 'Time [s]', message: 'Retour temporel construit', relatedLine: 2 }
  const rejected = { ...receipt(), status: 'REJECTED', seanceId: null, sha256: null, rowsInserted: 0,
    validation: { ...receipt().validation, canProceed: false, rowsAccepted: 1, rowsRejected: 1, blockingErrors: [issue], rejectedRows: [{ line: 3, reasons: [issue] }] } }
  show({ upload: async () => response(422, rejected) }); await select(); submit()
  expect(await screen.findByRole('heading', { name: 'Import refusé par le serveur' })).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'Motifs de rejet' })).toBeTruthy()
  expect(screen.getAllByText(/Retour temporel construit/).length).toBe(2)
  expect(screen.queryByText(/Séance indiquée/)).toBeNull()
  expect(screen.queryByText(/empreinte SHA-256 concorde/)).toBeNull()
})
for (const [status, message] of [[403, /CSRF/], [400, /paramètres/], [413, /10 Mio/], [500, /peut avoir été enregistré/]]) {
  test(`erreur ${status} explicite, sans rejeu`, async () => {
    const { requests } = show({ upload: async () => response(status, { code: 'CONSTRUIT' }) }); await select(); submit()
    expect((await screen.findByRole('alert')).textContent).toMatch(message)
    expect(requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1)
    await waitFor(() => expect(screen.getByRole('button', { name: 'Vérifier et importer' }).disabled).toBe(false))
  })
}
test('erreur reseau annonce un resultat non confirme et ne relance pas le fichier', async () => {
  const { requests } = show({ upload: async () => { throw new TypeError('test reseau') } }); await select(); submit()
  expect((await screen.findByRole('alert')).textContent).toMatch(/peut avoir été enregistré/)
  expect(requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1)
})
test('401 ferme la session React et affiche la reconnexion', async () => {
  show({ upload: async () => response(401, { code: 'AUTHENTICATION_REQUIRED' }) }); await select(); submit()
  expect(await screen.findByRole('heading', { name: 'Connexion', exact: true })).toBeTruthy()
  expect((await screen.findByRole('alert')).textContent).toMatch(/session a expiré/)
  expect(screen.queryByText('Importer des mesures')).toBeNull()
})
test('double clic et changement de fichier pendant envoi ne provoquent aucun second POST', async () => {
  const pending = deferred()
  const { requests } = show({ upload: () => pending.promise }); await select(); submit()
  fireEvent.submit(screen.getByRole('form', { name: 'Fichier et colonnes' }))
  await waitFor(() => expect(requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1))
  expect(screen.getByLabelText('Fichier CSV').disabled).toBe(true)
  expect(screen.getByLabelText('Colonne du temps').disabled).toBe(true)
  fireEvent.change(screen.getByLabelText('Fichier CSV'), { target: { files: [file('autre.csv')] } })
  await act(async () => pending.resolve(response(201, receipt())))
  expect(await screen.findByRole('heading', { name: 'Import enregistré par le serveur' })).toBeTruthy()
  expect(requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1)
})
test('reponse apres fermeture de la page ignoree et signal annule', async () => {
  const pending = deferred()
  const view = show({ upload: () => pending.promise }); await select(); submit()
  await waitFor(() => expect(view.requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1))
  const signal = view.requests.find(r => r.url.endsWith('/import')).options.signal
  view.unmount(); show()
  expect(signal.aborted).toBe(true)
  await act(async () => pending.resolve(response(201, receipt())))
  await screen.findByLabelText('Fichier CSV')
  expect(screen.queryByRole('heading', { name: 'Import enregistré par le serveur' })).toBeNull()
})
test('association alternative limitee a l’apercu et soumission bloquee', async () => {
  show()
  const input = await screen.findByLabelText('Fichier CSV')
  const timeColumn = screen.getByLabelText('Colonne du temps')
  await act(async () => fireEvent.change(input, { target: { files: [file('autre.csv', 'seconds,heart\n0,94\n')] } }))
  await waitFor(() => expect(timeColumn.disabled).toBe(false))
  fireEvent.change(timeColumn, { target: { value: 'seconds' } })
  fireEvent.change(screen.getByLabelText('Colonne cardiaque HR'), { target: { value: 'heart' } })
  expect(screen.getByRole('button', { name: 'Vérifier et importer' }).disabled).toBe(true)
  expect(screen.getByText(/Cette association sert à l’aperçu/)).toBeTruthy()
})
test('bilan JSON historique distingue du resultat serveur sans provoquer de POST', async () => {
  const { requests } = show(); await select(); submit()
  await screen.findByRole('heading', { name: 'Import enregistré par le serveur' })
  fireEvent.change(screen.getByLabelText('Bilan JSON du backend'), { target: { files: [file('ancien.json', JSON.stringify(receipt()))] } })
  expect(await screen.findByText('Bilan JSON historique')).toBeTruthy()
  expect(screen.getByRole('heading', { name: 'Import enregistré · rapport existant' })).toBeTruthy()
  expect(requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1)
})
test('ancienne lecture de bilan JSON ignoree apres un nouvel envoi serveur', async () => {
  show(); await select()
  const pending = deferred(); const old = file('ancien.json', JSON.stringify(receipt()))
  old.arrayBuffer = () => pending.promise
  fireEvent.change(screen.getByLabelText('Bilan JSON du backend'), { target: { files: [old] } }); submit()
  await screen.findByRole('heading', { name: 'Import enregistré par le serveur' })
  await act(async () => pending.resolve(new TextEncoder().encode(JSON.stringify(receipt())).buffer))
  expect(screen.getByRole('heading', { name: 'Import enregistré par le serveur' })).toBeTruthy()
  expect(screen.queryByText('Bilan JSON historique')).toBeNull()
})
test('ancienne lecture CSV ne remplace pas la selection courante', async () => {
  const { requests } = show(); const pending = deferred(); const old = file('ancien.csv')
  old.arrayBuffer = () => pending.promise
  fireEvent.change(await screen.findByLabelText('Fichier CSV'), { target: { files: [old] } })
  const current = await select()
  await act(async () => pending.resolve(new TextEncoder().encode(text).buffer)); submit()
  await screen.findByRole('heading', { name: 'Import enregistré par le serveur' })
  expect(requests.find(r => r.url.endsWith('/import')).options.body.get('file')).toBe(current)
})
test('reponse serveur incoherente signalee sans faux succes', async () => {
  show({ upload: async () => response(201, { ...receipt(), sha256: '0'.repeat(64) }) }); await select(); submit()
  expect((await screen.findByRole('alert')).textContent).toMatch(/pas confirmé/)
  expect(screen.queryByRole('heading', { name: 'Import enregistré par le serveur' })).toBeNull()
})


const mixedText = readFileSync(resolve('..', 'tests/fixtures/csv/c3-06-mixed.csv'), 'utf8')
const mixedValidation = JSON.parse(readFileSync(resolve('..', 'docs/validation/c3-06-mixed.json'), 'utf8'))
for (const role of ['RESPONSABLE_DONNEES', 'OPERATEUR_SUIVI']) {
  test(`FileList native videe pendant la lecture : fichier conserve et POST effectue pour ${role}`, async () => {
    const mixedReceipt = { ...receipt(), fileName: 'c3-06-mixed.csv', rowsInserted: 4,
      sha256: createHash('sha256').update(mixedText).digest('hex'), validation: mixedValidation }
    const { requests } = show({ role, upload: async () => response(201, mixedReceipt) })
    const reading = deferred()
    const original = file('c3-06-mixed.csv', mixedText)
    original.arrayBuffer = () => reading.promise
    const button = await screen.findByRole('button', { name: 'Vérifier et importer' })
    const liveFiles = { 0: original, length: 1 }
    fireEvent.change(await screen.findByLabelText('Fichier CSV'), { target: { files: liveFiles } })
    // Reproduit le FileList vivant du navigateur apres input.value = ''.
    delete liveFiles[0]
    liveFiles.length = 0
    await act(async () => reading.resolve(new TextEncoder().encode(mixedText).buffer))
    await waitFor(() => expect(button.disabled).toBe(false))
    submit()
    await waitFor(() => expect(requests.filter(r => r.url.endsWith('/import'))).toHaveLength(1))
    expect(requests.find(r => r.url.endsWith('/import')).options.body.get('file')).toBe(original)
    expect(await screen.findByRole('heading', { name: 'Import enregistré par le serveur' })).toBeTruthy()
    const counters = document.querySelector('.report-stats').textContent
    expect(counters).toContain('7lignes lues')
    expect(counters).toContain('4lignes valides')
    expect(counters).toContain('3lignes rejetées')
    expect(screen.getByRole('heading', { name: 'Motifs de rejet' })).toBeTruthy()
    expect(screen.getByText(/La valeur est absente/)).toBeTruthy()
    expect(screen.getByText(/La valeur n'est pas un nombre/)).toBeTruthy()
    expect(screen.getByText(/Cet instant est déjà présent/)).toBeTruthy()
  })
}
