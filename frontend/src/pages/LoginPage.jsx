import { useEffect, useRef, useState } from 'react'
import { Navigate, useLocation } from 'react-router-dom'
import { useAuth } from '../auth/AuthProvider.jsx'
import { safeReturnTo } from '../auth/session.js'
import Brand from '../components/Brand.jsx'

export default function LoginPage() {
  const auth = useAuth()
  const location = useLocation()
  const [login, setLogin] = useState('')
  const [password, setPassword] = useState('')
  const messageRef = useRef(null)
  const busy = ['checking', 'signing-in', 'signing-out'].includes(auth.status)
  useEffect(() => { document.title = 'CardioView · Connexion' }, [])
  useEffect(() => { if (auth.message) messageRef.current?.focus() }, [auth.message])
  if (auth.status === 'authenticated') return <Navigate to={safeReturnTo(location.state?.from)} replace />
  async function submit(event) {
    event.preventDefault()
    if (busy) return
    await auth.controller.signIn(login, password)
    setPassword('')
  }
  return <div className="login-shell">
    <header className="login-topbar"><Brand to="/connexion" /><span>Suivi de la fréquence cardiaque</span></header>
    <main className="login-main">
      <section className="login-card" aria-labelledby="login-title">
        <span className="login-emblem" aria-hidden="true"><svg viewBox="0 0 32 32"><path d="M16 28 4 16C-5 6 10-2 16 7 22-2 37 6 28 16Z" fill="currentColor"/><path d="M4 15h7l3-6 4 13 3-7h7" fill="none" stroke="white" strokeWidth="1.6"/></svg></span>
        <h1 id="login-title">Connexion</h1>
        <p className="login-intro">Accédez à votre espace CardioView.</p>
        <form onSubmit={submit} aria-label="Connexion" aria-busy={busy}>
          <label htmlFor="login">Identifiant</label>
          <input id="login" name="login" autoComplete="username" autoCapitalize="none" spellCheck="false" maxLength={80} required value={login} onChange={e => setLogin(e.target.value)} disabled={busy} />
          <label htmlFor="password">Mot de passe</label>
          <input id="password" name="password" type="password" autoComplete="current-password" required value={password} onChange={e => setPassword(e.target.value)} disabled={busy} />
          {auth.message && <p ref={messageRef} tabIndex={-1} className={`auth-message ${auth.notice === 'SIGNED_OUT' ? 'success' : 'error'}`} role={auth.notice === 'SIGNED_OUT' ? 'status' : 'alert'}>{auth.message}</p>}
          <button className="login-submit" type="submit" disabled={busy}>{auth.status === 'signing-in' ? 'Connexion en cours…' : auth.status === 'checking' ? 'Vérification de la session…' : 'Se connecter'}</button>
        </form>
        <p className="login-footnote">Votre rôle détermine les fonctionnalités accessibles après connexion.</p>
      </section>
      <footer className="login-footer">PFA · EMSI Casablanca Centre<br />Yasmine Anwar & Fadwa Zarii · 2026–2027</footer>
    </main>
  </div>
}
