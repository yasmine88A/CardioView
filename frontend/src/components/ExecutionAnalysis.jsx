import { useEffect, useRef, useState } from 'react'
import { errorMessage } from '../auth/session.js'
import { analyseExecution } from '../lib/analysisApi.js'

const bpm = new Intl.NumberFormat('fr', { maximumFractionDigits: 2 })

function modelMessage(result) {
  switch (result.status) {
    case 'INSUFFICIENT_DATA':
      switch (result.reason) {
        case 'NO_CONFIRMED_MEASUREMENT': return 'Aucune mesure disponible à cette position.'
        case 'UNSUPPORTED_TIME_GRID': return 'La série doit être alignée sur des secondes entières.'
        case 'UNSUPPORTED_BPM': return 'Une mesure est hors de la plage numérique du modèle.'
        case 'HISTORY_GAP_TOO_LONG': return 'Une lacune dépasse deux secondes.'
        case 'CONSTANT_HISTORY': return 'La fréquence cardiaque est constante sur la fenêtre.'
        default: return 'Historique insuffisant pour la fenêtre de 60 secondes.'
      }
    case 'MODEL_UNAVAILABLE': return 'Modèle indisponible.'
    case 'SERVICE_UNAVAILABLE': return result.reason === 'FASTAPI_TIMEOUT'
      ? 'Le délai de réponse du service d’analyse est dépassé.'
      : 'Service d’analyse indisponible.'
    case 'CALCULATION_ERROR': return 'Le calcul a échoué.'
    default: return 'Réponse du service d’analyse invalide.'
  }
}

function ModelCard({ label, result }) {
  return <div>
    <dt>{label}</dt>
    <dd>{result?.status === 'OK' ? (result.bpm === null ? result.trend : bpm.format(result.bpm) + ' BPM') : '—'}</dd>
    {result && <p className="secondary">
      {result.status === 'OK' ? 'Calcul disponible' : modelMessage(result)}
    </p>}
  </div>
}

export default function ExecutionAnalysis({ client, id, seanceId, source }) {
  const operation = useRef(null)
  const [pending, setPending] = useState(false)
  const [error, setError] = useState('')
  const [result, setResult] = useState(null)

  useEffect(() => () => {
    operation.current?.abort()
    operation.current = null
  }, [])

  async function run() {
    if (operation.current) return
    const controller = new AbortController()
    operation.current = controller
    setError('')
    setResult(null)
    setPending(true)
    try {
      const response = await analyseExecution(client, { id, seanceId, source }, controller.signal)
      if (!controller.signal.aborted) setResult(response)
    } catch (failure) {
      if (!controller.signal.aborted && failure.status !== 401) {
        setError(failure.status === 403 ? 'Accès refusé. Vérifiez votre session et vos droits.'
          : errorMessage(failure))
      }
    } finally {
      if (operation.current === controller) {
        operation.current = null
        setPending(false)
      }
    }
  }

  return <section className="panel execution-analysis" aria-labelledby="execution-analysis-title" aria-busy={pending}>
    <div className="execution-controls-head">
      <div>
        <h2 id="execution-analysis-title">Analyse de la fréquence cardiaque</h2>
        <p className="secondary">Résultats expérimentaux, sans diagnostic médical.</p>
      </div>
      <button className="preparation-primary" type="button" onClick={run} disabled={pending}>
        Lancer l’analyse
      </button>
    </div>
    {pending && <p role="status" className="secondary">Calcul en cours…</p>}
    {error && <p className="auth-message error" role="alert">{error}</p>}
    {result && <p role="status" className="secondary">
      Horizon +{result.horizonSeconds} s
      {result.forecastAt !== null && <> · Référence {result.forecastAt} s · Position {result.position}</>}
    </p>}
    <dl className="execution-metrics" aria-label="Résultats des modèles">
      <ModelCard label="Prévision ARIMA" result={result?.arima} />
      <ModelCard label="Tendance XGBoost" result={result?.xgboost} />
    </dl>
  </section>
}
