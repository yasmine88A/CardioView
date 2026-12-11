import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import ExecutionChart from '../components/ExecutionChart.jsx'
import ExecutionAnalysis from '../components/ExecutionAnalysis.jsx'
import ExecutionList from '../components/ExecutionList.jsx'
import ExecutionSurveillance from '../components/ExecutionSurveillance.jsx'
import { EXECUTION_ACTIONS, EXECUTION_STATE_LABELS, parseExecutionId } from '../lib/executionApi.js'
import { SOURCE_LABELS } from '../lib/seanceApi.js'
import { useExecution } from '../lib/useExecution.js'
import { useSuiviStream } from '../lib/useSuiviStream.js'

const integerFormat = new Intl.NumberFormat('fr', { maximumFractionDigits: 0 })
const displayDecimal = value => String(value).replace('.', ',')

function ExecutionLookup({ client, invalidRoute }) {
  const navigate = useNavigate()
  const [value, setValue] = useState('')
  const [invalidInput, setInvalidInput] = useState(false)
  const invalid = invalidInput || invalidRoute

  function submit(event) {
    event.preventDefault()
    const id = parseExecutionId(value.trim())
    if (id === null) setInvalidInput(true)
    else navigate('/suivi/' + id)
  }

  return <div className="seance-workspace execution-workspace">
    <div className="page-intro seance-heading">
      <h1>Pilotage des exécutions</h1>
      <Link to="/seances">Voir les séances</Link>
    </div>
    <form className="panel execution-lookup" onSubmit={submit} noValidate>
      <h2>Ouvrir une exécution</h2>
      <p className="secondary" id="execution-help">Utilisez le numéro reçu lors de la préparation.</p>
      <div className="execution-lookup-fields">
        <label>Numéro d’exécution
          <input value={value} onChange={event => { setValue(event.target.value); setInvalidInput(false) }}
            inputMode="numeric" aria-invalid={invalidInput || undefined} maxLength={16}
            aria-describedby={invalid ? 'execution-help execution-invalid' : 'execution-help'} required />
        </label>
        <button type="submit" className="preparation-primary">Ouvrir</button>
      </div>
      {invalid && <p className="auth-message error" role="alert" id="execution-invalid">
        Saisissez un numéro d’exécution entier et positif.
      </p>}
    </form>
    <ExecutionList client={client} />
  </div>
}

function ExecutionDetails({ id, client, ownerId }) {
  const { execution, pending, readError, commandError, observing, refresh, confirm, sendCommand } = useExecution(client, id, ownerId)
  const stream = useSuiviStream({
    client, id, source: execution?.source, onAccessCheck: confirm,
    onState: (status, position) => {
      if (status !== execution?.etat.etat || position > execution.etat.positionCourante || readError) confirm()
    },
  })
  const csvPoint = execution?.derniereMesureRelue
  const livePoint = stream.points.at(-1)
  const point = csvPoint && execution.etat.positionCourante > (livePoint?.position ?? 0) ? csvPoint : livePoint ?? csvPoint
  const state = execution?.etat.etat
  const position = Math.max(execution?.etat.positionCourante ?? 0, livePoint?.position ?? 0)
  const readingOrSending = Boolean(pending && pending !== 'poll')
  const sending = EXECUTION_ACTIONS.some(action => action.code === pending)

  return <div className="seance-workspace execution-workspace">
    <header className="page-intro seance-heading">
      <div>
        <h1>Suivi de l’exécution nº {id}</h1>
        {execution && <p className="execution-identifiers">
          <span className="preparation-chip">{SOURCE_LABELS[execution.source]}</span>
          <span className="secondary">Séance nº {execution.seanceId}</span>
        </p>}
      </div>
      <Link to="/suivi">Ouvrir une autre exécution</Link>
    </header>
    {!execution && pending && <p className="secondary" role="status">Chargement de l’exécution…</p>}
    {readError && <section className="panel execution-error">
      <p className="auth-message error" role="alert">{readError}</p>
      {execution && <p className="secondary">Dernier état confirmé. Actualisez avant d’envoyer une commande.</p>}
      {!execution && <button type="button" onClick={refresh} disabled={Boolean(pending)}>Réessayer</button>}
    </section>}
    {execution && <>
      <dl className="execution-metrics" aria-label="Progression de l’exécution">
        <div><dt>BPM actuel</dt><dd>{point ? displayDecimal(point.bpm) + ' BPM' : '—'}</dd></div>
        <div><dt>Temps écoulé du point</dt><dd>{point ? displayDecimal(point.elapsedSeconds) + ' s' : '—'}</dd></div>
        <div><dt>Position</dt><dd>{integerFormat.format(position)}</dd><span className="secondary">Points traités</span></div>
      </dl>
      {execution.source === 'IMPORTED' && <p className="secondary execution-point">
        {csvPoint && (!livePoint || csvPoint.indexMesure === livePoint.index)
          ? 'Index d’origine ' + csvPoint.indexMesure + ' · ligne CSV ' + csvPoint.csvLineNumber
          : livePoint ? 'Index d’origine ' + livePoint.index : 'Aucune mesure relue pour le moment.'}
      </p>}
      <section className="panel execution-controls" aria-labelledby="execution-controls-title" aria-busy={readingOrSending}>
        <div className="execution-controls-head">
          <div>
            <h2 id="execution-controls-title">Commandes</h2>
            <p className="execution-state"><span>État</span> <strong className="preparation-chip" role="status">{EXECUTION_STATE_LABELS[state]}</strong></p>
          </div>
          <button type="button" onClick={refresh} disabled={Boolean(pending)}>Actualiser</button>
        </div>
        <div className="execution-actions">
          {EXECUTION_ACTIONS.map(action => {
            const available = action.states.includes(state) && !readingOrSending && !readError
              && (action.code !== 'demarrer' || stream.phase === 'ready')
            return <button key={action.code} type="button"
              className={available && action.code !== 'arreter' ? 'preparation-primary' : undefined}
              disabled={!available} onClick={() => sendCommand(action.code)}>{action.label}</button>
          })}
        </div>
        {readingOrSending && <p className="secondary execution-feedback" role="status">
          {sending ? 'Vérification de la commande…' : 'Actualisation en cours…'}
        </p>}
        {commandError && <p className="auth-message error execution-feedback" role="alert">{commandError}</p>}
        {state === 'RUNNING' && !readError && <p className="secondary execution-feedback">
          {observing ? 'Actualisation REST toutes les secondes.' : 'Actualisation automatique en pause. Cliquez sur Actualiser pour reprendre.'}
        </p>}
      </section>
      <div className="execution-stream-status">
        <p className="secondary" role="status">
          {stream.phase === 'invalid' ? 'Réponse du suivi en direct invalide.'
            : stream.phase === 'denied' ? 'Le serveur a fermé l’accès au suivi.'
            : state === 'STOPPED' ? 'Exécution arrêtée.'
            : state === 'FINISHED' ? 'Exécution terminée.'
            : stream.phase === 'ready' && state === 'PAUSED' ? 'Exécution en pause.'
            : stream.phase === 'ready' ? 'Suivi en direct'
            : stream.phase === 'connecting' ? 'Connexion au suivi en direct…'
              : stream.phase === 'catching-up' ? 'Récupération des mesures…' : 'Connexion au suivi interrompue.'}
        </p>
        {(stream.phase === 'disconnected' || stream.phase === 'invalid' || stream.phase === 'denied')
          && <button type="button" onClick={stream.reconnect}>Reconnecter le suivi</button>}
      </div>
      {stream.missing && <p className="secondary" role="status">Certaines positions historiques n’ont aucune mesure enregistrée.</p>}
      <ExecutionChart points={stream.points} />
      {!readError && stream.phase !== 'denied' && <ExecutionSurveillance client={client} id={id}
        seanceId={execution.seanceId} source={execution.source} position={position} />}
      {!readError && <ExecutionAnalysis client={client} id={id} seanceId={execution.seanceId} source={execution.source} />}
    </>}
  </div>
}

export default function ExecutionPage() {
  const { executionId } = useParams()
  const { client, user } = useAuth()
  const id = parseExecutionId(executionId)
  return id === null ? <ExecutionLookup key={executionId ?? 'lookup'} client={client} invalidRoute={executionId !== undefined} />
    : <ExecutionDetails key={user.id + ':' + id} client={client} ownerId={user.id} id={id} />
}
