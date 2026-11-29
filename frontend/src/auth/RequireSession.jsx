import { useEffect, useState } from 'react'
import { Link, Navigate, Outlet, useLocation } from 'react-router-dom'
import { useAuth } from './AuthProvider.jsx'
import { canAccessPage } from './session.js'

export default function RequireSession() {
  const auth = useAuth()
  const location = useLocation()
  const [verifiedFor, setVerifiedFor] = useState(null)
  useEffect(() => {
    let active = true
    auth.controller.refresh().then(() => { if (active) setVerifiedFor(location.pathname) })
    return () => { active = false }
  }, [auth.controller, location.pathname])
  if (auth.status === 'anonymous') return <Navigate to="/connexion" replace state={{ from: location.pathname }} />
  if (auth.status === 'logout-error') return <section className="session-state"><h1>Déconnexion non confirmée</h1><p role="alert">{auth.message}</p><button onClick={() => auth.controller.signOut()}>Réessayer la déconnexion</button></section>
  if (auth.status === 'unavailable') return <section className="session-state"><h1>Connexion au serveur interrompue</h1><p role="alert">{auth.message}</p><button onClick={() => auth.controller.refresh()}>Réessayer</button><Link to="/connexion">Revenir à la connexion</Link></section>
  if (auth.status !== 'authenticated' || verifiedFor !== location.pathname) return <section className="session-state" role="status">Vérification de votre session…</section>
  if (!canAccessPage(auth.user, location.pathname)) return <section className="session-state"><h1>Accès refusé</h1><p role="alert">Votre rôle ne permet pas d’accéder à cette page.</p><Link to="/importation">Revenir à l’importation</Link><button onClick={() => auth.controller.signOut()}>Se déconnecter</button></section>
  return <Outlet />
}
