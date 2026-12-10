import { NavLink, Outlet } from 'react-router-dom'
import Brand from './Brand.jsx'
import { useAuth } from '../auth/AuthProvider.jsx'
import { canAccessPage, ROLE_LABELS } from '../auth/session.js'

export default function AuthenticatedLayout() {
  const { user, controller } = useAuth()
  return <div className="app-shell" key={user.id}>
    <header className="topbar"><Brand /><span className="topbar-description">Suivi de la fréquence cardiaque</span>
      <div className="account-summary"><strong>{user.nom}</strong><div className="role-tags">{user.roles.map(role => <span key={role}>{ROLE_LABELS[role]}</span>)}</div></div>
      <button className="logout-button" onClick={() => controller.signOut()}>Se déconnecter</button>
    </header>
    <aside className="sidebar"><p className="nav-label">MON ESPACE</p>
      <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} to="/importation">Importation</NavLink>
      {canAccessPage(user, '/seances') && <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} to="/seances">Séances</NavLink>}
      {canAccessPage(user, '/suivi') && <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} to="/suivi">Suivi</NavLink>}
      {canAccessPage(user, '/historique') && <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} to="/historique">Historique</NavLink>}
      <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} to="/preparation">Préparation</NavLink>
      <div className="sidebar-note"><strong>Yasmine & Fadwa</strong><span>EMSI Casablanca Centre</span><span>2026–2027</span></div>
    </aside>
    <main id="main-content"><Outlet /></main>
  </div>
}
