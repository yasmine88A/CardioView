# C3-13 — Séances et préparation des simulations

Cette sous-étape frontend du guide CardioView part du merge C3-21 `23d6161` sur la branche `codex/c3-13-seances-simulations-react`.

## Démonstration locale

Ouvrir http://127.0.0.1:5175/seances et se connecter avec `demo-operateur` et son mot de passe local habituel. La base de démonstration contient un import de la fixture `tests/fixtures/csv/c3-06-mixed.csv`, créé par l’API réelle. Ses quatre mesures apparaissent dans la liste. Utiliser **Préparer** sur cette ligne puis **Préparer l’exécution**.

Pour créer une simulation, ouvrir **Nouvelle simulation**. Saisir par exemple une durée de 120 s, une cadence de 2 s, le scénario Stable et 75,125 BPM. La graine est facultative et accepte un entier signé sur 64 bits. Après validation, la carte affiche l’identifiant de l’exécution, sa séance, sa source et sa position 0 avec l’état `PREPARED`. La préparation ne génère aucune mesure simulée.

Le compte `demo-responsable` conserve l’import et le bilan existants. La navigation Séances est réservée à l’Opérateur de suivi et l’accès direct d’un Responsable renvoie vers l’écran de refus. Les deux comptes ont été recréés dans la base isolée à partir des accès locaux chiffrés par Windows.

## Contrat utilisé

| Écran | Route backend | Comportement |
|---|---|---|
| Séances enregistrées | `GET /seances` | Envoie `page`, `size` et `source` quand un filtre est actif. Affiche le contenu, les durées, les dates et le nombre de mesures reçus. |
| Nouvelle simulation | `POST /simulations` | Envoie durée, cadence, scénario, BPM et graine facultative en JSON. |
| Sélection d’une séance importée | `POST /seances/{id}/executions` | Envoie l’identifiant de la séance sans corps et affiche l’exécution retournée. |

Le client partagé utilise le proxy Vite `/api`, les cookies de session et un jeton CSRF pour chaque écriture. Les réponses 400, 401, 403 et 409 sont traitées. Le serveur partage son 403 entre les droits et le CSRF. Un échec réseau pendant une écriture laisse le résultat incertain et ne déclenche aucun renvoi automatique. Les clics concurrents sont bloqués et une réponse de liste dépassée est écartée lorsque le filtre change. Le filtre suit les possibilités de l’API, qui fournit le filtrage par source et la pagination.

## Fichiers

- `frontend/src/pages/SeancesPage.jsx`, `SimulationPage.jsx` et `frontend/src/components/PreparationResult.jsx` pour les écrans, la sélection et le résultat.
- `frontend/src/lib/seanceApi.js` et `usePreparation.js` pour le contrat et les états de requête.
- `frontend/src/App.jsx`, `auth/session.js`, `components/AuthenticatedLayout.jsx`, `main.jsx` et `styles/seances.css` pour la navigation, la restauration après connexion et le thème bordeaux.
- `frontend/spec/seances.test.jsx` et `importation.test.jsx` pour les nouveaux scénarios et la stabilisation d’une attente asynchrone du test d’import. L’écran d’import garde son code existant.
- `scripts/Test-SeancesReact.ps1` et `test_seances_react_http.mjs` pour vérifier le client React, le proxy Vite, Spring Boot et la base isolée avec les deux rôles.
- `docs/sql/c3-13-results.json` pour les résultats agrégés.

## Vérifications

| Contrôle | Résultat |
|---|---|
| Tests Node frontend | 71 réussis |
| Tests React/Vitest | 51 réussis, dont 17 nouveaux |
| Suite frontend totale | 122 réussis, zéro échec ou ignoré |
| Build Vite | Réussi |
| Contrôles HTTP réels | 18 réussis avec les deux rôles |
| Navigateur intégré | Liste réelle, formulaire bordeaux, deux créations observées avec état `PREPARED` |
| SQL indépendant de la démonstration | V1 à V4, exécution importée liée à ses 4 mesures, exécution simulée avec 0 mesure et conservation de la graine signée maximale |

Le premier passage React a relevé un sélecteur ambigu et une attente instable dans le test d’import existant. La relance après correction des deux tests a réussi. Le navigateur a révélé un débordement sur la page étroite. La page a été ajustée pour que le défilement horizontal reste limité au tableau.

Relancer avec `npm --prefix frontend test` et `npm --prefix frontend run build`. Lorsque la démonstration est active, `.\scripts\Test-SeancesReact.ps1` rejoue les contrôles HTTP et crée des préparations supplémentaires uniquement sur 55439. La suite backend complète relève du passage C3-21. Le backend fusionné a été reconstruit pour exécuter les contrôles ciblés de cette étape.

## Bases PostgreSQL

La démonstration utilise Vite sur 5175, Spring Boot sur 8085 et PostgreSQL 18.7 sur 55439. Tous écoutent uniquement sur l’adresse loopback. Cette base de démonstration en tmpfs reste démarrée. Ses données de test sont temporaires.

La base principale 55432 était arrêtée et son volume persistant est resté attaché. Elle n’a pas été redémarrée et les 481 mesures du dernier relevé C3-21 n’ont pas été recomptées. Le conteneur 55434 est resté hors des opérations. Les configurations privées et les deux raccourcis ont été comparés avec leurs empreintes initiales.

## Suite

Le suivi en direct, la génération des mesures, les commandes de pilotage, le WebSocket, les modèles et les anomalies relèvent des étapes suivantes. Le rapport LaTeX, les migrations et le backend de production gardent leur version actuelle.

La sous-étape attend la validation avant le commit noreply, le push et la création d’une PR.
