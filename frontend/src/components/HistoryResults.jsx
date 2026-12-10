import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts'
import { SOURCE_LABELS } from '../lib/seanceApi.js'

const seconds = value => String(value).replace('.', ',') + ' s'
const formatCount = new Intl.NumberFormat('fr')
const axisFormat = new Intl.NumberFormat('fr', { maximumFractionDigits: 2 })
const initialDimension = { width: 750, height: 260 }

export default function HistoryResults({ result, onPage }) {
  const simulated = result.source === 'SIMULATED'
  return <>
    <dl className="history-summary" aria-label="Informations de l’historique">
      <div><dt>Type</dt><dd>{SOURCE_LABELS[result.source]}</dd></div>
      <div><dt>Source</dt><dd>{simulated ? 'Simulateur IoT' : result.nomFichier || 'CSV importé'}</dd></div>
      <div><dt>Provenance</dt><dd>{simulated ? 'Données artificielles' : 'Mesures CSV d’origine'}</dd></div>
      <div><dt>{simulated ? 'Durée prévue' : 'Durée'}</dt><dd>{result.dureeSecondes === null ? 'Indéterminable' : seconds(result.dureeSecondes)}</dd></div>
      <div><dt>Mesures disponibles</dt><dd>{formatCount.format(result.disponibles)}</dd></div>
      <div><dt>Mesures manquantes</dt><dd>{result.manquantes === null ? 'Indéterminables' : formatCount.format(result.manquantes)}</dd></div>
    </dl>
    <section className="panel history-chart" aria-labelledby="history-chart-title">
      <h2 id="history-chart-title">Courbe de la séance</h2>
      <p className="secondary">Période appliquée · {seconds(result.debut)} à {seconds(result.fin)}</p>
      {result.courbe.length ? <>
        <ResponsiveContainer width="100%" height={260} initialDimension={initialDimension}>
          <LineChart data={result.courbe} margin={{ top: 12, right: 20, bottom: 4, left: 0 }} accessibilityLayer>
            <CartesianGrid stroke="var(--rose)" />
            <XAxis dataKey="elapsedSeconds" type="number" domain={[result.debut, result.fin]} unit=" s" />
            <YAxis unit=" BPM" width={102} tickFormatter={value => axisFormat.format(value)} domain={['auto', 'auto']} />
            <Tooltip labelFormatter={seconds} />
            <Line type="linear" dataKey="bpm" name="BPM" stroke="var(--bordeaux)" strokeWidth={2}
              dot={result.courbe.length <= 40 ? { r: 3 } : false} isAnimationActive={false} />
          </LineChart>
        </ResponsiveContainer>
        {result.courbe.length < result.disponibles && <p className="secondary">
          {formatCount.format(result.courbe.length)} points enregistrés affichés sur {formatCount.format(result.disponibles)}.
          Le tableau donne accès à toutes les mesures de la période.
        </p>}
      </> : <p className="execution-chart-empty" role="status">Aucune mesure enregistrée dans cette période.</p>}
    </section>
    <section className="panel" aria-labelledby="history-table-title">
      <h2 id="history-table-title">Détail des mesures</h2>
      {result.content.length > 0 && <div className="seance-table-scroll">
        <table className="seance-table history-table" aria-label="Mesures de la période">
          <thead><tr><th scope="col">Temps écoulé</th><th scope="col">Fréquence (BPM)</th>
            <th scope="col">Qualité</th>{!simulated && <th scope="col">Ligne CSV</th>}</tr></thead>
          <tbody>{result.content.map(row => <tr key={row.indexMesure}>
            <th scope="row">{seconds(row.elapsedSeconds)}</th><td>{String(row.bpm).replace('.', ',')}</td>
            <td>{row.qualite === 'VALIDATED' ? <span className="history-quality">Validée (technique)</span> : row.qualite}</td>
            {!simulated && <td>{row.csvLineNumber ?? '—'}</td>}
          </tr>)}</tbody>
        </table>
      </div>}
      {(result.hasNext || result.page > 0) && <nav className="seance-pagination" aria-label="Pages des mesures">
        <button type="button" disabled={result.page === 0} onClick={() => onPage(result.page - 1)}>Précédente</button>
        <span>Page {result.page + 1}</span>
        <button type="button" disabled={!result.hasNext} onClick={() => onPage(result.page + 1)}>Suivante</button>
      </nav>}
      {result.disponibles === 0 && <p className="secondary">Aucune ligne à afficher.</p>}
    </section>
    <p className="history-note">{simulated
      ? 'Les mesures manquantes sont évaluées selon la cadence prévue, sur les créneaux atteints. Une exécution terminée couvre toute sa durée.'
      : 'Le CSV ne garantit pas de cadence d’échantillonnage. Les mesures manquantes dans la période ne peuvent pas être chiffrées.'}</p>
  </>
}
