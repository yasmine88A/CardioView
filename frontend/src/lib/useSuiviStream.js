import { useEffect, useEffectEvent, useRef, useState } from 'react'
import { EXECUTION_STATE_LABELS } from './executionApi.js'
import { isSuiviPoint, mergeSuiviPoints, readSuiviPage, suiviUrl } from './suiviStream.js'

const HANDSHAKE_MS = 8000
const MAX_RETRIES = 6
const emptyProgress = () => ({ points: [], covered: 0, missing: false })
const terminal = state => state === 'FINISHED' || state === 'STOPPED'

export function useSuiviStream({ client, id, source, onState, onAccessCheck }) {
  const [progress, setProgress] = useState(emptyProgress)
  const progressRef = useRef(progress)
  const [phase, setPhase] = useState('connecting')
  const [attempt, setAttempt] = useState(0)
  const checkAccess = useEffectEvent(onAccessCheck)
  const confirmState = useEffectEvent(onState)

  useEffect(() => {
    if (!source) {
      progressRef.current = emptyProgress()
      setProgress(progressRef.current)
      return
    }
    let disposed = false
    let current = null
    let retryTimer
    let retries = 0
    let checkedOutage = false

    const active = link => !disposed && current === link

    function record(incoming, through = 0, missing = false) {
      const previous = progressRef.current
      const points = mergeSuiviPoints(previous.points, incoming)
      let covered = Math.max(previous.covered, through)
      // Le curseur n'avance que sur un préfixe contigu ou une tranche vérifiée par le serveur.
      for (const point of points) {
        if (point.position <= covered) continue
        if (point.position !== covered + 1) break
        covered++
      }
      const progress = { points, covered, missing: previous.missing || missing }
      progressRef.current = progress
      setProgress(progress)
    }

    function close(link, code) {
      current = null
      clearTimeout(link.deadline)
      link.controller.abort()
      link.socket.close(code)
    }

    function reconnectLater() {
      setPhase('disconnected')
      if (retries < MAX_RETRIES) retryTimer = setTimeout(connect, Math.min(1000 * 2 ** retries++, 10_000))
    }

    function fail(link, reason) {
      if (!active(link)) return
      close(link, reason === 'invalid' ? 4002 : undefined)
      if (reason === 'denied') {
        progressRef.current = emptyProgress()
        setProgress(progressRef.current)
        setPhase('denied')
        checkAccess()
      } else if (reason === 'invalid') {
        setPhase('invalid')
      } else {
        // Un handshake refusé peut n'exposer que le code 1006 dans le navigateur.
        if (!checkedOutage) {
          checkedOutage = true
          checkAccess()
        }
        reconnectLater()
      }
    }

    async function recover(link) {
      if (link.recovering || !active(link)) return
      link.recovering = true
      setPhase('catching-up')
      let target
      let page
      try {
        do {
          const afterPosition = progressRef.current.covered
          const observed = link.required
          page = await readSuiviPage(client, { id, source, afterPosition, signal: link.controller.signal })
          if (!active(link)) return
          target ??= page.positionCourante
          record(page.points, page.nextPosition, page.points.length < page.nextPosition - afterPosition)
          if (progressRef.current.covered === afterPosition && observed === link.required
            && afterPosition < Math.max(target, observed)) {
            fail(link, 'invalid')
            return
          }
        } while (progressRef.current.covered < Math.max(target, link.required))
        retries = 0
        checkedOutage = false
        setPhase('ready')
        confirmState(page.etat, page.positionCourante)
      } catch (error) {
        if (active(link)) fail(link, [401, 403, 404].includes(error.status) ? 'denied'
          : error.status === 0 || error.status >= 500 ? 'disconnected' : 'invalid')
      } finally {
        link.recovering = false
      }
    }

    function connect() {
      setPhase('connecting')
      let socket
      try { socket = new WebSocket(suiviUrl(id)) } catch { reconnectLater(); return }
      const link = { socket, controller: new AbortController(), subscribed: false, recovering: false, required: 0 }
      current = link
      link.deadline = setTimeout(() => fail(link, 'disconnected'), HANDSHAKE_MS)

      socket.onmessage = event => {
        if (!active(link)) return
        let message
        try { message = JSON.parse(event.data) } catch { fail(link, 'invalid'); return }
        if (!link.subscribed) {
          if (message?.type !== 'SUBSCRIBED' || message.executionId !== id) { fail(link, 'invalid'); return }
          link.subscribed = true
          clearTimeout(link.deadline)
          void recover(link)
          return
        }
        if (message?.executionId !== id || message.source !== source
          || !Object.hasOwn(EXECUTION_STATE_LABELS, message.etat) || !Number.isSafeInteger(message.position)
          || message.position < 0) { fail(link, 'invalid'); return }

        if (message.type === 'POINT' && isSuiviPoint(message, id, source)
          && ['RUNNING', 'FINISHED'].includes(message.etat)) {
          record([message])
          if (terminal(message.etat)) confirmState(message.etat, message.position)
        } else if (message.type === 'STATE') {
          confirmState(message.etat, message.position)
        } else {
          fail(link, 'invalid')
          return
        }
        link.required = Math.max(link.required, message.position)
        if (link.required > progressRef.current.covered) void recover(link)
      }
      socket.onerror = () => { if (active(link)) setPhase('disconnected') }
      socket.onclose = event => fail(link, event.code === 1008 ? 'denied' : 'disconnected')
    }

    connect()
    return () => {
      disposed = true
      clearTimeout(retryTimer)
      if (current) close(current)
    }
  }, [client, id, source, attempt])

  return { ...progress, phase, reconnect: () => setAttempt(value => value + 1) }
}
