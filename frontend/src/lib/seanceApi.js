import { ApiError } from './httpClient.js'
import { errorMessage } from '../auth/session.js'

export const SOURCE_LABELS = { IMPORTED: 'Importée', SIMULATED: 'Simulée' }
export const SCENARIO_LABELS = { STABLE: 'Stable', HAUSSE: 'Hausse', BAISSE: 'Baisse' }
const id = value => Number.isSafeInteger(value) && value > 0
const unexpected = () => new ApiError(200, 'INVALID_RESPONSE')

export async function listSeances(client, { source, page, size, signal }) {
  const params = new URLSearchParams({ page, size })
  if (source) params.set('source', source)
  const result = await client.request('/seances?' + params, { signal })
  if (!Array.isArray(result?.content) || result.page !== page || result.size !== size
    || typeof result.hasNext !== 'boolean' || result.content.length > size
    || !result.content.every(row => row && id(row.id) && Object.hasOwn(SOURCE_LABELS, row.source)
      && (!source || source === row.source) && typeof row.dateCreation === 'string'
      && Number.isFinite(Date.parse(row.dateCreation))
      && (row.nomFichier === null || typeof row.nomFichier === 'string')
      && Number.isSafeInteger(row.nbMesures) && row.nbMesures >= 0
      && (row.dureeSecondes === null || Number.isFinite(row.dureeSecondes) && row.dureeSecondes >= 0))) {
    throw unexpected()
  }
  return result
}

export function simulationPayload(values) {
  const positiveInt = text => /^\d+$/.test(text) && Number(text) > 0 && Number(text) <= 2147483647
  if (!positiveInt(values.dureeSecondes) || !positiveInt(values.intervalleSecondes)) {
    throw new Error('Saisissez une durée et une cadence entières entre 1 et 2 147 483 647 secondes.')
  }
  if (!Object.hasOwn(SCENARIO_LABELS, values.scenario)) throw new Error('Choisissez un scénario.')
  const bpm = values.bpmInitial.trim().replace(',', '.').replace(/^0+(?=\d)/, '')
  if (!/^\d+(?:\.\d+)?$/.test(bpm) || !/[1-9]/.test(bpm)
    || bpm.split('.')[0].length > 131072 || (bpm.split('.')[1]?.length ?? 0) > 16383) {
    throw new Error('Saisissez un BPM initial positif au format décimal.')
  }
  let seedPart = ''
  const seed = values.graine.trim()
  if (seed) {
    if (!/^-?\d{1,19}$/.test(seed) || BigInt(seed) < -(2n ** 63n) || BigInt(seed) > 2n ** 63n - 1n) {
      throw new Error('La graine doit être un entier signé sur 64 bits.')
    }
    seedPart = ',"graine":' + BigInt(seed)
  }
  const parameters = JSON.stringify({
    dureeSecondes: Number(values.dureeSecondes),
    intervalleSecondes: Number(values.intervalleSecondes),
    scenario: values.scenario,
  })
  // Les deux lexèmes validés restent des nombres JSON exacts, hors arrondi JavaScript.
  return parameters.slice(0, -1) + ',"bpmInitial":' + bpm + seedPart + '}'
}

async function prepare(client, path, source, options, seanceId = null) {
  const result = await client.request(path, { method: 'POST', ...options })
  if (!result || !id(result.id) || !id(result.seanceId) || result.source !== source
    || (seanceId !== null && result.seanceId !== seanceId)
    || result.etat?.etat !== 'PREPARED' || result.etat.positionCourante !== 0
    || result.etat.dateDebut !== null || result.etat.dateFin !== null) throw unexpected()
  return result
}

export function prepareSimulation(client, body, signal) {
  return prepare(client, '/simulations', 'SIMULATED', {
    signal, body, headers: { 'Content-Type': 'application/json' },
  })
}

export function prepareImported(client, seanceId, signal) {
  if (!id(seanceId)) throw unexpected()
  return prepare(client, '/seances/' + seanceId + '/executions', 'IMPORTED', { signal }, seanceId)
}

export function preparationError(error, writing = false) {
  if (error.status === 403) return writing
    ? 'Accès refusé ou jeton de sécurité (CSRF) invalide. Vérifiez vos droits et votre session avant de réessayer.'
    : 'Vous n’avez pas accès à la liste des séances.'
  if (error.status === 400 || error.status === 415) return 'Le serveur a refusé les paramètres de la demande. Vérifiez les valeurs saisies.'
  if (error.status === 409) return 'Seules les séances importées permettent de préparer une exécution depuis la liste.'
  if (writing && (error.status === 0 || error.status >= 500 || error.code === 'INVALID_RESPONSE')) {
    return 'La préparation n’a pas pu être confirmée. La demande a pu aboutir. Évitez de la renvoyer immédiatement.'
  }
  return errorMessage(error)
}
