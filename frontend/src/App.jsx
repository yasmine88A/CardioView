import { Link, NavLink, Route, Routes } from 'react-router-dom'
import BootstrapPage from './pages/BootstrapPage.jsx'
import ImportPage from './pages/ImportPage.jsx'

export default function App() {
  return (
    <div className="app-shell">
      <header className="topbar">
        <Link to="/" className="brand" aria-label="CardioView, accueil">
          <svg viewBox="0 0 32 32" aria-hidden="true"><path d="M16 28 4 16C-5 6 10-2 16 7 22-2 37 6 28 16Z" fill="currentColor"/><path d="M4 15h7l3-6 4 13 3-7h7" fill="none" stroke="white" strokeWidth="1.6" strokeLinejoin="round"/></svg>
          CardioView
        </Link>
        <span className="topbar-description">Suivi de la fréquence cardiaque</span>
        <span className="stage-label">PFA · CardioView</span>
      </header>
      <aside className="sidebar">
        <p className="nav-label">ESPACE PROJET</p>
        <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} end to="/">Préparation</NavLink>
        <NavLink className={({ isActive }) => isActive ? 'nav-current' : 'nav-link'} to="/importation">Importation</NavLink>
        <div className="sidebar-note"><strong>Yasmine & Fadwa</strong><span>EMSI Casablanca Centre</span><span>2026–2027</span></div>
      </aside>
      <main id="main-content">
        <Routes>
          <Route path="/" element={<BootstrapPage />} />
          <Route path="/importation" element={<ImportPage />} />
          <Route path="*" element={<section className="panel"><h1>Page introuvable</h1><Link to="/">Revenir à la préparation</Link></section>} />
        </Routes>
      </main>
    </div>
  )
}
