import { useEffect } from 'react'
import { Link, Navigate, Route, Routes, useLocation } from 'react-router-dom'
import BootstrapPage from './pages/BootstrapPage.jsx'
import ImportPage from './pages/ImportPage.jsx'
import LoginPage from './pages/LoginPage.jsx'
import RequireSession from './auth/RequireSession.jsx'
import AuthenticatedLayout from './components/AuthenticatedLayout.jsx'

export default function App() {
  const { pathname } = useLocation()
  useEffect(() => {
    const title = { '/connexion': 'Connexion', '/importation': 'Importation', '/preparation': 'Préparation' }[pathname] || 'Mon espace'
    document.title = `CardioView · ${title}`
  }, [pathname])
  return <Routes>
    <Route path="/connexion" element={<LoginPage />} />
    <Route element={<RequireSession />}>
      <Route element={<AuthenticatedLayout />}>
        <Route path="/" element={<Navigate to="/importation" replace />} />
        <Route path="/importation" element={<ImportPage />} />
        <Route path="/preparation" element={<BootstrapPage />} />
        <Route path="*" element={<section className="panel"><h1>Page introuvable</h1><Link to="/importation">Revenir à l’importation</Link></section>} />
      </Route>
    </Route>
  </Routes>
}
