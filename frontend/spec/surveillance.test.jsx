import { afterEach, expect, test, vi } from 'vitest'
import { act, cleanup, fireEvent, render, screen } from '@testing-library/react'
import ExecutionSurveillance from '../src/components/ExecutionSurveillance.jsx'
import { ApiError } from '../src/lib/httpClient.js'

const rules = { minBpm: 70, maxBpm: 110, variationBpm: 20, maxIntervalSeconds: 5 }
const context = { id: 9, seanceId: 2, source: 'IMPORTED' }
const base = { executionId: 9, seanceId: 2, source: 'IMPORTED', rules, experimental: true }
const alert = { ...base, position: 2, status: 'ALERTE_POTENTIELLE', elapsedSeconds: 2, bpm: 55,
  reasons: ['BPM_SOUS_LIMITE', 'VARIATION_BRUSQUE'],
  variation: { previousElapsedSeconds: 1, previousBpm: 82, differenceBpm: 27, intervalSeconds: 1 } }
const normal = { ...base, position: 3, status: 'NORMAL', elapsedSeconds: 3, bpm: 84, reasons: [],
  variation: { previousElapsedSeconds: 2, previousBpm: 80, differenceBpm: 4, intervalSeconds: 1 } }
const missing = { ...base, position: 3, status: 'NON_EVALUABLE', elapsedSeconds: null, bpm: null,
  reasons: ['MESURE_MANQUANTE'], variation: null }

afterEach(() => { cleanup(); vi.useRealTimers() })

test('affiche le BPM, les règles déclenchées, le temps et la provenance', async () => {
  const client = { request: vi.fn().mockResolvedValue(alert) }
  render(<ExecutionSurveillance client={client} {...context} position={2} />)
  expect(await screen.findByText('Alerte potentielle')).toBeTruthy()
  expect(screen.getByText('55 BPM')).toBeTruthy()
  expect(screen.getByText('2 s')).toBeTruthy()
  expect(screen.getByText('Importée')).toBeTruthy()
  expect(screen.getByText(/Seuil bas.*inférieur à 70/)).toBeTruthy()
  expect(screen.getByText(/Variation brusque.*27 BPM en 1 s/)).toBeTruthy()
  expect(screen.getByText(/sans diagnostic médical/)).toBeTruthy()
  expect(client.request.mock.calls[0][0]).toBe('/executions/9/surveillance')
  expect(client.request.mock.calls[0][1].method).toBeUndefined()
})

test('ne répète pas une lecture à position identique et remplace l’alerte par le retour normal', async () => {
  vi.useFakeTimers()
  vi.spyOn(document, 'hidden', 'get').mockReturnValue(false)
  const client = { request: vi.fn().mockResolvedValueOnce(alert).mockResolvedValueOnce(normal) }
  const { rerender } = render(<ExecutionSurveillance client={client} {...context} position={2} />)
  await act(async () => {})
  expect(screen.getByText('Alerte potentielle')).toBeTruthy()
  await act(async () => { await vi.advanceTimersByTimeAsync(3000) })
  expect(client.request).toHaveBeenCalledTimes(1)
  rerender(<ExecutionSurveillance client={client} {...context} position={3} />)
  await act(async () => { await vi.advanceTimersByTimeAsync(1000) })
  expect(screen.getByText('Normal')).toBeTruthy()
  expect(screen.queryByText('Alerte potentielle')).toBeNull()
  expect(client.request).toHaveBeenCalledTimes(2)
})

test('montre la mesure manquante sans l’interpréter comme un BPM à zéro', async () => {
  const client = { request: vi.fn().mockResolvedValue(missing) }
  render(<ExecutionSurveillance client={client} {...context} position={3} />)
  expect(await screen.findByText('Non évaluable')).toBeTruthy()
  expect(screen.getByText(/mesure de cette position est manquante/)).toBeTruthy()
  expect(screen.getAllByText('—')).toHaveLength(2)
})

test.each([
  { executionId: 33 }, { seanceId: 42 }, { source: 'SIMULATED' }, { position: 1 },
  { reasons: ['BPM_SOUS_LIMITE', 'BPM_SOUS_LIMITE'] },
])('rejette une réponse incohérente sans montrer d’alerte %j', async invalid => {
  const client = { request: vi.fn().mockResolvedValue({ ...alert, ...invalid }) }
  render(<ExecutionSurveillance client={client} {...context} position={2} />)
  expect((await screen.findByRole('alert')).textContent).toMatch(/réponse du serveur est inattendue/)
  expect(screen.queryByText('Alerte potentielle')).toBeNull()
})

test('présente le refus d’accès et peut relire le serveur sur demande', async () => {
  const client = { request: vi.fn().mockRejectedValueOnce(new ApiError(403, 'ACCESS_DENIED')).mockResolvedValueOnce(missing) }
  render(<ExecutionSurveillance client={client} {...context} position={3} />)
  expect((await screen.findByRole('alert')).textContent).toMatch(/exécution est inaccessible/)
  fireEvent.click(screen.getByRole('button', { name: 'Réessayer la surveillance' }))
  expect(await screen.findByText('Non évaluable')).toBeTruthy()
})

test('annule la surveillance à la fermeture de la page', () => {
  const client = { request: vi.fn().mockImplementation(() => new Promise(() => {})) }
  const { unmount } = render(<ExecutionSurveillance client={client} {...context} position={2} />)
  unmount()
  expect(client.request.mock.calls[0][1].signal.aborted).toBe(true)
})
