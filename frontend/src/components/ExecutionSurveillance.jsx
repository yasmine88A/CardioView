import { useEffect, useEffectEvent, useState } from 'react'
import { executionReadError } from '../lib/executionApi.js'
import { SOURCE_LABELS } from '../lib/seanceApi.js'
import { readSurveillance } from '../lib/surveillanceApi.js'

const format = new Intl.NumberFormat('fr', { maximumFractionDigits: 6 })
const labels = { NORMAL: 'Normal', ALERTE_POTENTIELLE: 'Alerte potentielle', NON_EVALUABLE: 'Non évaluable' }
const unavailable = {
  AUCUNE_MESURE: 'Aucune mesure confirmée pour cette exécution.',
  MESURE_MANQUANTE: 'La mesure de cette position est manquante.',
  MESURE_INVALIDE: 'La mesure de cette position est invalide pour la surveillance.',
  HISTORIQUE_INSUFFISANT: 'Une mesure précédente est nécessaire pour évaluer la variation.',
  HISTORIQUE_DISCONTINU: 'Une position ou une ligne source manque entre les deux mesures.',
  HISTORIQUE_INVALIDE: 'La mesure précédente ou son instant est invalide.',
  INTERVALLE_TROP_LONG: 'Les deux mesures sont trop espacées pour évaluer la variation.',
}

function reasonLabel(reason, { rules, variation }) {
  switch (reason) {
    case 'BPM_SOUS_LIMITE': return 'Seuil bas · BPM inférieur à ' + format.format(rules.minBpm)
    case 'BPM_AU_DESSUS_LIMITE': return 'Seuil haut · BPM supérieur à ' + format.format(rules.maxBpm)
    case 'VARIATION_BRUSQUE': return 'Variation brusque · ' + format.format(variation.differenceBpm)
      + ' BPM en ' + format.format(variation.intervalSeconds) + ' s'
      + ' (seuil > ' + format.format(rules.variationBpm) + ' BPM)'
    default: return unavailable[reason]
  }
}

export default function ExecutionSurveillance({ client, id, seanceId, source, position }) {
  const [result, setResult] = useState(null)
  const [error, setError] = useState('')
  const [retry, setRetry] = useState(0)
  const latestPosition = useEffectEvent(() => position)

  useEffect(() => {
    const controller = new AbortController()
    let checked = -1
    let pending = false
    async function refresh() {
      const position = latestPosition()
      if (controller.signal.aborted || pending || position <= checked) return
      pending = true
      checked = position
      try {
        const next = await readSurveillance(client, { id, seanceId, source, position, signal: controller.signal })
        if (!controller.signal.aborted) {
          checked = next.position
          setResult(next)
          setError('')
        }
      } catch (failure) {
        if (!controller.signal.aborted) {
          setResult(null)
          if (failure.status !== 401) setError(executionReadError(failure))
        }
      } finally {
        pending = false
      }
    }

    void refresh()
    const timer = setInterval(() => {
      if (!document.hidden) void refresh()
    }, 1000)
    return () => {
      controller.abort()
      clearInterval(timer)
    }
  }, [client, id, seanceId, source, retry])

  return <section className="panel execution-surveillance" aria-labelledby="execution-surveillance-title">
    <h2 id="execution-surveillance-title">Surveillance BPM</h2>
    <p className="secondary">Règles expérimentales de démonstration, sans diagnostic médical.</p>
    {error ? <>
      <p className="auth-message error" role="alert">{error}</p>
      <button type="button" onClick={() => { setError(''); setRetry(value => value + 1) }}>Réessayer la surveillance</button>
    </> : <>
      <p role="status" className="surveillance-status">
        {result ? <strong className={'preparation-chip surveillance-' + result.status}>{labels[result.status]}</strong>
          : 'Chargement de la surveillance…'}
      </p>
      {result && <>
        <dl className="surveillance-details">
          <div><dt>BPM évalué</dt><dd>{result.bpm === null ? '—' : format.format(result.bpm) + ' BPM'}</dd></div>
          <div><dt>Temps de la mesure</dt><dd>{result.elapsedSeconds === null ? '—' : format.format(result.elapsedSeconds) + ' s'}</dd></div>
          <div><dt>Provenance</dt><dd>{SOURCE_LABELS[result.source]}</dd></div>
          <div><dt>Position évaluée</dt><dd>{result.position}</dd></div>
        </dl>
        {result.reasons.length > 0
          ? <ul className="surveillance-reasons">{result.reasons.map(reason => <li key={reason}>{reasonLabel(reason, result)}</li>)}</ul>
          : <p className="secondary">Aucun seuil de démonstration dépassé pour cette mesure.</p>}
      </>}
    </>}
  </section>
}
