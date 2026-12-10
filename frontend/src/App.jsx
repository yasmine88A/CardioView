import { useEffect } from 'react'
import { Link, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import BootstrapPage from './pages/BootstrapPage.jsx'
import ImportPage from './pages/ImportPage.jsx'
import SeancesPage from './pages/SeancesPage.jsx'
import ExecutionPage from './pages/ExecutionPage.jsx'
import HistoryPage from './pages/HistoryPage.jsx'
import SimulationPage from './pages/SimulationPage.jsx'
import LoginPage from './pages/LoginPage.jsx'
import RequireSession from './auth/RequireSession.jsx'
import AuthenticatedLayout from './components/AuthenticatedLayout.jsx'

export default function App() {
  const { pathname } = useLocation()
  useEffect(() => {
    const title = pathname === '/suivi' || pathname.startsWith('/suivi/') ? 'Pilotage des exécutions'
      : { '/connexion': 'Connexion', '/importation': 'Importation', '/preparation': 'Préparation', '/historique': 'Historique', '/seances': 'Séances', '/simulations/nouvelle': 'Nouvelle simulation' }[pathname] || 'Mon espace'
    document.title = `CardioView · ${title}`
  }, [pathname])
  return <Routes>
    <Route path="/connexion" element={<LoginPage />} />
    <Route element={<RequireSession />}>
      <Route element={<AuthenticatedLayout />}>
        <Route path="/" element={<Navigate to="/importation" replace />} />
        <Route path="/importation" element={<ImportPage />} />
        <Route path="/seances" element={<SeancesPage />} />
        <Route path="/simulations/nouvelle" element={<SimulationPage />} />
        <Route path="/suivi/:executionId?" element={<ExecutionPage />} />
        <Route path="/historique" element={<HistoryPage />} />
        <Route path="/preparation" element={<BootstrapPage />} />
        <Route path="*" element={<section className="panel"><h1>Page introuvable</h1><Link to="/importation">Revenir à l’importation</Link></section>} />
      </Route>
    </Route>
  </Routes>
}
