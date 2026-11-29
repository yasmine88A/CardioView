import { MAX_FILE_BYTES } from './csvPreview.js'

function object(value) { return value !== null && typeof value === 'object' && !Array.isArray(value) }
function count(value) { return Number.isSafeInteger(value) && value >= 0 }
function line(value) { return value === null || (Number.isSafeInteger(value) && value >= 1) }
function problem() { throw new Error('Le JSON ne contient pas un bilan CardioView cohérent.') }

function validateIssue(issue) {
  if (!object(issue) || typeof issue.code !== 'string' || !/^[A-Z][A-Z0-9_]{0,63}$/.test(issue.code)
    || typeof issue.message !== 'string' || !line(issue.line) || !line(issue.relatedLine)
    || !(issue.column === null || typeof issue.column === 'string')) problem()
}

export function parseBackendReport(text, csv) {
  let document
  try { document = JSON.parse(text.replace(/^\uFEFF/, '')) }
  catch { throw new Error('Le fichier choisi n’est pas un JSON lisible.') }
  if (!object(document)) problem()
  const receipt = Object.hasOwn(document, 'validation') ? document : null
  const report = receipt ? receipt.validation : document
  if (!object(report) || typeof report.canProceed !== 'boolean' || typeof report.allRowsRead !== 'boolean'
    || ![report.rowsRead, report.rowsAccepted, report.rowsRejected].every(count)
    || report.rowsRead !== report.rowsAccepted + report.rowsRejected
    || !Array.isArray(report.columns) || !report.columns.every(name => typeof name === 'string')
    || !Array.isArray(report.blockingErrors) || !Array.isArray(report.rejectedRows) || !Array.isArray(report.warnings)
    || report.rejectedRows.length !== report.rowsRejected) problem()
  if (report.canProceed && (!report.allRowsRead || report.blockingErrors.length || report.rowsAccepted === 0)) problem()
  report.blockingErrors.forEach(validateIssue)
  report.warnings.forEach(validateIssue)
  for (const rejected of report.rejectedRows) {
    if (!object(rejected) || !Number.isSafeInteger(rejected.line) || rejected.line < 1
      || !Array.isArray(rejected.reasons) || !rejected.reasons.length) problem()
    rejected.reasons.forEach(validateIssue)
  }
  if (new Set(report.rejectedRows.map(row => row.line)).size !== report.rejectedRows.length) problem()
  let linked = false
  if (receipt) {
    if (!['IMPORTED', 'ALREADY_IMPORTED', 'REJECTED'].includes(receipt.status)
      || typeof receipt.fileName !== 'string' || !count(receipt.rowsInserted)) problem()
    if (receipt.status === 'REJECTED') {
      if (report.canProceed || receipt.seanceId !== null || receipt.rowsInserted !== 0) problem()
    } else {
      if (!report.canProceed || !Number.isSafeInteger(receipt.seanceId) || receipt.seanceId < 1
        || !Number.isSafeInteger(receipt.createurId) || receipt.createurId < 1) problem()
      if (receipt.status === 'IMPORTED' && receipt.rowsInserted !== report.rowsAccepted) problem()
      if (receipt.status === 'ALREADY_IMPORTED' && receipt.rowsInserted !== 0) problem()
    }
    if (receipt.sha256 !== null) {
      if (typeof receipt.sha256 !== 'string' || !/^[a-f0-9]{64}$/.test(receipt.sha256)) problem()
      if (!csv || receipt.sha256 !== csv.sha256) throw new Error('L’empreinte de ce rapport ne correspond pas au CSV sélectionné.')
      if (!report.allRowsRead || report.rowsRead !== csv.rowCount || report.columns.length !== csv.headers.length
        || !report.columns.every((name, index) => name === csv.headers[index])) {
        throw new Error('Le contenu du bilan ne correspond pas au CSV sélectionné.')
      }
      linked = true
    } else if (receipt.status !== 'REJECTED') problem()
  }
  return { report, receipt, linked }
}

export async function readBackendReport(file, csv) {
  if (!file || !file.name.toLowerCase().endsWith('.json')) throw new Error('Choisissez un bilan au format .json.')
  if (file.size > MAX_FILE_BYTES) throw new Error('Le rapport dépasse la limite de 10 Mio.')
  const bytes = await file.arrayBuffer()
  if (bytes.byteLength > MAX_FILE_BYTES) throw new Error('Le rapport dépasse la limite de 10 Mio.')
  let text
  try { text = new TextDecoder('utf-8', { fatal: true }).decode(bytes) }
  catch { throw new Error('Le rapport JSON doit être encodé en UTF-8.') }
  return { ...parseBackendReport(text, csv), name: file.name }
}
