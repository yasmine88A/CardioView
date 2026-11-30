import { useState } from 'react'

export default function ImportReportPanel({ value }) {
  const [page, setPage] = useState(0)
  if (!value) return <div className="report-empty"><div className="report-empty-mark" aria-hidden="true">✓</div><h3>Votre bilan apparaîtra ici</h3><p>Choisissez un CSV, puis cliquez sur « Vérifier et importer » pour recevoir le bilan du backend.</p><p className="secondary">Un bilan JSON historique peut aussi être consulté séparément.</p></div>
  const { report, receipt, linked, name } = value
  const server = value.origin === 'server'
  const blocked = !report.canProceed
  const rejected = report.rejectedRows.slice(page * 5, (page + 1) * 5)
  const totalPages = Math.ceil(report.rejectedRows.length / 5)
  const title = server
    ? blocked ? 'Import refusé par le serveur' : receipt.status === 'ALREADY_IMPORTED' ? 'Fichier déjà importé · aucune nouvelle mesure' : 'Import enregistré par le serveur'
    : blocked ? 'Fichier bloqué selon le rapport' : receipt && linked ? 'Import enregistré · rapport existant' : 'Validation selon le rapport'
  return <div className="report-content">
    <div className={`report-heading ${blocked ? 'blocked' : linked ? 'verified' : 'external'}`}><span aria-hidden="true">{blocked ? '!' : '✓'}</span><h3>{title}</h3></div>
    <p className="report-origin">{server ? 'Réponse du backend pour : ' : 'Bilan JSON historique chargé : '}<strong>{name}</strong></p>
    <p className={`report-binding ${linked ? 'verified' : 'external'}`}>{linked ? 'L’empreinte SHA-256 concorde avec le CSV sélectionné.' : server ? 'Validation reçue pour le fichier envoyé ; aucune empreinte d’import pour ce fichier bloqué.' : 'Empreinte absente : le lien de ce rapport avec le CSV sélectionné n’est pas vérifiable.'}</p>
    <div className="report-stats">
      <div><strong>{report.rowsRead.toLocaleString('fr-FR')}</strong><span>lignes lues</span></div>
      <div><strong>{report.rowsAccepted.toLocaleString('fr-FR')}</strong><span>lignes valides</span></div>
      <div><strong>{report.rowsRejected.toLocaleString('fr-FR')}</strong><span>lignes rejetées</span></div>
    </div>
    {!report.allRowsRead && <p className="notice warning">Lecture interrompue : les compteurs couvrent seulement la partie examinée du fichier.</p>}
    {blocked && <p className="secondary">Les candidates comptées ne permettent pas un import : le fichier entier est bloqué.</p>}
    {receipt?.seanceId && linked && <p className="session-reference">Séance indiquée dans ce reçu : <strong>{receipt.seanceId}</strong>{receipt.status === 'ALREADY_IMPORTED' ? ' · réimport sans nouvelle mesure' : ` · ${receipt.rowsInserted.toLocaleString('fr-FR')} mesures enregistrées`}</p>}
    {report.blockingErrors.length > 0 && <section className="issue-section"><h3>Erreurs bloquantes</h3><ul>{report.blockingErrors.map((issue, i) => <li key={i}>{issue.line ? `Ligne ${issue.line} · ` : ''}{issue.column ? `${issue.column} : ` : ''}{issue.message}</li>)}</ul></section>}
    {report.rejectedRows.length > 0 && <section className="issue-section"><h3>Motifs de rejet</h3><ul>{rejected.map(row => <li key={row.line}><strong>Ligne {row.line}</strong><ul>{row.reasons.map((issue, i) => <li key={i}>{issue.column ? `${issue.column} : ` : ''}{issue.message}</li>)}</ul></li>)}</ul>
      {totalPages > 1 && <div className="report-pagination"><button type="button" onClick={() => setPage(p => p - 1)} disabled={page === 0}>Précédents</button><span>{page + 1} / {totalPages}</span><button type="button" onClick={() => setPage(p => p + 1)} disabled={page + 1 >= totalPages}>Suivants</button></div>}
    </section>}
    {report.warnings.length > 0 && <section className="issue-section"><h3>Avertissements ({report.warnings.length})</h3><ul>{report.warnings.slice(0, 5).map((issue, i) => <li key={i}>{issue.line ? `Ligne ${issue.line} · ` : ''}{issue.message}</li>)}</ul>{report.warnings.length > 5 && <p className="secondary">Les cinq premiers avertissements sont affichés ; le rapport JSON contient la liste complète.</p>}</section>}
    <p className="report-disclaimer">{server ? 'Bilan renvoyé par le backend pour cet envoi. Les lignes valides ne sont enregistrées que si le fichier est importable.' : 'Consultation d’un bilan JSON historique. Sa lecture ne déclenche aucun envoi ni aucune insertion.'}</p>
  </div>
}
