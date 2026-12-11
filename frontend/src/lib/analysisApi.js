import { ApiError } from './httpClient.js'

const modelStatus = new Set(['OK', 'INSUFFICIENT_DATA', 'MODEL_UNAVAILABLE', 'CALCULATION_ERROR',
  'SERVICE_UNAVAILABLE', 'INVALID_RESPONSE'])
const trends = new Set(['BAISSE', 'STABLE', 'HAUSSE'])
const nonnegativeInteger = value => Number.isSafeInteger(value) && value >= 0

function validModel(value, model, version) {
  if (!value || value.model !== model || value.version !== version || !modelStatus.has(value.status)) return false
  if (value.status !== 'OK') return value.bpm === null && value.trend === null && typeof value.reason === 'string'
  return value.reason === null && (model === 'ARIMA'
    ? Number.isFinite(value.bpm) && value.bpm > 0 && value.trend === null
    : value.bpm === null && trends.has(value.trend))
}

export async function analyseExecution(client, { id, seanceId, source }, signal) {
  const result = await client.request('/executions/' + id + '/analyses', { method: 'POST', signal })
  if (result?.executionId !== id || result.seanceId !== seanceId || result.source !== source
    || result.experimental !== true || result.horizonSeconds !== 10 || !nonnegativeInteger(result.position)
    || (result.forecastAt !== null && (!nonnegativeInteger(result.forecastAt) || result.position === 0))
    || !validModel(result.arima, 'ARIMA', 'bidmc-arima-v1')
    || !validModel(result.xgboost, 'XGBOOST', 'bidmc-xgboost-v1')
    || (result.forecastAt === null
      && [result.arima, result.xgboost].some(model => model.status !== 'INSUFFICIENT_DATA'))) {
    throw new ApiError(200, 'INVALID_RESPONSE')
  }
  return result
}
