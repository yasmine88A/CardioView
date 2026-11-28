import { useEffect, useState } from 'react'
import { apiRequest } from '../lib/api.js'

const components = [
  ['Interface', 'React · JavaScript · Recharts', 'Structure et thème bordeaux'],
  ['Backend', 'Java · Spring Boot · Security', 'Point de santé et accès fermés'],
  ['Persistance', 'PostgreSQL · JPA · Flyway', 'Configuration et migration initiale'],
  ['Services dédiés', 'IoT Spring Boot · FastAPI', 'Structures indépendantes'],
]

export default function BootstrapPage() {
  const [attempt, setAttempt] = useState(0)
  const [connection, setConnection] = useState('checking')

  useEffect(() => {
    const controller = new AbortController()
    setConnection('checking')
    apiRequest('/actuator/health', { signal: controller.signal })
      .then(body => { if (!controller.signal.aborted) setConnection(body.status === 'UP' ? 'up' : 'down') })
      .catch(() => { if (!controller.signal.aborted) setConnection('down') })
    return () => controller.abort()
  }, [attempt])

  return (
    <>
      <div className="page-intro">
        <p className="eyebrow">INITIALISATION DU PROJET</p>
        <h1>Bienvenue dans CardioView</h1>
        <p>Le socle technique est en place. Les fonctions de suivi seront développées progressivement.</p>
      </div>
      <section className="welcome-panel" aria-labelledby="step-title">
        <div>
          <span className="outline-label">ÉTAPE ACTUELLE</span>
          <h2 id="step-title">Préparer une base solide</h2>
          <p>Des composants séparés pour l’interface, les séances, la simulation et les analyses.</p>
        </div>
        <div className="step-mark" aria-hidden="true">3.1</div>
      </section>
      <div className="component-grid">
        {components.map(([name, stack, description]) => (
          <section className="panel component" key={name}>
            <h2>{name}</h2><p className="stack">{stack}</p><p>{description}</p>
          </section>
        ))}
      </div>
      <section className="panel connection-panel" aria-labelledby="connection-title">
        <div>
          <h2 id="connection-title">Connexion au backend</h2>
          <p role="status" aria-live="polite" className={`connection ${connection}`}>
            {connection === 'checking' ? 'Vérification en cours…' : connection === 'up' ? 'Backend disponible' : 'Backend indisponible'}
          </p>
          <p className="secondary">{connection === 'up' ? 'Le point de santé répond correctement.' : 'Démarrez le backend et PostgreSQL, puis relancez la vérification.'}</p>
        </div>
        <button type="button" onClick={() => setAttempt(value => value + 1)} disabled={connection === 'checking'}>Vérifier la connexion</button>
      </section>
      <p className="scope-note">Cette étape prépare l’application. Aucune mesure cardiaque ni prédiction n’est encore produite.</p>
    </>
  )
}
