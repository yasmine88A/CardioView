import { useEffect, useRef, useState } from 'react'
import { useAuth } from '../auth/AuthProvider.jsx'
import { importErrorMessage, submitCsvImport } from '../lib/csvImport.js'
import { mappingState, previewRows, readCsvFile } from '../lib/csvPreview.js'
import { readBackendReport } from '../lib/backendReport.js'
import ImportReportPanel from '../components/ImportReportPanel.jsx'

function UploadIcon() {
  return <svg viewBox="0 0 32 38" fill="none" aria-hidden="true"><path d="M7 1h13l10 10v25H2V6a5 5 0 0 1 5-5Z" stroke="currentColor" strokeWidth="1.5"/><path d="M20 1v10h10" stroke="currentColor" strokeWidth="1.5"/><rect x="1" y="21" width="25" height="12" rx="2" fill="currentColor"/><text x="4.8" y="29.7" fill="white" fontSize="8" fontWeight="700">CSV</text></svg>
}

export default function ImportPage() {
  const { client } = useAuth()
  const sourceFile = useRef(null)
  const uploadLock = useRef(null)
  const [uploading, setUploading] = useState(false)
  const csvInput = useRef(null)
  const reportInput = useRef(null)
  const csvSequence = useRef(0)
  const reportSequence = useRef(0)
  const [csv, setCsv] = useState(null)
  const [time, setTime] = useState('')
  const [hr, setHr] = useState('')
  const [busy, setBusy] = useState(false)
  const [reportBusy, setReportBusy] = useState(false)
  const [error, setError] = useState('')
  const [reportError, setReportError] = useState('')
  const [report, setReport] = useState(null)
  const [dragging, setDragging] = useState(false)
  const [health, setHealth] = useState('checking')

  useEffect(() => {
    const controller = new AbortController()
    client.request('/actuator/health', { signal: controller.signal })
      .then(body => { if (!controller.signal.aborted) setHealth(body.status === 'UP' ? 'up' : 'down') })
      .catch(() => { if (!controller.signal.aborted) setHealth('down') })
    return () => controller.abort()
  }, [client])

  useEffect(() => () => {
    csvSequence.current += 1
    reportSequence.current += 1
    uploadLock.current?.abort()
  }, [])

  function clearReport() {
    reportSequence.current += 1
    setReport(null)
    setReportError('')
    setReportBusy(false)
  }

  async function chooseCsv(files) {
    if (uploadLock.current) return
    sourceFile.current = null
    const sequence = ++csvSequence.current
    clearReport()
    setCsv(null); setTime(''); setHr(''); setError(''); setDragging(false)
    if (!files?.length) { setBusy(false); return }
    if (files.length !== 1) { setBusy(false); setError('Choisissez un seul fichier CSV à la fois.'); return }
    // FileList est vivant : input.value = '' le vide avant la fin de la lecture.
    const originalFile = files[0]
    setBusy(true)
    try {
      const selected = await readCsvFile(originalFile)
      if (sequence !== csvSequence.current) return
      sourceFile.current = originalFile
      setCsv(selected); setTime(selected.defaultTime); setHr(selected.defaultHr)
    } catch (problem) { if (sequence === csvSequence.current) setError(problem.message) }
    finally { if (sequence === csvSequence.current) setBusy(false) }
  }

  function changeMapping(setter, value) { if (uploadLock.current) return; clearReport(); setter(value) }

  async function chooseReport(file) {
    if (!file || !csv || uploadLock.current) return
    const sequence = ++reportSequence.current
    setReport(null); setReportError(''); setReportBusy(true)
    try {
      const loaded = await readBackendReport(file, csv)
      if (sequence === reportSequence.current) setReport({ ...loaded, origin: 'history' })
    } catch (problem) { if (sequence === reportSequence.current) setReportError(problem.message) }
    finally { if (sequence === reportSequence.current) setReportBusy(false) }
  }

  async function submit(event) {
    event.preventDefault()
    if (uploadLock.current || busy || !sourceFile.current || !mappingState(csv, time, hr).backendCompatible) return
    const controller = new AbortController()
    uploadLock.current = controller // Verrou synchrone, avant le premier await.
    clearReport()
    const sequence = reportSequence.current
    const fileSequence = csvSequence.current
    setUploading(true)
    try {
      const result = await submitCsvImport(sourceFile.current, csv, (path, options) => client.request(path, options), { signal: controller.signal })
      if (!controller.signal.aborted && sequence === reportSequence.current && fileSequence === csvSequence.current) setReport(result)
    } catch (problem) {
      if (!controller.signal.aborted && sequence === reportSequence.current && fileSequence === csvSequence.current) setReportError(importErrorMessage(problem))
    } finally {
      if (uploadLock.current === controller) uploadLock.current = null
      if (!controller.signal.aborted) setUploading(false)
    }
  }

  const mapping = mappingState(csv, time, hr)
  const preview = previewRows(csv, time, hr)

  return <div className="import-page">
    <div className="import-intro"><div><h1>Importer des mesures</h1><p>Choisissez votre CSV et associez les colonnes de temps et de fréquence cardiaque.</p></div><span className={`backend-label ${health}`} role="status">{health === 'up' ? 'Backend disponible' : health === 'checking' ? 'Connexion en cours…' : 'Backend indisponible'}</span></div>
    <p className="api-notice" id="api-import-notice"><span aria-hidden="true">i</span><span><strong>Import sécurisé.</strong> Le fichier original sera validé et enregistré par le backend après votre clic. Colonnes requises : Time [s] et HR.</span></p>
    <div className="import-grid">
      <form className="panel import-form" aria-labelledby="file-title" onSubmit={submit} aria-busy={uploading}>
        <h2 id="file-title">Fichier et colonnes</h2>
        <input ref={csvInput} className="visually-hidden" id="csv-file" type="file" disabled={uploading} accept=".csv,text/csv" aria-label="Fichier CSV" onChange={e => { chooseCsv(e.target.files); e.target.value = '' }} />
        <div className={`file-dropzone ${dragging ? 'dragging' : ''}`} onDragOver={e => { e.preventDefault(); if (!uploadLock.current) setDragging(true) }} onDragLeave={() => setDragging(false)} onDrop={e => { e.preventDefault(); chooseCsv(e.dataTransfer.files) }}>
          <UploadIcon />
          <strong className="file-name">{busy ? 'Lecture du fichier…' : csv ? csv.name : 'Déposez votre fichier CSV'}</strong>
          <span>{csv ? `${csv.rowCount.toLocaleString('fr-FR')} lignes détectées · ${csv.size < 1024 ? `${csv.size} octets` : `${(csv.size / 1024).toLocaleString('fr-FR', { maximumFractionDigits: 1 })} Kio`}` : 'ou sélectionnez-le sur votre ordinateur'}</span>
          <button type="button" disabled={uploading} onClick={() => csvInput.current.click()}>{csv ? 'Changer de fichier' : 'Choisir un fichier'}</button>
        </div>
        <p className="field-help">CSV UTF-8, séparateur virgule · 10 Mio maximum</p>
        {error && <p className="notice error" role="alert">{error}</p>}
        <div className="mapping-field"><label htmlFor="time-column">Colonne du temps</label><select id="time-column" value={time} disabled={!csv || busy || uploading} onChange={e => changeMapping(setTime, e.target.value)}><option value="">Choisir une colonne</option>{csv?.headers.map((name, index) => <option key={index} value={name}>{name}</option>)}</select></div>
        <div className="mapping-field"><label htmlFor="hr-column">Colonne cardiaque HR</label><select id="hr-column" value={hr} disabled={!csv || busy || uploading} onChange={e => changeMapping(setHr, e.target.value)}><option value="">Choisir une colonne</option>{csv?.headers.map((name, index) => <option key={index} value={name} disabled={['PULSE', 'PR'].includes(name.toUpperCase())}>{name}{['PULSE', 'PR'].includes(name.toUpperCase()) ? ' — distincte de HR' : ''}</option>)}</select></div>
        {csv && !mapping.valid && <p className="field-warning" role="status">Associez deux colonnes distinctes. HR ne peut pas être remplacée par PULSE ou PR.</p>}
        {mapping.valid && !mapping.backendCompatible && <p className="field-warning">Cette association sert à l’aperçu. Le validateur actuel attend les colonnes « Time [s] » et « HR ».</p>}
        <button className="primary-button" type="submit" disabled={!csv || busy || uploading || !mapping.backendCompatible} aria-describedby="api-import-notice">{uploading ? "Importation en cours…" : "Vérifier et importer"}</button>
        <p className="field-help">La validation serveur décide des lignes conservées. Un fichier bloqué ne crée aucune séance partielle.</p>
      </form>
      <section className="panel import-report" aria-labelledby="report-title">
        <div className="panel-title-row"><h2 id="report-title">Bilan de validation</h2><span className="small-tag">{report?.origin === 'server' ? 'Réponse serveur' : report ? 'Bilan JSON historique' : 'En attente'}</span></div>
        <input ref={reportInput} className="visually-hidden" type="file" accept=".json,application/json" aria-label="Bilan JSON du backend" onChange={e => { chooseReport(e.target.files[0]); e.target.value = '' }} />
        {uploading && <p role="status">Envoi et validation en cours. Ne renvoyez pas le fichier.</p>}
        <ImportReportPanel key={report ? `${report.origin}-${report.name}-${csv?.sha256}` : 'empty'} value={report} />
        {reportError && <p className="notice error" role="alert">{reportError}</p>}
        <button className="load-report-button" type="button" disabled={!csv || busy || reportBusy || uploading} onClick={() => reportInput.current.click()}>{reportBusy ? 'Lecture du bilan…' : 'Lire un bilan JSON historique'}</button>
        <p className="field-help">Reçus C3-07 et bilans C3-06. Un reçu avec SHA-256 doit correspondre au CSV sélectionné.</p>
      </section>
    </div>
    <section className="panel import-preview" aria-labelledby="preview-title">
      <div className="panel-title-row"><h2 id="preview-title">Aperçu des mesures</h2>{csv && <span className="secondary">{Math.min(5, csv.rowCount)} premières lignes sur {csv.rowCount.toLocaleString('fr-FR')}</span>}</div>
      {preview.length ? <div className="preview-table-scroll"><table><thead><tr><th scope="col">Point source</th><th scope="col">Temps écoulé (s)</th><th scope="col">Fréquence HR (bpm)</th></tr></thead><tbody>{preview.map(row => <tr key={row.index}><th scope="row">{row.index}</th><td><span className={row.time.warning ? 'cell-warning' : ''}>{row.time.text}</span></td><td><span className={row.hr.warning ? 'cell-warning' : ''}>{row.hr.text}</span>{row.incomplete && <span className="row-warning">Colonnes incomplètes</span>}</td></tr>)}</tbody></table></div>
        : <div className="preview-empty">{busy ? 'Lecture du CSV en cours…' : csv ? 'Choisissez les colonnes temporelles et HR pour afficher leur contenu.' : 'L’aperçu utilisera uniquement les valeurs du fichier que vous aurez sélectionné.'}</div>}
      {csv?.widthProblems > 0 && <p className="notice warning">{csv.widthProblems} ligne(s) présentent un nombre de colonnes différent de l’en-tête.</p>}
      <p className="field-help">Valeurs d’origine conservées. Cet aperçu local ne remplace pas la validation du backend.</p>
    </section>
  </div>
}
