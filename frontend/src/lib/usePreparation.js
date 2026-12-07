import { useEffect, useRef, useState } from 'react'
import { preparationError } from './seanceApi.js'

const initial = { pending: false, error: '', result: null }

export function usePreparation() {
  const inFlight = useRef(null)
  const [state, setState] = useState(initial)
  useEffect(() => () => {
    inFlight.current?.abort()
    inFlight.current = null
  }, [])

  async function submit(request) {
    if (inFlight.current) return
    const controller = new AbortController()
    inFlight.current = controller
    setState({ ...initial, pending: true })
    try {
      const result = await request(controller.signal)
      if (!controller.signal.aborted) setState({ ...initial, result })
    } catch (error) {
      if (!controller.signal.aborted) setState({ ...initial, error: preparationError(error, true) })
    } finally {
      if (inFlight.current === controller) inFlight.current = null
    }
  }

  function clear() {
    if (!inFlight.current) setState(initial)
  }

  return { ...state, submit, clear }
}
