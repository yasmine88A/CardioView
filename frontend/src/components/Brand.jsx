import { Link } from 'react-router-dom'

export default function Brand({ to = '/' }) {
  return <Link to={to} className="brand" aria-label="CardioView, accueil">
    <svg viewBox="0 0 32 32" aria-hidden="true"><path d="M16 28 4 16C-5 6 10-2 16 7 22-2 37 6 28 16Z" fill="currentColor"/><path d="M4 15h7l3-6 4 13 3-7h7" fill="none" stroke="white" strokeWidth="1.6" strokeLinejoin="round"/></svg>
    CardioView
  </Link>
}
