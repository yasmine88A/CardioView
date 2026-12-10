import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { errorMessage } from '../auth/session.js'
import { EXECUTION_STATE_LABELS, listExecutions } from '../lib/executionApi.js'
import { SOURCE_LABELS } from '../lib/seanceApi.js'

const size = 20
const dateFormat = new Intl.DateTimeFormat('fr', { dateStyle: 'medium', timeStyle: 'short' })
const numberFormat = new Intl.NumberFormat('fr')

export default function ExecutionList({ client }) {
  const [filters, setFilters] = useState({ source: '', page: 0, attempt: 0 })
  const [loaded, setLoaded] = useState(null)
  const current = loaded?.filters === filters ? loaded : null
  const result = current?.result
  const changeFilters = update => setFilters(previous => ({ ...previous, ...update }))

  useEffect(() => {
    const controller = new AbortController()
    listExecutions(client, { ...filters, size, signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setLoaded({ filters, result }) })
      .catch(error => {
        if (!controller.signal.aborted) setLoaded({ filters, error: error.status === 403
          ? 'Vous n’avez pas accès à la liste des exécutions.' : errorMessage(error) })
      })
    return () => controller.abort()
  }, [client, filters])

  return <section className="panel execution-list" aria-labelledby="execution-list-title" aria-busy={!current}>
    <h2 id="execution-list-title">Mes exécutions</h2>
    <div className="seance-filters">
      <label>Source des exécutions
        <select value={filters.source} onChange={event => changeFilters({ source: event.target.value, page: 0 })}>
          <option value="">Toutes</option>
          <option value="IMPORTED">Importées</option>
          <option value="SIMULATED">Simulées</option>
        </select>
      </label>
    </div>
    {!current && <p className="secondary" role="status">Chargement des exécutions…</p>}
    {current?.error && <div className="seance-error">
      <p className="auth-message error" role="alert">{current.error}</p>
      <button type="button" onClick={() => changeFilters({ attempt: filters.attempt + 1 })}>Réessayer la liste</button>
    </div>}
    {result && (result.content.length ? <div className="seance-table-scroll">
      <table className="seance-table" aria-label="Exécutions de l’opérateur">
        <thead><tr>
          <th scope="col">Numéro d’exécution</th><th scope="col">Numéro de séance</th>
          <th scope="col">Fichier CSV</th><th scope="col">Type</th><th scope="col">État</th>
          <th scope="col">Séance créée le</th><th scope="col">Points traités</th><th scope="col">Action</th>
        </tr></thead>
        <tbody>{result.content.map(row => <tr key={row.id}>
          <th scope="row">nº {row.id}</th>
          <td>nº {row.seanceId}</td>
          <td className="execution-filename">{row.nomFichier ?? '—'}</td>
          <td><span className="preparation-chip">{SOURCE_LABELS[row.source]}</span></td>
          <td>{EXECUTION_STATE_LABELS[row.etat]}</td>
          <td>{row.dateCreationSeance ? <time dateTime={row.dateCreationSeance}>
            {dateFormat.format(new Date(row.dateCreationSeance))}
          </time> : '—'}</td>
          <td>{numberFormat.format(row.positionCourante)}</td>
          <td><Link to={'/suivi/' + row.id} aria-label={'Ouvrir le suivi de l’exécution nº ' + row.id}>
            Ouvrir le suivi
          </Link></td>
        </tr>)}</tbody>
      </table>
    </div> : <p className="seance-empty" role="status">Aucune exécution sur cette page.</p>)}
    {result && <nav className="seance-pagination" aria-label="Pagination des exécutions">
      <button type="button" disabled={filters.page === 0}
        onClick={() => changeFilters({ page: filters.page - 1 })}>Précédente</button>
      <span>Page {filters.page + 1}</span>
      <button type="button" disabled={!result.hasNext}
        onClick={() => changeFilters({ page: filters.page + 1 })}>Suivante</button>
    </nav>}
  </section>
}
