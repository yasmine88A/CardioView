# CardioView

PFA de Yasmine ANWAR et Fadwa ZARII — EMSI Casablanca Centre, 2026–2027.

**Livraison actuelle : section 3.1, tâches C3-01 à C3-04.** Le dépôt contient un
socle exécutable, pas encore les fonctionnalités BF1–BF10. Aucun import, compte,
suivi, simulateur actif ou modèle entraîné n'est présenté comme réalisé.

## Composants et justification

| Composant | Technologies | Responsabilité |
| --- | --- | --- |
| Interface | React, JavaScript, Recharts, React Router, Vite | Interface bordeaux, routage, futur suivi |
| Backend | Java 21, Spring Boot 3.5.16, Security, JPA | API et futur métier ; seul écrivain PostgreSQL |
| Persistance | PostgreSQL 18.7, Flyway | Schéma versionné, validation Hibernate |
| Simulateur | Application Spring Boot séparée, WebSocket | Structure prête ; génération à réaliser |
| Analyse | Python, FastAPI, Uvicorn | Structure prête ; calculs ARIMA/XGBoost à réaliser |
| Outillage | Git, GitHub, Maven, npm, pytest, Postman, Compose | Versionnement et contrôles reproductibles |

React utilise REST pour les commandes et, ultérieurement, `/ws/suivi` pour le
suivi. Le simulateur utilisera `/ws/iot` vers le backend. FastAPI recevra des
fenêtres passées via REST depuis le backend. IoT et Python n'écrivent pas en base.
`IMPORTED` relira des données conservées ; `SIMULATED` créera des données artificielles.

## Arborescence créée

```text
CardioView/
├── frontend/
│   ├── src/
│   │   ├── pages/BootstrapPage.jsx
│   │   ├── lib/api.js
│   │   ├── styles/theme.css
│   │   ├── App.jsx
│   │   └── main.jsx
│   ├── index.html
│   ├── vite.config.js
│   ├── package.json
│   └── package-lock.json
├── backend/
│   ├── src/main/java/ma/emsi/cardioview/backend/
│   │   ├── CardioViewApplication.java
│   │   └── config/SecurityConfig.java
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   ├── application-dev.yml
│   │   └── db/migration/V1__initialize_schema.sql
│   ├── src/test/
│   └── pom.xml
├── iot-simulator/
│   ├── src/main/java/ma/emsi/cardioview/iot/
│   ├── src/main/resources/application.yml
│   ├── src/test/
│   └── pom.xml
├── analysis-service/
│   ├── app/main.py
│   ├── training/README.md
│   ├── tests/test_bootstrap.py
│   ├── requirements.txt
│   ├── requirements-dev.txt
│   ├── requirements-dev.lock
│   └── pytest.ini
├── database/README.md
├── docs/
│   ├── decisions.md
│   └── verification-3.1.md
├── scripts/
│   ├── Initialize-Dev.ps1
│   ├── Use-Java21.ps1
│   └── Test-Smoke.ps1
├── tests/README.md
├── pom.xml
├── docker-compose.yml
├── .env.example
├── .gitignore
├── .gitattributes
├── .editorconfig
└── README.md
```

Pour les étapes futures, prévoir dans le backend les modules `auth`, `importation`,
`seances`, `executions`, `mesures`, `analyses` et `websocket`, chacun avec ses
contrôleurs, DTO, services et repositories nécessaires. Le frontend recevra les
six pages Connexion, Importation, Séances, Simulation, Suivi et Historique, avec
des composants communs. Le simulateur recevra génération, pilotage et client WS.
Le service Python recevra modèles, préparation, entraînement et évaluation.
Ces répertoires métier sont **proposés**, pas créés avec du code vide.

## Préparer Windows

Le dossier est déjà ouvert dans Codex :
`C:\Users\user\Documents\ChatGPT\CardioView`. Aucune sélection manuelle n'est requise.
Commandes PowerShell depuis ce dossier :

```powershell
Set-Location 'C:\Users\user\Documents\ChatGPT\CardioView'
. .\scripts\Use-Java21.ps1
.\scripts\Initialize-Dev.ps1
docker compose up -d --wait postgres
```

`Use-Java21.ps1` corrige le chemin Java **pour le terminal courant uniquement**.
L'alias Oracle présent dans le PATH ne répondait pas au contrôle initial ; le
JDK explicite fonctionne. `Initialize-Dev.ps1` crée `.env` avec un mot de passe
aléatoire sans l'afficher et conserve un fichier déjà présent.

Docker Desktop doit fonctionner en mode conteneurs Linux. Compose lance seulement
PostgreSQL, sur `127.0.0.1:55432` ; les services sur 5432 et 5433 restent indépendants.
Spring lit `.env` depuis la racine ou le répertoire de son module.
Ne jamais placer de secret dans `VITE_*` : ces variables sont publiques côté navigateur.

## Installer puis démarrer

Les dépendances installées ne sont pas versionnées ; les manifestes et verrous le sont.

```powershell
npm --prefix frontend ci
python -m venv analysis-service/.venv
analysis-service/.venv/Scripts/python.exe -m pip install -r analysis-service/requirements-dev.lock
```

Ouvrir quatre terminaux depuis la racine (les commandes suivantes restent au premier plan) :

```powershell
# Terminal 1 : backend, PostgreSQL doit être prêt
. .\scripts\Use-Java21.ps1
mvn -pl backend spring-boot:run

# Terminal 2 : service IoT, aucune génération en section 3.1
. .\scripts\Use-Java21.ps1
mvn -pl iot-simulator spring-boot:run

# Terminal 3 : service Python, aucun modèle chargé
analysis-service/.venv/Scripts/python.exe -m uvicorn app.main:app --app-dir analysis-service --host 127.0.0.1 --port 8000

# Terminal 4 : interface
npm --prefix frontend run dev
```

| URL locale | Usage |
| --- | --- |
| <http://127.0.0.1:5173> | Interface et contrôle réel du point de santé backend |
| <http://127.0.0.1:8080/actuator/health> | Santé backend, avec PostgreSQL en profil dev |
| <http://127.0.0.1:8081/actuator/health> | Santé du service IoT indépendant |
| <http://127.0.0.1:8000/health> | Santé FastAPI ; `modelsReady=false` |
| <http://127.0.0.1:8000/docs> | Documentation technique FastAPI |

Le proxy Vite transmet `/api/*` vers Spring Boot en retirant `/api`. Il évite une
configuration CORS générale. Le client `api.js` centralise les requêtes, les erreurs,
les cookies et un délai maximal de 5 secondes. Le backend expose seulement la santé ;
les autres routes renvoient un refus. Ce verrou provisoire ne remplace pas les futurs
contrôles de rôle et de séance. Les WebSocket sont des dépendances/préparations, pas
des échanges métier déjà fonctionnels.

## Vérifier

```powershell
. .\scripts\Use-Java21.ps1
mvn -B verify
npm --prefix frontend run build
Push-Location analysis-service
.\.venv\Scripts\python.exe -m pytest -q
Pop-Location
docker compose config --quiet
# Nécessite les quatre services démarrés :
.\scripts\Test-Smoke.ps1
```

Les tests Java backend utilisent le profil `test`, sans datasource, pour vérifier le
démarrage HTTP et les règles de fermeture. Ils ne constituent pas un test de base.
Le démarrage réel avec PostgreSQL, la migration et les requêtes HTTP sont vérifiés
séparément. Résultats observés et limites : [vérification 3.1](docs/verification-3.1.md).

Arrêt des processus au premier plan : `Ctrl+C` dans chaque terminal.
Arrêt PostgreSQL en conservant les données : `docker compose stop postgres`.

## Git : commandes employées et sens

Le dossier contenait déjà `.git` sans commit et sans distant. Il a été réutilisé
comme clone de travail du dépôt vide, sans créer un second dépôt GitHub.

```powershell
git status --short --branch          # État local avant toute modification
git ls-remote https://github.com/yasmine88A/CardioView.git # Vérification distante vide
git remote add origin https://github.com/yasmine88A/CardioView.git
git fetch origin                    # Lecture des références distantes, sans push
git branch -m main                  # Renomme la branche initiale master
git commit --allow-empty -m 'chore: creer le point de depart local CardioView'
git switch -c codex/initialisation-3-1 # Isole le travail de la section 3.1
git remote -v                       # Contrôle de l'URL fetch/push
```

Le commit vide donne un point d'ancrage à `main`, sans y placer du code non vérifié.
Les fichiers de cette livraison sont laissés à examiner sur la branche de travail.
Aucun push ni fusion dans `main` n'a été effectué. `.gitignore` exclut notamment
`.env`, les dépendances, sorties, données et modèles.

## Points à valider avant la suite

Voir [décisions et ambiguïtés](docs/decisions.md), notamment l'association UML de la
configuration de simulation. L'authentification, les imports, les entités métier,
les échanges WS et les modèles attendent les prochaines tâches validées.
Le rapport LaTeX n'est pas modifié.
