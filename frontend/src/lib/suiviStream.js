import { ApiError } from './httpClient.js'
import { EXECUTION_STATE_LABELS } from './executionApi.js'

const positiveInteger = value => Number.isSafeInteger(value) && value > 0

export function suiviUrl(id, origin = window.location.origin) {
  const url = new URL('/ws/suivi', origin)
  url.protocol = url.protocol === 'https:' ? 'wss:' : 'ws:'
  url.searchParams.set('executionId', String(id))
  return url.href
}

export function isSuiviPoint(point, id, source) {
  return point?.executionId === id && point.source === source
    && positiveInteger(point.position) && Number.isSafeInteger(point.index) && point.index >= 0
    && Number.isFinite(point.elapsedSeconds) && point.elapsedSeconds >= 0
    && Number.isFinite(point.bpm) && point.bpm > 0
}

export function mergeSuiviPoints(current, incoming) {
  const byPosition = new Map(current.map(point => [point.position, point]))
  for (const point of incoming) {
    if (!byPosition.has(point.position)) byPosition.set(point.position, point)
  }
  if (byPosition.size === current.length) return current
  return [...byPosition.values()].sort((left, right) => left.position - right.position)
}

const pageSize = 250

export async function readSuiviPage(client, { id, source, afterPosition, signal }) {
  const query = new URLSearchParams({ afterPosition, limit: pageSize })
  const page = await client.request('/executions/' + id + '/mesures?' + query, { signal })
  const invalid = () => new ApiError(200, 'INVALID_RESPONSE')
  if (page?.executionId !== id || page.source !== source || !Object.hasOwn(EXECUTION_STATE_LABELS, page.etat)
    || !Number.isSafeInteger(page.positionCourante) || !Number.isSafeInteger(page.nextPosition)
    || page.nextPosition !== afterPosition + Math.min(pageSize, page.positionCourante - afterPosition)
    || page.nextPosition < afterPosition || !Array.isArray(page.points) || page.points.length > pageSize) throw invalid()

  let previous = afterPosition
  const points = page.points.map(value => {
    const point = { ...value, executionId: id, source }
    if (!isSuiviPoint(point, id, source) || point.position <= previous || point.position > page.nextPosition) throw invalid()
    previous = point.position
    return point
  })
  return { ...page, points }
}
