import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { webcrypto } from 'node:crypto'
import { parseCsvText, readCsvFile, mappingState, previewRows, describeCell, MAX_FILE_BYTES, MAX_DATA_ROWS } from '../src/lib/csvPreview.js'
import { parseBackendReport, readBackendReport } from '../src/lib/backendReport.js'

const rootFile = path => readFile(new URL(`../../${path}`, import.meta.url), 'utf8')
const mixed = await rootFile('docs/validation/c3-06-mixed.json')
const blocked = await rootFile('docs/imports/c3-07-blocked.json')
const imported = await rootFile('docs/imports/c3-07-bidmc01.json')
const reimported = await rootFile('docs/imports/c3-07-reimport.json')
const receipt = JSON.parse(imported)
// Les bilans viennent des commandes Java exécutées en C3-06/C3-07.
// Les petits CSV littéraux ci-dessous sont des cas construits pour les tests.
const file = (name, text) => {
  const bytes = typeof text === 'string' ? new TextEncoder().encode(text) : text
  return { name, size: bytes.byteLength, arrayBuffer: async () => bytes.buffer.slice(bytes.byteOffset, bytes.byteOffset + bytes.byteLength) }
}
const csvForReceipt = { sha256: receipt.sha256, rowCount: receipt.validation.rowsRead, headers: receipt.validation.columns }
const alterReceipt = change => { const copy = structuredClone(receipt); change(copy); return JSON.stringify(copy) }

test('CSV cité, BOM et CRLF : champs et noms normalisés, HR distincte de PULSE', () => {
  const csv = parseCsvText('\uFEFF"Time [s]", HR,PULSE,Commentaire\r\n0,94,93,"a,b"\r\n1,94,94,"deux\r\nlignes"\r\n')
  assert.deepEqual(csv.headers, ['Time [s]', 'HR', 'PULSE', 'Commentaire'])
  assert.equal(csv.rawHeaders[1], ' HR')
  assert.equal(csv.rowCount, 2)
  assert.equal(csv.rows[0][3], 'a,b')
  assert.equal(csv.rows[1][3], 'deux\r\nlignes')
  assert.equal(csv.defaultTime, 'Time [s]')
  assert.equal(csv.defaultHr, 'HR')
  assert.equal(previewRows(csv, 'Time [s]', 'HR')[0].hr.text, '94')
})
test('les décimales originales ne sont ni arrondies ni réécrites', () => {
  const csv = parseCsvText('Time [s],HR\n000.00,94.000000000000000001\n1e0, 9.40e1 ')
  assert.deepEqual(previewRows(csv, 'Time [s]', 'HR').map(row => [row.time.text, row.hr.text]), [['000.00', '94.000000000000000001'], ['1e0', ' 9.40e1 ']])
})
test('la fin de ligne terminale est retirée, une vraie ligne vide est conservée', () => {
  assert.equal(parseCsvText('Time [s],HR\n0,94\n').rowCount, 1)
  const csv = parseCsvText('Time [s],HR\n0,94\n\n')
  assert.equal(csv.rowCount, 2)
  assert.equal(csv.widthProblems, 1)
  assert.equal(previewRows(csv, 'Time [s]', 'HR')[1].hr.text, 'Manquante')
})
test('le nombre de champs incorrect reste visible au lieu de supprimer la ligne', () => {
  const csv = parseCsvText('Time [s],HR\n0\n1,93,extra')
  assert.equal(csv.widthProblems, 2)
  assert.equal(csv.rowCount, 2)
  assert.ok(previewRows(csv, 'Time [s]', 'HR').every(row => row.incomplete))
})
test('colonnes manquantes : aucun remplacement de HR par PULSE ou PR', () => {
  const csv = parseCsvText('Time [s],PULSE,PR\n0,94,93')
  assert.equal(csv.defaultHr, '')
  assert.equal(mappingState(csv, 'Time [s]', 'PULSE').valid, false)
  assert.equal(mappingState(csv, 'Time [s]', 'PR').valid, false)
})
test('une association alternative permet seulement l’aperçu', () => {
  const csv = parseCsvText('seconds,heart\n0,94')
  assert.deepEqual(mappingState(csv, 'seconds', 'heart'), { valid: true, backendCompatible: false })
  assert.equal(previewRows(csv, 'seconds', 'heart')[0].hr.text, '94')
  assert.equal(mappingState(csv, 'seconds', 'seconds').valid, false)
  assert.equal(mappingState(csv, 'seconds', 'absente').valid, false)
  assert.deepEqual(previewRows(csv, '', ''), [])
})
test('valeurs absentes et non numériques signalées sans interpolation', () => {
  for (const value of [undefined, '', ' NA ', 'NaN', 'null', 'N/A']) assert.deepEqual(describeCell(value), { text: 'Manquante', warning: true })
  for (const value of ['abc', 'Infinity', '1e999', '0x10', '94,5']) assert.deepEqual(describeCell(value), { text: value, warning: true })
  assert.deepEqual(describeCell('0'), { text: '0', warning: false })
})
test('l’aperçu est limité aux cinq premières lignes réelles', () => {
  const csv = parseCsvText('Time [s],HR\n' + Array.from({ length: 8 }, (_, i) => `${i},${90 + i}`).join('\n'))
  assert.equal(previewRows(csv, 'Time [s]', 'HR').length, 5)
  assert.equal(csv.rowCount, 8)
})
for (const [label, content] of [
  ['vide', ' \n'], ['sans données', 'Time [s],HR\n'], ['séparateur point-virgule', 'Time [s];HR\n0;94'],
  ['nom vide', 'Time [s],\n0,94'], ['doublon de noms', 'HR, HR\n0,94'], ['guillemets incomplets', 'Time [s],HR\n0,"94'],
]) test(`CSV refusé : ${label}`, () => assert.throws(() => parseCsvText(content)))
test('limites de lignes et de colonnes contrôlées avant l’aperçu', () => {
  assert.throws(() => parseCsvText('Time [s],HR\n' + '0,94\n'.repeat(MAX_DATA_ROWS + 1)), /100 000/)
  assert.throws(() => parseCsvText(Array.from({ length: 257 }, (_, i) => `col${i}`).join(',') + '\n0,94'), /256/)
})
test('extension, taille et UTF-8 invalide refusés', async () => {
  await assert.rejects(readCsvFile(file('data.txt', 'Time [s],HR\n0,94'), webcrypto), /extension/)
  await assert.rejects(readCsvFile({ name: 'data.csv', size: MAX_FILE_BYTES + 1 }, webcrypto), /10 Mio/)
  await assert.rejects(readCsvFile(file('data.csv', new Uint8Array([0xff, 0xfe])), webcrypto), /UTF-8/)
})
test('une empreinte est calculée sur les octets originaux du fichier', async () => {
  const a = await readCsvFile(file('test.csv', 'Time [s],HR\n0,94\n'), webcrypto)
  const b = await readCsvFile(file('test.csv', '\uFEFFTime [s],HR\n0,94\n'), webcrypto)
  assert.notEqual(a.sha256, b.sha256)
  assert.deepEqual(a.rows, b.rows)
})
test('reçu réel C3-07 : 481 mesures, séance 1 et empreinte concordante', () => {
  const result = parseBackendReport(imported, csvForReceipt)
  assert.equal(result.linked, true)
  assert.equal(result.receipt.seanceId, 1)
  assert.equal(result.receipt.rowsInserted, 481)
  assert.deepEqual([result.report.rowsRead, result.report.rowsAccepted, result.report.rowsRejected], [481, 481, 0])
})
test('reçu réel de réimport : aucune nouvelle insertion', () => {
  const result = parseBackendReport(reimported, csvForReceipt)
  assert.equal(result.linked, true)
  assert.equal(result.receipt.status, 'ALREADY_IMPORTED')
  assert.equal(result.receipt.rowsInserted, 0)
})
test('bilan réel C3-06 : motifs, avertissement et association non vérifiée', () => {
  const result = parseBackendReport(mixed, csvForReceipt)
  assert.equal(result.linked, false)
  assert.equal(result.receipt, null)
  assert.deepEqual(result.report.rejectedRows.map(row => row.reasons[0].code), ['MISSING_VALUE', 'NON_NUMERIC_VALUE', 'DUPLICATE_TIME'])
  assert.equal(result.report.warnings[0].code, 'TIME_GAP')
})
test('reçu réel bloqué : trois candidates ne signifient aucune insertion', () => {
  const result = parseBackendReport(blocked, csvForReceipt)
  assert.equal(result.report.canProceed, false)
  assert.equal(result.report.rowsAccepted, 3)
  assert.equal(result.receipt.rowsInserted, 0)
  assert.equal(result.linked, false)
  assert.equal(result.report.blockingErrors[0].relatedLine, 3)
})
test('rapport d’un autre CSV refusé même si son nom est identique', () => {
  assert.throws(() => parseBackendReport(imported, { ...csvForReceipt, sha256: '0'.repeat(64) }), /empreinte/)
})
test('un reçu sans CSV correspondant est refusé', () => assert.throws(() => parseBackendReport(imported), /empreinte/))
test('reçu avec empreinte concordante mais compte ou colonnes incompatibles refusé', () => {
  assert.throws(() => parseBackendReport(imported, { ...csvForReceipt, rowCount: 480 }), /contenu/)
  assert.throws(() => parseBackendReport(imported, { ...csvForReceipt, headers: ['HR', 'Time [s]'] }), /contenu/)
})
for (const [label, change] of [
  ['somme des compteurs', doc => { doc.validation.rowsRead++ }],
  ['compteur négatif', doc => { doc.validation.rowsRejected = -1 }],
  ['nombre non entier', doc => { doc.rowsInserted = 1.5 }],
  ['insertions incohérentes', doc => { doc.rowsInserted = 0 }],
  ['statut inconnu', doc => { doc.status = 'OK' }],
  ['empreinte absente sur succès', doc => { doc.sha256 = null }],
  ['séance absente sur succès', doc => { doc.seanceId = null }],
  ['lecture incomplète sur succès', doc => { doc.validation.allRowsRead = false }],
  ['rejets manquants', doc => { doc.validation.rowsRejected = 1; doc.validation.rowsAccepted-- }],
  ['erreur bloquante sur succès', doc => { doc.validation.blockingErrors = [{}] }],
]) test(`rapport incohérent refusé : ${label}`, () => assert.throws(() => parseBackendReport(alterReceipt(change), csvForReceipt)))
test('JSON malformé et structures étrangères refusés', () => {
  for (const content of ['{', 'null', '[]', '{}', '{"validation":null}']) assert.throws(() => parseBackendReport(content, csvForReceipt))
})
test('lignes rejetées répétées ou motif sans structure refusés', () => {
  const duplicate = JSON.parse(mixed)
  duplicate.rejectedRows[1].line = duplicate.rejectedRows[0].line
  assert.throws(() => parseBackendReport(JSON.stringify(duplicate)))
  const malformed = JSON.parse(mixed)
  delete malformed.rejectedRows[0].reasons[0].relatedLine
  assert.throws(() => parseBackendReport(JSON.stringify(malformed)))
})
test('lecture du JSON : format et taille contrôlés, nom et reçu conservés', async () => {
  const result = await readBackendReport(file('receipt.json', imported), csvForReceipt)
  assert.equal(result.name, 'receipt.json')
  assert.equal(result.linked, true)
  await assert.rejects(readBackendReport(file('receipt.csv', imported), csvForReceipt), /.json/)
  await assert.rejects(readBackendReport({ name: 'report.json', size: MAX_FILE_BYTES + 1 }, csvForReceipt), /10 Mio/)
  await assert.rejects(readBackendReport(file('report.json', new Uint8Array([0xff])), csvForReceipt), /UTF-8/)
})
test('source BIDMC locale réelle : aperçu HR, 481 lignes et liaison au reçu historique', async context => {
  let bytes
  try { bytes = await readFile(new URL('../../data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv', import.meta.url)) }
  catch (error) { if (error.code === 'ENOENT') { context.skip('CSV brut local absent ; télécharger avec Get-BidmcSample.ps1'); return }; throw error }
  const csv = await readCsvFile(file('bidmc_01_Numerics.csv', bytes), webcrypto)
  assert.equal(csv.sha256, receipt.sha256)
  assert.equal(csv.rowCount, 481)
  assert.deepEqual(previewRows(csv, 'Time [s]', 'HR').map(row => row.hr.text.trim()), ['94', '94', '94', '92', '93'])
  assert.equal(csv.rows[480][0].trim(), '480')
  assert.equal(parseBackendReport(imported, csv).linked, true)
})
