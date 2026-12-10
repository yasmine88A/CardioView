import { ApiError } from './httpClient.js'
import { SOURCE_LABELS } from './seanceApi.js'
import { errorMessage } from '../auth/session.js'

export const EXECUTION_STATE_LABELS = Object.freeze({
  PREPARED: 'Préparée',
  RUNNING: 'En cours',
  PAUSED: 'En pause',
  STOPPED: 'Arrêtée',
  FINISHED: 'Terminée',
})

export const EXECUTION_ACTIONS = [
  { code: 'demarrer', label: 'Démarrer', states: ['PREPARED'] },
  { code: 'pause', label: 'Pause', states: ['RUNNING'] },
  { code: 'reprendre', label: 'Reprendre', states: ['PAUSED'] },
  { code: 'arreter', label: 'Arrêter', states: ['RUNNING', 'PAUSED'] },
]

const positiveId = value => Number.isSafeInteger(value) && value > 0
const index = value => Number.isSafeInteger(value) && value >= 0
const unexpected = () => new ApiError(200, 'INVALID_RESPONSE')

export function parseExecutionId(value) {
  if (typeof value !== 'string' || !/^[1-9]\d{0,15}$/.test(value)) return null
  const id = Number(value)
  return positiveId(id) ? id : null
}

function executionPath(id) {
  if (!positiveId(id)) throw new ApiError(400, 'INVALID_REQUEST')
  return '/executions/' + id
}

function validateExecution(result, id, ownerId) {
  if (!result || result.id !== id || result.operateurId !== ownerId || !positiveId(result.seanceId)
    || !Object.hasOwn(SOURCE_LABELS, result.source) || !Object.hasOwn(EXECUTION_STATE_LABELS, result.etat?.etat)
    || !index(result.etat.positionCourante)
    || (result.etat.etat === 'PREPARED' && result.etat.positionCourante !== 0)) throw unexpected()

  const point = result.derniereMesureRelue
  if (point != null && (result.source !== 'IMPORTED' || result.etat.positionCourante === 0
    || !positiveId(point.id) || !index(point.indexMesure) || !Number.isFinite(point.elapsedSeconds)
    || point.elapsedSeconds < 0 || !Number.isFinite(point.bpm) || point.bpm <= 0
    || !positiveId(point.csvLineNumber) || point.csvLineNumber < 2)) throw unexpected()

  return result
}

export async function listExecutions(client, { source, seanceId, page, size, signal }) {
  const params = new URLSearchParams({ page, size })
  if (source) params.set('source', source)
  if (seanceId !== undefined) params.set('seanceId', seanceId)
  const result = await client.request('/executions?' + params, { signal })
  if (!Array.isArray(result?.content) || result.page !== page || result.size !== size
    || typeof result.hasNext !== 'boolean' || result.content.length > size
    || (result.hasNext && result.content.length !== size)
    || !result.content.every((row, i, rows) => row && positiveId(row.id) && positiveId(row.seanceId)
      && (seanceId === undefined || row.seanceId === seanceId)
      && (i === 0 || rows[i - 1].id > row.id)
      && Object.hasOwn(SOURCE_LABELS, row.source) && (!source || source === row.source)
      && Object.hasOwn(EXECUTION_STATE_LABELS, row.etat) && index(row.positionCourante)
      && (row.nomFichier === null || typeof row.nomFichier === 'string')
      && (row.dateCreationSeance === null || typeof row.dateCreationSeance === 'string'
        && Number.isFinite(Date.parse(row.dateCreationSeance))))) throw unexpected()
  return result
}

export async function readExecution(client, { id, ownerId, signal }) {
  const result = await client.request(executionPath(id), { signal })
  return validateExecution(result, id, ownerId)
}

export async function sendExecutionCommand(client, action, { id, ownerId, signal }) {
  if (!EXECUTION_ACTIONS.some(item => item.code === action)) throw new ApiError(400, 'INVALID_REQUEST')
  const result = await client.request(executionPath(id) + '/' + action, { method: 'POST', signal })
  return validateExecution(result, id, ownerId)
}

export function executionReadError(error) {
  if (error.status === 403 || error.status === 404) return 'Cette exécution est inaccessible. Vérifiez son numéro et vos droits.'
  return errorMessage(error)
}

const conflicts = {
  INVALID_EXECUTION_TRANSITION: 'Cette commande est incompatible avec l’état actuel de l’exécution.',
  REPLAY_NO_MEASUREMENTS: 'Cette séance importée ne contient aucune mesure à relire.',
  REPLAY_POSITION_UNAVAILABLE: 'La position enregistrée ne permet pas de retrouver le point suivant.',
  REPLAY_TIMELINE_UNSUPPORTED: 'Les temps de cette séance dépassent la plage de planification disponible.',
  EXECUTION_INTERRUPTED: 'Le moteur de cette exécution est indisponible. Vous pouvez l’arrêter à sa dernière position.',
  INCOMPATIBLE_EXECUTION_SOURCE: 'Cette commande est indisponible pour la source de cette exécution.',
}

export function executionCommandError(error) {
  if (error.status === 403) return 'Accès refusé ou jeton de sécurité (CSRF) invalide. Vérifiez vos droits et votre session.'
  if (error.status === 409) return Object.hasOwn(conflicts, error.code)
    ? conflicts[error.code] : 'Le serveur a refusé la transition demandée.'
  if (error.code === 'IOT_UNAVAILABLE') {
    return 'Le simulateur IoT est indisponible. Vérifiez que le service est démarré et connecté.'
  }
  if (error.code === 'REPLAY_UNAVAILABLE' || error.code === 'SIMULATION_UNAVAILABLE') {
    return 'Le planificateur de cette exécution est indisponible.'
  }
  if (error.status === 0 || error.status >= 500 || error.code === 'INVALID_RESPONSE') {
    return 'La commande n’a pas pu être confirmée. Vérifiez l’état avant de réessayer.'
  }
  return errorMessage(error)
}
