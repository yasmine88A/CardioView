import { ApiError } from './httpClient.js'

const alertReasons = new Set(['BPM_SOUS_LIMITE', 'BPM_AU_DESSUS_LIMITE', 'VARIATION_BRUSQUE'])
const unavailableReasons = new Set(['AUCUNE_MESURE', 'MESURE_MANQUANTE', 'MESURE_INVALIDE',
  'HISTORIQUE_INSUFFISANT', 'HISTORIQUE_DISCONTINU', 'HISTORIQUE_INVALIDE', 'INTERVALLE_TROP_LONG'])
const nonnegative = value => Number.isFinite(value) && value >= 0
const positive = value => nonnegative(value) && value > 0

export async function readSurveillance(client, { id, seanceId, source, position, signal }) {
  const result = await client.request('/executions/' + id + '/surveillance', { signal })
  const invalid = () => new ApiError(200, 'INVALID_RESPONSE')
  if (result?.executionId !== id || result.seanceId !== seanceId || result.source !== source
    || !Number.isSafeInteger(result.position) || result.position < position || result.experimental !== true) throw invalid()

  const { rules, elapsedSeconds, bpm, status, reasons, variation } = result
  const hasPoint = positive(bpm) && nonnegative(elapsedSeconds) && result.position > 0
  if (!positive(rules?.minBpm) || !positive(rules.maxBpm) || rules.minBpm >= rules.maxBpm
    || !positive(rules.variationBpm) || !positive(rules.maxIntervalSeconds)
    || (!hasPoint && (bpm !== null || elapsedSeconds !== null))
    || !Array.isArray(reasons) || new Set(reasons).size !== reasons.length
    || (variation !== null && (!hasPoint || !nonnegative(variation?.previousElapsedSeconds)
      || variation.previousElapsedSeconds >= elapsedSeconds || !positive(variation.previousBpm)
      || !nonnegative(variation.differenceBpm) || !positive(variation.intervalSeconds)
      || variation.intervalSeconds > rules.maxIntervalSeconds))) throw invalid()

  const validStatus = status === 'NORMAL' && hasPoint && reasons.length === 0 && variation !== null
    || status === 'ALERTE_POTENTIELLE' && hasPoint && reasons.length > 0
      && reasons.every(reason => alertReasons.has(reason))
      && (!reasons.includes('VARIATION_BRUSQUE') || variation !== null)
    || status === 'NON_EVALUABLE' && reasons.length === 1 && unavailableReasons.has(reasons[0]) && variation === null
  if (!validStatus) throw invalid()
  return result
}
