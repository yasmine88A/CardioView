import { useState } from 'react'
import { Link } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import PreparationResult from '../components/PreparationResult.jsx'
import { prepareSimulation, SCENARIO_LABELS, simulationPayload } from '../lib/seanceApi.js'
import { usePreparation } from '../lib/usePreparation.js'

const empty = { dureeSecondes: '', intervalleSecondes: '', scenario: 'STABLE', bpmInitial: '', graine: '' }

export default function SimulationPage() {
  const { client } = useAuth()
  const preparation = usePreparation()
  const [values, setValues] = useState(empty)
  const [validation, setValidation] = useState('')

  function edit(event) {
    const { name, value } = event.target
    setValues(current => ({ ...current, [name]: value }))
    setValidation('')
    preparation.clear()
  }

  function submit(event) {
    event.preventDefault()
    if (preparation.result) return
    let body
    try { body = simulationPayload(values) }
    catch (error) { preparation.clear(); setValidation(error.message); return }
    setValidation('')
    preparation.submit(signal => prepareSimulation(client, body, signal))
  }

  return <div className="seance-workspace">
    <div className="page-intro seance-heading">
      <div><h1>Nouvelle simulation</h1><p className="secondary">Enregistrez les paramètres d’une séance simulée et préparez son exécution.</p></div>
      <Link to="/seances">Retour aux séances</Link>
    </div>
    <form className="panel simulation-form" aria-label="Paramètres de simulation" onSubmit={submit} noValidate aria-busy={preparation.pending}>
      <fieldset disabled={preparation.pending}>
        <legend>Paramètres</legend>
        <div className="simulation-fields">
          <label>Durée (s)<input name="dureeSecondes" inputMode="numeric" required value={values.dureeSecondes} onChange={edit} /></label>
          <label>Cadence (s)<input name="intervalleSecondes" inputMode="numeric" required value={values.intervalleSecondes} onChange={edit} /></label>
          <label>Scénario<select name="scenario" value={values.scenario} onChange={edit}>
            {Object.entries(SCENARIO_LABELS).map(([key, label]) => <option key={key} value={key}>{label}</option>)}
          </select></label>
          <label>BPM initial<input name="bpmInitial" inputMode="decimal" required value={values.bpmInitial} onChange={edit} /></label>
          <label>Graine (facultative)<input name="graine" inputMode="text" maxLength={20} value={values.graine} onChange={edit} /></label>
        </div>
        {(validation || preparation.error) && <p className="auth-message error" role="alert">{validation || preparation.error}</p>}
        <button type="submit" className="preparation-primary" disabled={preparation.pending || Boolean(preparation.result)}>
          {preparation.pending ? 'Préparation en cours…' : 'Préparer la simulation'}
        </button>
      </fieldset>
    </form>
    <PreparationResult result={preparation.result} />
  </div>
}
