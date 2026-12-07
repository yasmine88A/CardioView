import assert from 'node:assert/strict'
import { readFileSync, writeFileSync } from 'node:fs'
import { File } from 'node:buffer'
import { createApiClient } from '../frontend/src/lib/httpClient.js'
import { listSeances, prepareImported, prepareSimulation, simulationPayload } from '../frontend/src/lib/seanceApi.js'

const demo = 'http://127.0.0.1:5175'
const direct = 'http://127.0.0.1:8085'
const checks = []
const http = []
const simulation = simulationPayload({
  dureeSecondes: '120', intervalleSecondes: '2', scenario: 'STABLE', bpmInitial: '75,125', graine: '9223372036854775807',
})
const fixture = readFileSync('tests/fixtures/csv/c3-06-mixed.csv')
const passed = name => checks.push({ name, passed: true })
const expectStatus = status => error => error.status === status

function clientForDemo() {
  let cookie = ''
  const transport = async (path, options = {}) => {
    const headers = { ...options.headers, ...(cookie ? { Cookie: cookie } : {}) }
    const response = await fetch(demo + path, { ...options, headers, signal: options.signal || AbortSignal.timeout(10000) })
    for (const header of response.headers.getSetCookie()) {
      const match = /^JSESSIONID=([^;]*)/.exec(header)
      if (match) cookie = match[1] ? 'JSESSIONID=' + match[1] : ''
    }
    http.push({ method: options.method || 'GET', path, status: response.status })
    return response
  }
  async function checkBackend(profile) {
    const reply = await fetch(direct + '/auth/me', { headers: { Cookie: cookie }, signal: AbortSignal.timeout(5000) })
    assert.equal(reply.status, 200)
    assert.equal((await reply.json()).id, profile.id)
  }
  return { api: createApiClient({ fetchImpl: transport }), transport, checkBackend }
}

async function login(account, expectedRole) {
  const handle = clientForDemo()
  const profile = await handle.api.request('/auth/login', {
    method: 'POST', headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
    body: new URLSearchParams({ login: account.login, password: account.password }).toString(),
  })
  assert.deepEqual(profile.roles, [expectedRole])
  await handle.checkBackend(profile)
  passed(expectedRole + ': session Vite et backend isole concordants')
  return handle
}

async function seedImport(api) {
  const form = new FormData()
  form.append('file', new File([fixture], 'c3-06-mixed.csv', { type: 'text/csv' }))
  const receipt = await api.request('/seances/import', { method: 'POST', body: form })
  assert.ok(['IMPORTED', 'ALREADY_IMPORTED'].includes(receipt.status))
  assert.equal(receipt.validation.rowsAccepted, 4)
  return receipt.seanceId
}

async function main() {
  const [operatorAccount, responsibleAccount] = JSON.parse(readFileSync(0, 'utf8').replace(/^\uFEFF/, ''))
  const anonymous = clientForDemo()
  await assert.rejects(listSeances(anonymous.api, { page: 0, size: 20 }), expectStatus(401))
  passed('anonyme: liste refusee')

  const operator = await login(operatorAccount, 'OPERATEUR_SUIVI')
  const responsible = await login(responsibleAccount, 'RESPONSABLE_DONNEES')
  const own = await seedImport(operator.api)
  const foreign = await seedImport(responsible.api)
  assert.notEqual(own, foreign)
  passed('deux roles: import reel avec quatre mesures chacun')

  const summary = await listSeances(operator.api, { source: 'IMPORTED', page: 0, size: 100 })
  assert.ok(summary.content.some(row => row.id === own && row.nbMesures === 4))
  assert.ok(!summary.content.some(row => row.id === foreign))
  passed('operateur: filtre importe et exclusion de la seance tierce')

  const prepared = await prepareImported(operator.api, own)
  const second = await prepareImported(operator.api, own)
  assert.notEqual(prepared.id, second.id)
  assert.equal(prepared.bilanImport.rowsAccepted, 4)
  assert.equal((await listSeances(operator.api, { source: 'IMPORTED', page: 0, size: 100 }))
    .content.find(row => row.id === own).nbMesures, 4)
  passed('operateur: deux executions PREPARED, quatre mesures partagees')

  const simulated = await prepareSimulation(operator.api, simulation)
  assert.ok((await listSeances(operator.api, { source: 'SIMULATED', page: 0, size: 100 }))
    .content.some(row => row.id === simulated.seanceId && row.nbMesures === 0 && row.dureeSecondes === 120))
  passed('operateur: simulation PREPARED visible et zero mesure')

  await assert.rejects(prepareImported(operator.api, foreign), expectStatus(403))
  passed('operateur: preparation de la seance tierce refusee')
  await assert.rejects(prepareImported(operator.api, simulated.seanceId), expectStatus(409))
  passed('operateur: source simulee refusee par la route importee')
  await assert.rejects(prepareSimulation(operator.api, '{}'), expectStatus(400))
  passed('operateur: validation serveur du formulaire')

  for (const [path, options] of [
    ['/api/simulations', { body: simulation, headers: { 'Content-Type': 'application/json' } }],
    ['/api/seances/' + own + '/executions', {}],
  ]) {
    assert.equal((await operator.transport(path, { ...options, method: 'POST' })).status, 403)
    passed('operateur: POST sans CSRF refuse sur ' + path)
  }

  await assert.rejects(listSeances(responsible.api, { page: 0, size: 20 }), expectStatus(403))
  passed('responsable: liste refusee')
  await assert.rejects(prepareSimulation(responsible.api, simulation), expectStatus(403))
  passed('responsable: simulation refusee avec CSRF valide')
  await assert.rejects(prepareImported(responsible.api, foreign), expectStatus(403))
  passed('responsable: preparation de sa seance refusee avec CSRF valide')
  assert.equal((await responsible.api.request('/seances/' + foreign + '/bilan-import')).validation.rowsAccepted, 4)
  passed('responsable: bilan de son import toujours accessible')
  for (const { api } of [operator, responsible]) {
    await api.request('/auth/logout', { method: 'POST' })
    await assert.rejects(api.request('/auth/me'), expectStatus(401))
    passed('deconnexion confirmee sur une session de demonstration')
  }
  writeFileSync('tmp/c3-13/http-results.json', JSON.stringify({
    task: 'C3-13', transport: 'client React, Vite, Spring Boot, PostgreSQL 55439',
    checks, http, testSession: { imported: own, simulated: simulated.seanceId },
  }, null, 2) + '\n')
  console.log('HTTP reel : ' + checks.length + ' controles reussis.')
}
main().catch(() => {
  console.error('Verification HTTP interrompue apres ' + checks.length + ' controles. Aucun secret affiche.')
  process.exitCode = 1
})
