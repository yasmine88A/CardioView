import { Link } from 'react-router-dom'
import { SOURCE_LABELS } from '../lib/seanceApi.js'

export default function PreparationResult({ result }) {
  if (!result) return null
  return <section className="panel preparation-result" role="status" aria-label="Exécution préparée">
    <div className="preparation-result-head">
      <h2>Exécution préparée</h2>
      <span className="preparation-chip">{result.etat.etat}</span>
    </div>
    <p className="secondary">Cette exécution est prête. Elle n’a pas démarré.</p>
    <dl className="preparation-details">
      <div><dt>Exécution</dt><dd>nº {result.id}</dd></div>
      <div><dt>Séance</dt><dd>nº {result.seanceId}</dd></div>
      <div><dt>Source</dt><dd>{SOURCE_LABELS[result.source]}</dd></div>
      <div><dt>Position</dt><dd>{result.etat.positionCourante}</dd></div>
    </dl>
    <Link className="preparation-primary" to={'/suivi/' + result.id}>Ouvrir le pilotage</Link>
  </section>
}
