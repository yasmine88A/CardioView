# Vérification de l'initialisation — section 3.1

Contrôles réellement exécutés le **28 novembre 2026**, sous Windows 11.
Périmètre : C3-01 à C3-04. Aucun test BF1–BF10 ou de modèle n'est revendiqué.

**Dernier état :** PostgreSQL, backend et frontend redémarrés pour la validation
visuelle de Yasmine et laissés actifs. Le navigateur a cette fois fonctionné ;
le rendu bordeaux a été observé et une capture réelle est enregistrée dans
`docs/captures/section-3.1-preparation.jpg`. Détails dans le complément ci-dessous.

## Dépôt GitHub et espace local

- Dossier : `C:\Users\user\Documents\ChatGPT\CardioView`, déjà ouvert dans Codex.
- Inspection initiale : `.git` seul, aucun commit, branche `master`, aucun remote.
- `git ls-remote --symref https://github.com/yasmine88A/CardioView.git HEAD`, puis
  `git ls-remote https://github.com/yasmine88A/CardioView.git` : codes 0, aucune
  référence retournée. Dépôt distant vide au moment du contrôle.
- `git remote add origin ...` puis `git fetch origin` : exécutés avec succès.
- `git remote -v` : fetch et push pointent vers le dépôt existant
  `https://github.com/yasmine88A/CardioView.git`.
- `main` ancrée sur le commit vide `e6da115` ; travail dans
  `codex/initialisation-3-1`. Aucun push, aucune fusion.
- `.env`, `node_modules`, `target`, `.venv` et `tmp` reconnus par `git check-ignore`.

L'accès réseau dans l'environnement restreint avait d'abord échoué par résolution
DNS. Les commandes nécessitant le réseau ou Docker ont été relancées avec
l'autorisation native. Aucun identifiant ni mot de passe n'a été inscrit dans Git.

## Outils et versions

| Outil | Version observée | État |
| --- | --- | --- |
| Git | 2.52.0.windows.1 | Disponible, dépôt relié |
| Node.js | 20.19.6 | Build Vite réussi |
| npm | 10.8.2 | Installation réussie |
| Java / javac | 21.0.10 | JDK explicite fonctionnel |
| Maven | 3.9.12 | Compilation et tests réussis |
| Python | 3.14.2 | Environnement `.venv` créé et utilisé |
| pip initial | 25.3 | Disponible |
| Docker | 29.1.3 | Moteur Linux accessible avec autorisation |
| Docker Compose | 2.40.3-desktop.1 | Base isolée démarrée |
| PostgreSQL local et conteneur | 18.7 | Projet testé avec le conteneur |
| Postman | Exécutable détecté | Non lancé ; collection métier non réalisée |

Le lanceur Oracle `java` du PATH initial ne rendait pas la main. Le JDK
`C:\Program Files\Java\jdk-21.0.10` a permis tous les contrôles Java.
Le script `Use-Java21.ps1` est fourni pour régler le terminal courant.
`py --list-paths` ne recensait aucun Python, mais `python` est disponible : les
commandes du projet utilisent donc `python` et l'exécutable de la venv.

## Backend Java / Spring Boot

Commande : `mvn -B verify` avec `JAVA_HOME` pointant sur le JDK 21.

Résultat : **BUILD SUCCESS** pour le parent et les deux modules.
Backend : **3 tests, 0 échec, 0 erreur, 0 ignoré**.

- Santé publique : HTTP 200, `status=UP`.
- Route future `/seances` fermée : HTTP 401.
- Aucune page de connexion générée : `/login` renvoie HTTP 401.

Les tests backend ont utilisé le profil `test` sans datasource ; le contrôle de
PostgreSQL ci-dessous a été effectué séparément avec le profil `dev` réel.

## Service IoT Java indépendant

Inclus dans la même commande Maven : **2 tests, 0 échec, 0 erreur, 0 ignoré**.
JAR exécutable distinct produit dans `iot-simulator/target/`.
Santé publique HTTP 200 ; route future de commande fermée HTTP 401.
Aucune génération ni connexion WebSocket implémentée ou testée.

## Frontend React / JavaScript

Commandes : `npm install`, `npm run build`, `npm ls --depth=0` dans `frontend`.

- Installation : **62 paquets ajoutés**, audit npm initial **0 vulnérabilité signalée**.
- Build Vite : **réussi**, sortie dans `frontend/dist/`.
- Versions effectivement résolues : React/React DOM **19.3.1**, React Router DOM
  **7.18.7**, Recharts **3.11.2**, Vite **8.4.0**, plugin React **6.3.0**.
- `package-lock.json` conserve les résolutions exactes ; redémarrage via `npm ci`.
- Serveur de développement démarré sur `127.0.0.1:5173`, page HTTP 200.
- Proxy `/api/actuator/health` : HTTP 200 et `status=UP` depuis le vrai backend.

Recharts est installé pour les futures courbes ; aucune courbe de mesures n'est
développée à cette étape. Le build n'est pas une validation visuelle ou de parcours.

## Python / FastAPI

Commandes : création de la venv, installation de `requirements-dev.txt`,
`python -m pytest -q` depuis `analysis-service`, puis `python -m pip check`.

- **2 tests passés** : santé technique honnête (`modelsReady=false`) et absence
  de route `/predict` (404).
- `pip check` : **No broken requirements found**.
- FastAPI **0.136.1**, Uvicorn **0.47.0**, pytest **9.2.0**, HTTPX **0.29.0**.
- Versions transitives conservées dans `requirements-dev.lock` par `pip freeze`.
- Avertissement observé : Starlette indique que son client de test HTTPX sera
  remplacé par HTTPX2. Il n'a pas fait échouer les tests.
- Serveur Uvicorn réellement démarré sur `127.0.0.1:8000` ; santé HTTP 200.

ARIMA, XGBoost et les bibliothèques scientifiques ne sont pas encore installés,
entraînés ou évalués. Leur compatibilité sera contrôlée à l'étape correspondante.

## PostgreSQL / Flyway / JPA

Commandes : `docker compose config --quiet`, `docker compose up -d --wait postgres`,
puis démarrage du JAR backend et lecture SQL avec `docker compose exec -T postgres psql`.

Le premier démarrage sur 5433 a **échoué**, car ce port appartenait déjà à un autre
conteneur. Configuration corrigée vers **55432**, libre lors du contrôle. Le
conteneur du projet est ensuite passé à l'état **Healthy**. Les services existants
sur 5432 et 5433 n'ont pas été modifiés.

Le backend a démarré avec le profil par défaut `dev`, PostgreSQL **18.7** et une
`EntityManagerFactory` JPA initialisée. Lecture réelle de l'historique Flyway :

```text
version | description                  | success
        | << Flyway Schema Creation >> | t
1       | initialize schema            | t
```

La requête sur `information_schema.tables` pour le schéma `cardioview` a retourné
uniquement `flyway_schema_history`. Aucune table métier n'a été créée prématurément.

Après la correction du port, `mvn -B -DskipTests package` a réussi. Cette seconde
commande a reconstruit les JAR avec la configuration corrigée ; elle n'a pas relancé
les tests. Les résultats des 5 tests Java proviennent de `mvn -B verify` ci-dessus.

## Contrôle des composants démarrés

Commande : `scripts/Test-Smoke.ps1`, avec les quatre processus applicatifs et
PostgreSQL démarrés. **6 contrôles réussis** :

```text
OK - Backend et PostgreSQL
OK - IoT indépendant
OK - FastAPI
OK - Proxy React vers backend
OK - Page React HTTP 200
OK - Route métier fermée (HTTP 401)
```

Ces contrôles vérifient l'initialisation et le proxy HTTP. Ils ne prouvent ni les
échanges WS, ni les parcours métier, ni les performances de l'application.

## Première tentative de contrôle visuel

Tentative d'ouverture de `http://127.0.0.1:5173` dans le navigateur intégré :
**non aboutie**, erreur de l'outil `unknown or expired node_repl continuation`.
Aucune capture et aucune validation visuelle du rendu React n'ont été obtenues.
L'affichage reste à vérifier manuellement après `npm --prefix frontend run dev`.
Les maquettes des PDF restent des références, jamais des preuves d'exécution.

## État après les vérifications initiales

Les quatre processus applicatifs lancés pour les tests ont été arrêtés. Le
conteneur PostgreSQL CardioView est arrêté avec un code de sortie 0 ; son volume
est conservé. Aucun des ports de test (5173, 8000, 8080, 8081, 55432) n'était encore
en écoute au contrôle final. Les commandes de relance sont dans le README.

`Initialize-Dev.ps1` a été relancé et a conservé le fichier `.env` existant.
`Use-Java21.ps1` a été exécuté avec succès et Java a retourné la version 21.0.10.

## Complément — PostgreSQL sur le port 55432

À la demande de Yasmine, `docker compose up -d --wait postgres` a redémarré le
conteneur `cardioview-postgres-1`, état **healthy**, port publié
`127.0.0.1:55432 -> 5432/tcp`.

Contrôle effectué depuis Windows avec `pg_isready -h 127.0.0.1 -p 55432` :
**accepting connections**. Les requêtes SQL dans le conteneur confirment la base
`cardioview`, l'utilisateur `cardioview` et PostgreSQL **18.7**.

## Complément — Flyway et tables présentes

L'historique relu après redémarrage contient la création du schéma et la migration
**V1 — initialize schema**, toutes deux avec `success=t`. Le redémarrage du backend
a initialisé JPA et terminé sur le port 8080 avec le profil `dev`.

Le journal confirme `Current version of schema "cardioview": 1` et
`Schema "cardioview" is up to date. No migration necessary.` Il affiche aussi un
**avertissement non bloquant** : la version de Flyway gérée par le projet indique
ne pas avoir été testée avec PostgreSQL 18.7 (dernière version annoncée prise en
charge dans ce journal : 17). La validation des migrations et le démarrage ont
néanmoins réussi. Cet avertissement est conservé comme limite de compatibilité ;
aucune mise à niveau de dépendance ni modification de base n'a été réalisée
pendant cette vérification visuelle.

La recherche SQL de toutes les tables de base hors schémas système a retourné
exactement une table : **`cardioview.flyway_schema_history`**.
Aucune table métier (utilisateur, séance, mesure, exécution, modèle) n'existe à
cette étape. Aucun ajout de schéma métier n'a été effectué pour cette vérification.

## Complément — Backend et React démarrés

- Backend : `http://127.0.0.1:8080/actuator/health`, réponse `status=UP`.
- Frontend : **`http://127.0.0.1:5173/`**, réponse HTTP **200**.
- Proxy React : `http://127.0.0.1:5173/api/actuator/health`, réponse `status=UP`.
- Seuls PostgreSQL, le backend et le frontend sont nécessaires à cet écran ;
  aucun démarrage IoT ou FastAPI supplémentaire n'a été effectué.

Les deux processus applicatifs ont été lancés en arrière-plan avec fenêtres
masquées. Leurs identifiants sont conservés localement dans `tmp/visuel-processes.json`,
avec les journaux `tmp/visuel-*.log`. Ils restent actifs pour la validation demandée.

## Complément — Vérification visuelle et capture réelle

Après réinitialisation de la session de contrôle du navigateur, l'application a
été ouverte dans le navigateur intégré. Le rendu observé comprend le logo
CardioView, l'en-tête, le menu latéral, les titres et le bandeau bordeaux, les
quatre cartes du socle et le panneau **« Backend disponible »**.
Le bouton **« Vérifier la connexion »** a été actionné ; le backend est resté disponible.

Une capture JPEG de la page entière, sans retouche ni données ajoutées, a été
enregistrée : [capture réelle](captures/section-3.1-preparation.jpg).
Elle montre l'écran d'initialisation de la section 3.1, sans mesure ni prédiction.
Elle peut servir de preuve de cette initialisation ; elle ne représente pas un
tableau de bord métier terminé. Le rapport LaTeX n'a pas été modifié.

## Limites et validation attendue

Le socle de la section 3.1 fonctionne pour les contrôles listés. Aucune fonctionnalité
des sections suivantes n'est développée. Les choix encore ouverts sont dans
`docs/decisions.md`. La validation de Yasmine est attendue avant de passer à une
autre tâche. Aucun changement du rapport LaTeX et aucun push GitHub.
