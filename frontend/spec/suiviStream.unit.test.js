import assert from 'node:assert/strict'
import test from 'node:test'
import { isSuiviPoint, mergeSuiviPoints, readSuiviPage, suiviUrl } from '../src/lib/suiviStream.js'

test('WebSocket utilise la même origine, y compris WSS sur HTTPS', () => {
  assert.equal(suiviUrl(12, 'http://localhost:5190'), 'ws://localhost:5190/ws/suivi?executionId=12')
  assert.equal(suiviUrl(12, 'https://cardioview.example'), 'wss://cardioview.example/ws/suivi?executionId=12')
})

test('un point appartient à la bonne exécution et à sa source', () => {
  const point = { executionId: 1, position: 1, index: 6, elapsedSeconds: 0, bpm: 78.9, source: 'IMPORTED' }
  assert.equal(isSuiviPoint(point, 1, 'IMPORTED'), true)
  assert.equal(isSuiviPoint({ ...point, bpm: '78.9' }, 1, 'IMPORTED'), false)
  assert.equal(isSuiviPoint(point, 1, 'SIMULATED'), false)
  assert.equal(isSuiviPoint(point, 2, 'IMPORTED'), false)
})

test('une page REST refuse une position répétée ou une réponse d’une autre exécution', async () => {
  const page = { executionId: 5, source: 'SIMULATED', etat: 'RUNNING', positionCourante: 2, nextPosition: 2,
    points: [{ position: 1, index: 0, elapsedSeconds: 1, bpm: 73 }, { position: 1, index: 1, elapsedSeconds: 2, bpm: 75 }] }
  const context = { id: 5, source: 'SIMULATED', afterPosition: 0 }
  await assert.rejects(readSuiviPage({ request: async () => page }, context), { code: 'INVALID_RESPONSE' })
  await assert.rejects(readSuiviPage({ request: async () => ({ ...page, executionId: 6, points: [] }) }, context),
    { code: 'INVALID_RESPONSE' })
})

test('les positions sont uniques et ordonnées malgré les index CSV discontinus', () => {
  const first = { position: 1, index: 3, bpm: 72 }
  const second = { position: 2, index: 8, bpm: 75 }
  const third = { position: 3, index: 10, bpm: 73 }
  assert.deepEqual(mergeSuiviPoints([third], [second, first, { ...first, bpm: 80 }, third]), [first, second, third])
})
