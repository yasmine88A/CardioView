import Papa from 'papaparse'

export const MAX_FILE_BYTES = 10 * 1024 * 1024
export const MAX_DATA_ROWS = 100_000
const MAX_COLUMNS = 256
const MISSING = new Set(['', 'nan', 'na', 'n/a', 'null'])
const DECIMAL = /^[+-]?(?:[0-9]+(?:\.[0-9]*)?|\.[0-9]+)(?:[eE][+-]?[0-9]+)?$/

export function parseCsvText(input) {
  const text = input.replace(/^\uFEFF/, '')
  if (!text.trim()) throw new Error('Le fichier CSV est vide.')
  const parsed = Papa.parse(text, { delimiter: ',', header: false, dynamicTyping: false, skipEmptyLines: false })
  if (parsed.errors.length) throw new Error('Le CSV est illisible : vérifiez les guillemets et les champs cités.')
  const records = parsed.data
  // Papa conserve un enregistrement vide après le dernier séparateur de ligne.
  // Retirer seulement celui-ci ; les vraies lignes vides restent dans l'aperçu.
  const last = records.at(-1)
  if (/[\r\n]$/.test(text) && last?.length === 1 && last[0] === '') records.pop()
  const rawHeaders = records.shift() || []
  const headers = rawHeaders.map(value => value.trim())
  if (headers.length < 2) throw new Error('Deux colonnes au minimum sont nécessaires. Le séparateur attendu est la virgule.')
  if (headers.length > MAX_COLUMNS) throw new Error(`L’aperçu est limité à ${MAX_COLUMNS} colonnes.`)
  if (headers.some(name => !name)) throw new Error('Une colonne du CSV ne possède pas de nom.')
  if (new Set(headers).size !== headers.length) throw new Error('Des noms de colonnes sont présents plusieurs fois.')
  if (!records.length) throw new Error('Le CSV contient un en-tête, mais aucune donnée.')
  if (records.length > MAX_DATA_ROWS) throw new Error('Le CSV dépasse la limite de 100 000 lignes de données.')
  return {
    headers, rawHeaders, rows: records, rowCount: records.length,
    widthProblems: records.filter(row => row.length !== headers.length).length,
    defaultTime: headers.includes('Time [s]') ? 'Time [s]' : '',
    defaultHr: headers.includes('HR') ? 'HR' : '',
  }
}

export async function readCsvFile(file, cryptoApi = globalThis.crypto) {
  if (!file || !file.name.toLowerCase().endsWith('.csv')) throw new Error('Choisissez un fichier portant l’extension .csv.')
  if (file.size > MAX_FILE_BYTES) throw new Error('Le fichier dépasse la limite de 10 Mio.')
  const bytes = await file.arrayBuffer()
  if (bytes.byteLength > MAX_FILE_BYTES) throw new Error('Le fichier dépasse la limite de 10 Mio.')
  let text
  try { text = new TextDecoder('utf-8', { fatal: true }).decode(bytes) }
  catch { throw new Error('Le fichier doit être encodé en UTF-8.') }
  const csv = parseCsvText(text)
  if (!cryptoApi?.subtle) throw new Error('Le calcul de l’empreinte nécessite une ouverture sur localhost ou une connexion HTTPS.')
  const digest = await cryptoApi.subtle.digest('SHA-256', bytes)
  const sha256 = Array.from(new Uint8Array(digest), value => value.toString(16).padStart(2, '0')).join('')
  return { ...csv, name: file.name, size: bytes.byteLength, sha256 }
}

export function mappingState(csv, time, hr) {
  const valid = Boolean(csv && time && hr && time !== hr && csv.headers.includes(time) && csv.headers.includes(hr)
    && !['PULSE', 'PR'].includes(hr.toUpperCase()))
  return { valid, backendCompatible: valid && time === 'Time [s]' && hr === 'HR' }
}

export function describeCell(value) {
  if (value === undefined || MISSING.has(value.trim().toLowerCase())) return { text: 'Manquante', warning: true }
  const trimmed = value.trim()
  return { text: value, warning: !DECIMAL.test(trimmed) || !Number.isFinite(Number(trimmed)) }
}

export function previewRows(csv, time, hr, limit = 5) {
  if (!mappingState(csv, time, hr).valid) return []
  const ti = csv.headers.indexOf(time)
  const hi = csv.headers.indexOf(hr)
  return csv.rows.slice(0, limit).map((row, index) => ({
    index, time: describeCell(row[ti]), hr: describeCell(row[hi]),
    incomplete: row.length !== csv.headers.length,
  }))
}
