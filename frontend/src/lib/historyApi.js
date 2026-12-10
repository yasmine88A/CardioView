import { ApiError } from './httpClient.js'

const validNumber = value => Number.isFinite(value) && value >= 0
const count = value => Number.isSafeInteger(value) && value >= 0
const badResponse = () => new ApiError(200, 'INVALID_RESPONSE')

export function periodValues(start, end, duration) {
  const seconds = input => input.trim().replace(',', '.')
  const debut = seconds(start)
  const fin = seconds(end)
  const valid = value => /^\d{1,19}(\.\d{1,18})?$/.test(value)
  if (!valid(debut) || (fin && !valid(fin)) || Number(debut) > Number(fin || duration || 0)
    || (fin && duration !== null && duration !== undefined && Number(fin) > duration)) {
    throw new Error('Saisissez une période valide en secondes, comprise dans la durée de la séance.')
  }
  return { debut, fin }
}

export async function readHistory(client, { session, executionId, debut, fin, page, size, signal }) {
  const params = new URLSearchParams({ page, size, debut })
  if (fin) params.set('fin', fin)
  if (executionId !== null) params.set('executionId', executionId)
  const result = await client.request('/seances/' + session.id + '/historique?' + params, { signal })
  if (!result || result.seanceId !== session.id || result.source !== session.source
    || result.executionId !== executionId || result.page !== page || result.size !== size
    || !count(result.disponibles) || !(result.manquantes === null || count(result.manquantes))
    || !validNumber(result.debut) || !validNumber(result.fin) || result.debut > result.fin
    || !(result.dureeSecondes === null || validNumber(result.dureeSecondes))
    || typeof result.hasNext !== 'boolean') throw badResponse()

  const pointsAreValid = rows => Array.isArray(rows) && rows.every((point, i) =>
    validNumber(point?.elapsedSeconds) && point.elapsedSeconds >= result.debut && point.elapsedSeconds <= result.fin
    && (i === 0 || rows[i - 1].elapsedSeconds <= point.elapsedSeconds)
    && Number.isFinite(point.bpm) && point.bpm > 0)
  if (!pointsAreValid(result.content) || !pointsAreValid(result.courbe)
    || result.content.length > size || result.courbe.length > Math.min(result.disponibles, 500)
    || (result.disponibles > 0 && result.courbe.length === 0)
    || !result.content.every(row => typeof row.qualite === 'string'
      && (row.csvLineNumber === null || Number.isSafeInteger(row.csvLineNumber)))) throw badResponse()
  return result
}
