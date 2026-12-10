import { useEffect, useMemo, useState } from 'react'
import { useAuth } from '../auth/AuthProvider.jsx'
import { errorMessage } from '../auth/session.js'
import { EXECUTION_STATE_LABELS, listExecutions } from '../lib/executionApi.js'
import { listSeances, SOURCE_LABELS } from '../lib/seanceApi.js'
import { periodValues, readHistory } from '../lib/historyApi.js'
import HistoryResults from '../components/HistoryResults.jsx'

const choiceSize = 20
const initialPeriod = { debut: '0', fin: '', page: 0, size: 20 }

function useRequest(client, fetchData, request) {
  const [loaded, setLoaded] = useState(null)
  useEffect(() => {
    if (!request) return
    const controller = new AbortController()
    fetchData(client, { ...request, signal: controller.signal })
      .then(result => { if (!controller.signal.aborted) setLoaded({ request, result }) })
      .catch(error => {
        if (!controller.signal.aborted) setLoaded({ request, error: error.status === 400
          ? 'Période ou sélection invalide. Vérifiez les valeurs saisies.' : errorMessage(error) })
      })
    return () => controller.abort()
  }, [client, fetchData, request])
  return loaded?.request === request ? loaded : null
}

function ChoicePages({ label, page, result, onPage }) {
  if (!result || (!page && !result.hasNext)) return null
  return <div className="history-choice-pages" role="group" aria-label={label}>
    <button type="button" disabled={page === 0} onClick={() => onPage(page - 1)}>Précédente</button>
    <span>Page {page + 1}</span>
    <button type="button" disabled={!result.hasNext} onClick={() => onPage(page + 1)}>Suivante</button>
  </div>
}

export default function HistoryPage() {
  const { client } = useAuth()
  const [sessionOptions, setSessionOptions] = useState({ page: 0, size: choiceSize })
  const [session, setSession] = useState(null)
  const [executionId, setExecutionId] = useState(null)
  const [executionPage, setExecutionPage] = useState(0)
  const [draft, setDraft] = useState({ debut: '0', fin: '' })
  const [period, setPeriod] = useState(initialPeriod)
  const [periodError, setPeriodError] = useState(null)
  const [executionAttempt, setExecutionAttempt] = useState(0)
  const simulated = session?.source === 'SIMULATED'
  const choices = useRequest(client, listSeances, sessionOptions)
  const executionOptions = useMemo(() => simulated ? {
    source: 'SIMULATED', seanceId: session.id, page: executionPage, size: choiceSize, attempt: executionAttempt,
  } : null, [simulated, session, executionPage, executionAttempt])
  const executions = useRequest(client, listExecutions, executionOptions)
  const ready = Boolean(session && (!simulated || executionId !== null))
  const request = useMemo(() => ready ? { ...period, session, executionId } : null,
    [ready, session, executionId, period])
  const history = useRequest(client, readHistory, request)
  const result = history?.result
  const duration = result?.dureeSecondes ?? (!simulated ? session?.dureeSecondes : null)

  function resetPeriod() {
    setDraft({ debut: '0', fin: '' })
    setPeriod(initialPeriod)
    setPeriodError(null)
  }

  function selectSession(value) {
    setSession(choices?.result?.content.find(row => row.id === Number(value)) ?? null)
    setExecutionId(null)
    setExecutionPage(0)
    resetPeriod()
  }

  function apply(event) {
    event.preventDefault()
    if (!ready) return
    try {
      const bounds = periodValues(draft.debut, draft.fin, duration)
      setPeriodError(null)
      setPeriod({ ...initialPeriod, ...bounds })
    } catch (error) {
      setPeriodError(error.message)
    }
  }

  function edit(field, value) {
    setDraft(previous => ({ ...previous, [field]: value }))
    setPeriodError(null)
  }

  return <div className="seance-workspace history-workspace">
    <header className="page-intro">
      <h1>Historique des mesures</h1>
      <p className="secondary">Consultez les mesures enregistrées d’une séance.</p>
    </header>
    <form className="panel history-filters" onSubmit={apply} noValidate>
      <div className="history-filter-fields">
        <div className="history-selection">
          <label>Séance
            <select value={session?.id ?? ''} disabled={!choices?.result} onChange={event => selectSession(event.target.value)}>
              <option value="">Choisir une séance</option>
              {choices?.result?.content.map(row => <option key={row.id} value={row.id}>
                {SOURCE_LABELS[row.source]} · nº {row.id}{row.nomFichier ? ' · ' + row.nomFichier : ''}
              </option>)}
            </select>
          </label>
          <ChoicePages label="Pages des séances" page={sessionOptions.page} result={choices?.result} onPage={page => {
            selectSession('')
            setSessionOptions({ page, size: choiceSize })
          }} />
        </div>
        <label>Début (s)
          <input inputMode="decimal" value={draft.debut} onChange={event => edit('debut', event.target.value)}
            disabled={!ready} aria-invalid={Boolean(periodError)} />
        </label>
        <label>Fin (s)
          <input inputMode="decimal" value={draft.fin} placeholder={duration == null ? 'Fin de la séance' : String(duration)}
            onChange={event => edit('fin', event.target.value)} disabled={!ready} aria-invalid={Boolean(periodError)} />
        </label>
        <button className="preparation-primary" type="submit" disabled={!ready}>Appliquer</button>
      </div>
      {simulated && <div className="history-selection history-execution">
        <label>Exécution simulée
          <select value={executionId ?? ''} disabled={!executions?.result?.content.length} onChange={event => {
            setExecutionId(Number(event.target.value) || null)
            resetPeriod()
          }}>
            <option value="">Choisir une exécution</option>
            {executions?.result?.content.map(row => <option key={row.id} value={row.id}>
              Nº {row.id} · {EXECUTION_STATE_LABELS[row.etat]}
            </option>)}
          </select>
        </label>
        <ChoicePages label="Pages des exécutions" page={executionPage} result={executions?.result} onPage={page => {
          setExecutionId(null)
          setExecutionPage(page)
          resetPeriod()
        }} />
      </div>}
      {(!choices || (simulated && !executions)) && <p className="secondary" role="status">Chargement des choix…</p>}
      {choices?.result?.content.length === 0 && <p className="secondary">Aucune séance enregistrée sur cette page.</p>}
      {simulated && executions?.result?.content.length === 0 && <p className="secondary">Aucune exécution simulée sur cette page.</p>}
      {choices?.error && <div className="seance-error"><p className="auth-message error" role="alert">{choices.error}</p>
        <button type="button" onClick={() => setSessionOptions({ ...sessionOptions })}>Réessayer les séances</button></div>}
      {executions?.error && <div className="seance-error"><p className="auth-message error" role="alert">{executions.error}</p>
        <button type="button" onClick={() => setExecutionAttempt(value => value + 1)}>Réessayer les exécutions</button></div>}
      {periodError && <p className="auth-message error" role="alert">{periodError}</p>}
    </form>
    {ready && !history && <p role="status" className="secondary">Chargement des mesures…</p>}
    {history?.error && <div className="panel seance-error">
      <p className="auth-message error" role="alert">{history.error}</p>
      <button type="button" onClick={() => setPeriod({ ...period })}>Réessayer les mesures</button>
    </div>}
    {result && <HistoryResults result={result} onPage={page => setPeriod({ ...period, page })} />}
  </div>
}
