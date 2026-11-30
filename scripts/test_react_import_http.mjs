// Verification reelle du connecteur React a travers Vite, sur l'instance isolee uniquement.
import assert from 'node:assert/strict'
import { readFileSync, writeFileSync, mkdirSync } from 'node:fs'
import { resolve, dirname, sep } from 'node:path'
import { File } from 'node:buffer'
import { webcrypto } from 'node:crypto'
import { createApiClient } from '../frontend/src/lib/httpClient.js'
import { readCsvFile } from '../frontend/src/lib/csvPreview.js'
import { submitCsvImport } from '../frontend/src/lib/csvImport.js'

async function main() {
  const input = JSON.parse(readFileSync(0, 'utf8').replace(/^\uFEFF/, ''))
  if (!['http://localhost:5174', 'http://127.0.0.1:5174'].includes(input.baseUrl)) throw new Error('Instance isolee requise.')
  const output = resolve(process.argv[2] || 'tmp/c3-08b/react-http-checks.json')
  if (!output.startsWith(resolve('tmp/c3-08b') + sep)) throw new Error('Preuve hors dossier local ignore.')
  const checks = [], http = [], actors = []
  const observed = (name, passed) => { checks.push({ name, passed }); assert.ok(passed, name) }
  function clientForTest() {
    let cookie = ''
    const transport = async (path, options = {}) => {
      const headers = { ...options.headers, ...(cookie ? { Cookie: cookie } : {}) }
      const response = await fetch(input.baseUrl + path, { ...options, headers, signal: options.signal || AbortSignal.timeout(10000) })
      for (const value of response.headers.getSetCookie()) {
        const match = /^JSESSIONID=([^;]*)/.exec(value)
        if (match) cookie = match[1] ? `JSESSIONID=${match[1]}` : ''
      }
      const event = { method: options.method || 'GET', path, actualStatus: response.status }
      if (path === '/api/seances/import') {
        event.sessionCookiePresent = Boolean(cookie)
        event.csrfHeaderPresent = Boolean(options.headers?.['X-CSRF-TOKEN'])
        if ([200, 201, 422].includes(response.status)) {
          const body = await response.clone().json()
          event.receipt = { status: body.status, seanceId: body.seanceId, rowsInserted: body.rowsInserted, validation: body.validation }
        }
      }
      http.push(event)
      return response
    }
    return { api: createApiClient({ fetchImpl: transport }), transport }
  }
  for (const account of input.accounts) {
    const { api, transport } = clientForTest()
    await assert.rejects(api.request('/auth/me'), error => error.status === 401)
    observed(`${account.role}: anonymous profile refused`, true)
    const profile = await api.request('/auth/login', { method: 'POST', authEvent: false,
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: new URLSearchParams({ login: account.login, password: account.password }).toString() })
    // Garde decisive avant tout import : les comptes copies ont des ID reserves >= 10000.
    if (profile.id !== account.expectedId || profile.id < 10000) throw new Error('Backend isole non confirme. Aucun import autorise.')
    observed(`${account.role}: authenticated isolated account`, profile.roles.length === 1 && profile.roles[0] === account.role)
    account.password = null
    const file = new File([readFileSync('tests/fixtures/csv/c3-06-mixed.csv')], 'c3-06-mixed.csv', { type: 'text/csv' })
    const csv = await readCsvFile(file, webcrypto)
    const noCsrf = new FormData(); noCsrf.append('file', file)
    const denied = await transport('/api/seances/import', { method: 'POST', body: noCsrf })
    observed(`${account.role}: import without CSRF refused`, denied.status === 403)
    const first = await submitCsvImport(file, csv, api.request)
    observed(`${account.role}: import persisted with detailed report`, ['IMPORTED', 'ALREADY_IMPORTED'].includes(first.receipt.status)
      && first.receipt.rowsInserted === (first.receipt.status === 'IMPORTED' ? 4 : 0) && first.report.rowsRead === 7 && first.report.rowsAccepted === 4 && first.report.rowsRejected === 3
      && first.report.rejectedRows.length === 3 && first.linked)
    assert.deepEqual(first.report.rejectedRows.map(row => row.reasons[0].code), ['MISSING_VALUE', 'NON_NUMERIC_VALUE', 'DUPLICATE_TIME'])
    const repeated = await submitCsvImport(file, csv, api.request)
    observed(`${account.role}: retry without new measurements`, repeated.receipt.status === 'ALREADY_IMPORTED'
      && repeated.receipt.seanceId === first.receipt.seanceId && repeated.receipt.rowsInserted === 0)
    const blockedFile = new File(['Time [s],HR\n2,94\n1,95\n'], 'bloque.csv', { type: 'text/csv' })
    const blockedCsv = await readCsvFile(blockedFile, webcrypto)
    const blocked = await submitCsvImport(blockedFile, blockedCsv, api.request)
    observed(`${account.role}: blocked CSV with no partial session`, blocked.receipt.status === 'REJECTED'
      && blocked.receipt.seanceId === null && blocked.receipt.rowsInserted === 0 && !blocked.report.canProceed)
    const stored = await api.request(`/seances/${first.receipt.seanceId}/bilan-import`)
    assert.deepEqual(stored.validation, first.report)
    observed(`${account.role}: stored report matches response`, true)
    actors.push({ api, role: account.role, seanceId: first.receipt.seanceId })
  }
  for (const actor of actors) {
    const other = actors.find(a => a !== actor)
    await assert.rejects(actor.api.request(`/seances/${other.seanceId}/bilan-import`), error => error.status === 403)
    observed(`${actor.role}: foreign session refused`, true)
    await actor.api.request('/auth/logout', { method: 'POST' })
    await assert.rejects(actor.api.request('/auth/me'), error => error.status === 401)
    observed(`${actor.role}: logout closes session`, true)
  }
  mkdirSync(dirname(output), { recursive: true })
  writeFileSync(output, JSON.stringify({ task: 'C3-08B', transport: 'production frontend connector -> real Vite proxy -> Spring Boot -> isolated PostgreSQL',
    baseUrl: input.baseUrl, database: 'cardioview_test_c3_07', checks, http,
    importedTestSessionIds: actors.map(a => a.seanceId), allChecksPassed: checks.every(c => c.passed) }, null, 2) + '\n')
  console.log(`Verification HTTP reelle : ${checks.length} controles reussis pour les deux roles. Aucun secret affiche.`)
}
main().catch(() => { console.error('Verification HTTP reelle interrompue ; aucun secret affiche. Consulter les services et la configuration de test.'); process.exitCode = 1 })
