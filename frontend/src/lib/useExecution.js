import { useCallback, useEffect, useRef, useState } from 'react'
import { executionCommandError, executionReadError, readExecution, sendExecutionCommand } from './executionApi.js'

const POLL_INTERVAL_MS = 1000
// Une page laissée ouverte ne doit pas prolonger indéfiniment la session par ses lectures.
const OBSERVATION_MS = 60_000

export function useExecution(client, id, ownerId) {
  const inFlight = useRef(null)
  const confirmationQueued = useRef(false)
  const [execution, setExecution] = useState(null)
  const [pending, setPending] = useState('read')
  const [readError, setReadError] = useState('')
  const [commandError, setCommandError] = useState('')
  const [visible, setVisible] = useState(() => !document.hidden)
  const [observeUntil, setObserveUntil] = useState(0)

  const run = useCallback(async (action = null, automatic = false) => {
    const previous = inFlight.current
    if (previous && (!action || previous.action)) return

    // Priorité au clic sur une commande. Une lecture antérieure ne doit pas écraser son résultat.
    previous?.controller.abort()
    const controller = new AbortController()
    const operation = { controller, action }
    inFlight.current = operation
    const context = { id, ownerId, signal: controller.signal }
    setPending(action || (automatic ? 'poll' : 'read'))
    if (!automatic) {
      setObserveUntil(Date.now() + OBSERVATION_MS)
      setCommandError('')
    }

    try {
      if (action) {
        try {
          await sendExecutionCommand(client, action, context)
        } catch (error) {
          if (controller.signal.aborted || error.status === 401) return
          setCommandError(executionCommandError(error))
        }
      }
      if (controller.signal.aborted) return
      // Le GET confirme l'état réel et fournit le dernier point, même après un conflit ou un POST incertain.
      const result = await readExecution(client, context)
      if (!controller.signal.aborted) {
        setExecution(result)
        setReadError('')
      }
    } catch (error) {
      if (!controller.signal.aborted) {
        if ([401, 403, 404].includes(error.status)) {
          setExecution(null)
          setCommandError('')
        }
        setReadError(executionReadError(error))
      }
    } finally {
      if (inFlight.current === operation) {
        inFlight.current = null
        if (!controller.signal.aborted) {
          setPending(null)
          if (confirmationQueued.current) {
            confirmationQueued.current = false
            void run(null, true)
          }
        }
      }
    }
  }, [client, id, ownerId])

  useEffect(() => {
    void run()
    return () => {
      inFlight.current?.controller.abort()
      inFlight.current = null
      confirmationQueued.current = false
    }
  }, [run])

  useEffect(() => {
    const updateVisibility = () => setVisible(!document.hidden)
    document.addEventListener('visibilitychange', updateVisibility)
    return () => document.removeEventListener('visibilitychange', updateVisibility)
  }, [])

  const running = execution?.etat.etat === 'RUNNING'
  useEffect(() => {
    if (!running || !visible || pending || readError || !observeUntil) return
    const delay = Math.min(POLL_INTERVAL_MS, Math.max(0, observeUntil - Date.now()))
    const timer = setTimeout(() => {
      if (Date.now() >= observeUntil) setObserveUntil(0)
      else if (!document.hidden) void run(null, true)
    }, delay)
    return () => clearTimeout(timer)
  }, [execution, running, visible, pending, readError, observeUntil, run])

  return {
    execution, pending, readError, commandError, observing: Boolean(observeUntil),
    refresh: () => run(),
    confirm: () => {
      if (inFlight.current) confirmationQueued.current = true
      else void run(null, true)
    },
    sendCommand: action => run(action),
  }
}
