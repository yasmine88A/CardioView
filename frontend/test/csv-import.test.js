import test from 'node:test'
import assert from 'node:assert/strict'
import { File } from 'node:buffer'
import { createHash } from 'node:crypto'
import { createApiClient, ApiError } from '../src/lib/httpClient.js'
import { submitCsvImport, importErrorMessage } from '../src/lib/csvImport.js'
import { parseCsvText } from '../src/lib/csvPreview.js'

// Fichiers et reponses construits pour les tests, sans compte ni donnees prives.
const text = 'Time [s],HR\r\n0,94\r\n1,95\r\n'
const file = new File([text], 'construit.csv', { type: 'text/csv' })
const csv = { ...parseCsvText(text), name: file.name, size: file.size, sha256: createHash('sha256').update(text).digest('hex') }
const receipt = (status = 'IMPORTED') => ({ status, seanceId: 8, createurId: 3, fileName: file.name, sha256: csv.sha256,
  rowsInserted: status === 'ALREADY_IMPORTED' ? 0 : 2,
  validation: { canProceed: true, allRowsRead: true, rowsRead: 2, rowsAccepted: 2, rowsRejected: 0, columns: csv.headers, blockingErrors: [], rejectedRows: [], warnings: [] } })
const response = (status, body) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } })
function transport(status, body) {
  const calls = []
  const client = createApiClient({ fetchImpl: async (url, options) => {
    calls.push({ url, options })
    return url.endsWith('/csrf') ? response(200, { headerName: 'X-CSRF-TOKEN', token: 'jeton-construit' }) : response(status, body)
  } })
  return { calls, client }
}
for (const [http, state] of [[201, 'IMPORTED'], [200, 'ALREADY_IMPORTED']]) {
  test(`import HTTP ${http} : octets originaux, multipart, session et CSRF sans rejeu`, async () => {
    const { client, calls } = transport(http, receipt(state))
    const result = await submitCsvImport(file, csv, client.request)
    assert.equal(result.receipt.status, state); assert.equal(result.origin, 'server'); assert.equal(result.linked, true)
    assert.deepEqual(calls.map(c => c.url), ['/api/auth/csrf', '/api/seances/import'])
    const { options } = calls[1]
    assert.equal(options.credentials, 'include'); assert.equal(options.headers['X-CSRF-TOKEN'], 'jeton-construit')
    assert.equal(options.headers['Content-Type'], undefined)
    assert.deepEqual([...options.body.keys()], ['file']) // Ni createurId ni colonnes inventees.
    const uploaded = options.body.get('file')
    assert.equal(uploaded.name, file.name); assert.equal(await uploaded.text(), text)
  })
}
test('422 : bilan bloquant conserve sans empreinte ni seance inventee', async () => {
  const rejected = { ...receipt(), status: 'REJECTED', seanceId: null, sha256: null, rowsInserted: 0,
    validation: { ...receipt().validation, canProceed: false, blockingErrors: [{ code: 'MALFORMED_CSV', line: 3, column: null, message: 'CSV construit invalide', relatedLine: null }] } }
  const { client, calls } = transport(422, rejected)
  const result = await submitCsvImport(file, csv, client.request)
  assert.deepEqual(result.report, rejected.validation); assert.equal(result.linked, false); assert.equal(result.receipt.seanceId, null)
  assert.equal(calls.length, 2)
})
test('le corps des erreurs reste prive sauf pour le bilan 422 de la route import', async () => {
  for (const [path, code] of [['/auth/login', 401], ['/seances/import', 403]]) {
    const { client } = transport(code, { code: 'REFUSED', detail: 'ne pas conserver' })
    await assert.rejects(client.request(path, { method: 'POST' }), error => error.payload === null)
  }
})
for (const [http, state] of [[201, 'REJECTED'], [422, 'IMPORTED']]) {
  test(`statut metier incompatible avec HTTP ${http} refuse`, async () => {
    const { client } = transport(http, receipt(state))
    await assert.rejects(submitCsvImport(file, csv, client.request), /inattendue/)
  })
}
test('recu d’un autre fichier ou compteurs incoherents jamais affiche comme succes', async () => {
  for (const altered of [{ ...receipt(), sha256: '0'.repeat(64) }, { ...receipt(), rowsInserted: 1 }]) {
    await assert.rejects(submitCsvImport(file, csv, async () => altered), /incohérent/)
  }
})
test('une reponse sans recu et un fichier change sont refuses', async () => {
  await assert.rejects(submitCsvImport(file, csv, async () => ({ validation: {} })), /inattendue/)
  await assert.rejects(submitCsvImport(new File(['autre'], 'autre.csv'), csv, async () => receipt()), /changé/)
})
test('401 conserve le signal global d’expiration et ne relance pas le POST', async () => {
  const { client, calls } = transport(401, { code: 'AUTHENTICATION_REQUIRED' })
  let expired = 0; client.onUnauthorized(() => expired++)
  await assert.rejects(submitCsvImport(file, csv, client.request), error => error.status === 401)
  assert.equal(expired, 1); assert.equal(calls.filter(c => c.url.endsWith('/import')).length, 1)
})
test('refus CSRF avant import : aucun fichier envoye', async () => {
  let calls = 0
  const client = createApiClient({ fetchImpl: async () => { calls++; return response(403, { code: 'ACCESS_DENIED' }) } })
  await assert.rejects(submitCsvImport(file, csv, client.request), error => error.status === 403)
  assert.equal(calls, 1)
})
test('panne reseau : resultat incertain signale et aucun rejeu automatique', async () => {
  let calls = 0
  const client = createApiClient({ fetchImpl: async url => {
    calls++
    if (url.endsWith('/csrf')) return response(200, { headerName: 'X-CSRF-TOKEN', token: 'construit' })
    throw new TypeError('transport construit')
  } })
  await assert.rejects(submitCsvImport(file, csv, client.request), error => /peut avoir été enregistré/.test(importErrorMessage(error)))
  assert.equal(calls, 2)
})
test('messages explicites : session, refus, taille, parametres, panne et timeout', () => {
  for (const [status, expected] of [[401, /session/], [403, /CSRF/], [413, /10 Mio/], [400, /paramètres/], [500, /pas confirmé/], [0, /pas confirmé/]]) {
    assert.match(importErrorMessage(new ApiError(status, 'CONSTRUIT')), expected)
  }
})
