import { createContext, useContext, useEffect, useRef, useState, useSyncExternalStore } from 'react'
import { apiClient } from '../lib/api.js'
import { createSessionController } from './session.js'

const AuthContext = createContext(null)

export function AuthProvider({ children, client = apiClient }) {
  const channelRef = useRef(null)
  const [controller] = useState(() => createSessionController(client, {
    notifyOtherTabs: () => channelRef.current?.postMessage({ type: 'session-changed' }),
  }))
  const session = useSyncExternalStore(controller.subscribe, controller.getSnapshot, controller.getSnapshot)
  useEffect(() => {
    const unsubscribe = client.onUnauthorized(controller.expire)
    const recheck = () => { if (document.visibilityState !== 'hidden') controller.refresh() }
    const restored = event => { if (event.persisted) controller.refresh({ force: true }) }
    window.addEventListener('focus', recheck)
    window.addEventListener('pageshow', restored)
    document.addEventListener('visibilitychange', recheck)
    let channel
    try {
      if (typeof BroadcastChannel !== 'undefined') {
        channel = new BroadcastChannel('cardioview-session')
        channelRef.current = channel
        channel.onmessage = event => { if (event.data?.type === 'session-changed') controller.refresh({ force: true }) }
      }
    } catch { /* Vérification par navigation/focus toujours disponible. */ }
    controller.refresh()
    return () => {
      unsubscribe(); window.removeEventListener('focus', recheck); document.removeEventListener('visibilitychange', recheck)
      window.removeEventListener('pageshow', restored)
      channel?.close(); channelRef.current = null
    }
  }, [controller, client])
  useEffect(() => {
    if (session.status !== 'authenticated') return
    // Pas de heartbeat qui prolongerait indéfiniment une session inactive.
    const remaining = Math.max(0, session.verifiedAt + 30 * 60 * 1000 + 5000 - Date.now())
    const timer = setTimeout(() => controller.refresh(), remaining)
    return () => clearTimeout(timer)
  }, [controller, session.status, session.verifiedAt])
  return <AuthContext.Provider value={{ ...session, controller, client }}>{children}</AuthContext.Provider>
}

export function useAuth() {
  const value = useContext(AuthContext)
  if (!value) throw new Error('AuthProvider manquant.')
  return value
}
