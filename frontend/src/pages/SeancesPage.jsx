import { useEffect, useState } from 'react'
import { Link } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import PreparationResult from '../components/PreparationResult.jsx'
import { listSeances, preparationError, prepareImported, SOURCE_LABELS } from '../lib/seanceApi.js'
import { usePreparation } from '../lib/usePreparation.js'

const dateFormat = new Intl.DateTimeFormat('fr', { dateStyle: 'medium', timeStyle: 'short' })
const numberFormat = new Intl.NumberFormat('fr', { maximumFractionDigits: 6 })

export default function SeancesPage() {
  const { client } = useAuth()
  const [filters, setFilters] = useState({ source: '', page: 0, size: 20, attempt: 0 })
  const [loaded, setLoaded] = useState(null)
  const [selected, setSelected] = useState(null)
  const preparation = usePreparation()
  const current = loaded?.filters === filters ? loaded : null
  const result = current?.result

  useEffect(() => {
    const controller = new AbortController()
    listSeances(client, { ...filters, signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setLoaded({ filters, result }) })
      .catch(error => { if (!controller.signal.aborted) setLoaded({ filters, error: preparationError(error) }) })
    return () => controller.abort()
  }, [client, filters])

  function changeFilters(update) {
    setSelected(null)
    preparation.clear()
    setFilters(previous => ({ ...previous, ...update }))
  }

  return <div className="seance-workspace">
    <div className="page-intro seance-heading">
      <div><h1>Séances enregistrées</h1><p className="secondary">Consultez vos séances et préparez une exécution à partir d’un import.</p></div>
      <Link className="preparation-primary" to="/simulations/nouvelle">Nouvelle simulation</Link>
    </div>
    <section className="panel" aria-label="Liste des séances" aria-busy={!current}>
      <div className="seance-filters">
        <label>Source
          <select value={filters.source} disabled={preparation.pending}
            onChange={event => changeFilters({ source: event.target.value, page: 0 })}>
            <option value="">Toutes les sources</option>
            {Object.entries(SOURCE_LABELS).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
          </select>
        </label>
        <label>Séances par page
          <select value={filters.size} disabled={preparation.pending}
            onChange={event => changeFilters({ size: Number(event.target.value), page: 0 })}>
            {[10, 20, 50, 100].map(size => <option key={size} value={size}>{size}</option>)}
          </select>
        </label>
      </div>
      {!current && <p role="status" className="secondary">Chargement des séances…</p>}
      {current?.error && <div className="seance-error"><p role="alert" className="auth-message error">{current.error}</p>
        <button type="button" onClick={() => changeFilters({ attempt: filters.attempt + 1 })}>Réessayer la liste</button></div>}
      {result && (result.content.length ? <div className="seance-table-scroll">
        <table className="seance-table" aria-label="Séances de l’opérateur">
          <thead><tr><th scope="col">Séance</th><th scope="col">Source</th><th scope="col">Créée le</th><th scope="col">Durée</th><th scope="col">Mesures</th><th scope="col">Action</th></tr></thead>
          <tbody>{result.content.map(row => <tr key={row.id}>
            <th scope="row"><span>{row.nomFichier || 'Séance nº ' + row.id}</span>
              {row.nomFichier && <small>nº {row.id}</small>}</th>
            <td><span className="preparation-chip">{SOURCE_LABELS[row.source]}</span></td>
            <td>{dateFormat.format(new Date(row.dateCreation))}</td>
            <td>{row.dureeSecondes === null ? 'Non renseignée' : numberFormat.format(row.dureeSecondes) + ' s'}</td>
            <td>{numberFormat.format(row.nbMesures)}</td>
            <td>{row.source === 'IMPORTED' && <button type="button" aria-label={'Préparer une exécution pour la séance nº ' + row.id}
              disabled={preparation.pending} onClick={() => { setSelected(row); preparation.clear() }}>Préparer</button>}</td>
          </tr>)}</tbody>
        </table>
      </div> : <p className="seance-empty" role="status">Aucune séance sur cette page. <Link to="/importation">Importer un CSV</Link></p>)}
      {result && <nav className="seance-pagination" aria-label="Pagination des séances">
        <button type="button" disabled={!filters.page || preparation.pending}
          onClick={() => changeFilters({ page: filters.page - 1 })}>Précédente</button>
        <span>Page {filters.page + 1}</span>
        <button type="button" disabled={!result.hasNext || preparation.pending}
          onClick={() => changeFilters({ page: filters.page + 1 })}>Suivante</button>
      </nav>}
    </section>
    {selected && !preparation.result && <section className="panel seance-selection" aria-labelledby="selection-title">
      <h2 id="selection-title">Préparer la séance nº {selected.id}</h2>
      {selected.nomFichier && <p className="secondary">{selected.nomFichier}</p>}
      {preparation.error && <p className="auth-message error" role="alert">{preparation.error}</p>}
      <div className="preparation-actions">
        <button type="button" className="preparation-primary" disabled={preparation.pending}
          onClick={() => preparation.submit(signal => prepareImported(client, selected.id, signal))}>
          {preparation.pending ? 'Préparation en cours…' : 'Préparer l’exécution'}
        </button>
        <button type="button" disabled={preparation.pending} onClick={() => { setSelected(null); preparation.clear() }}>Annuler</button>
      </div>
    </section>}
    <PreparationResult result={preparation.result} />
  </div>
}
