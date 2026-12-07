# C3-21 — Première étape de l’API REST

Branche `codex/c3-21-api-rest`, basée sur `fdc257cd67d51d0b67eadeacc64e0ddfa6ff3d74`. Les PR nº 12 (C3-19) et nº 13 (C3-20) sont intégrées.

## Routes et autorisations

Les chemins ci-dessous correspondent à Spring Boot. Le client React existant ajoute déjà le préfixe `/api`.

| Méthode et chemin | Résultat | Accès |
|---|---|---|
| `GET /seances` | `200` avec une page de résumés | Opérateur de suivi, séances dont il est créateur |
| `POST /simulations` | `201` avec l’exécution préparée et sa configuration | Opérateur de suivi authentifié |
| `POST /seances/{id}/executions` | `201` avec une nouvelle exécution préparée | Opérateur de suivi, séance importée dont il est créateur |

Un compte qui cumule les deux rôles possède ces droits. Le Responsable des données conserve ses routes d’import et de bilan existantes. Spring Security contrôle le rôle et rafraîchit les droits du compte. Le service C3-19 contrôle aussi l’opérateur et la propriété de la séance. Les écritures utilisent le cookie de session et un jeton CSRF valide.

### Liste des séances

Paramètres facultatifs

- `source` vaut `IMPORTED` ou `SIMULATED`. Sans filtre, la liste contient les deux sources.
- `page` commence à 0. `size` vaut 20 par défaut et accepte 1 à 100.

Le résultat contient `content`, `page`, `size` et `hasNext`. Le tri va de la création la plus récente à la plus ancienne, puis de l’identifiant le plus élevé au plus bas en cas d’égalité. Une page vide contient `content: []` et `hasNext: false`.

Chaque résumé fournit `id`, `source`, `dateCreation` en UTC, `nomFichier` éventuellement nul, `nbMesures` et `dureeSecondes`. La durée correspond au dernier temps écoulé stocké pour un import et à la durée configurée pour une simulation. Elle peut être nulle si aucune durée n’est disponible. La lecture sélectionne ces colonnes et évite de charger les archives CSV et les bilans.

### Simulation préparée

Envoyer un corps `application/json`, par exemple

~~~json
{"dureeSecondes":120,"intervalleSecondes":2,"scenario":"STABLE","bpmInitial":75.125,"graine":42}
~~~

La durée et l’intervalle sont des entiers positifs sur 32 bits. Le BPM initial est un décimal positif représentable dans PostgreSQL. Le scénario vaut `STABLE`, `HAUSSE` ou `BAISSE`. La graine est un entier signé sur 64 bits, omis ou nul si inutilisé. Les champs supplémentaires sont refusés.

C3-19 enregistre dans une seule transaction la séance simulée, sa configuration et son exécution. L’exécution est enregistrée dans l’état `PREPARED`, position 0, dates nulles et zéro mesure.

### Exécution préparée d’une séance importée

Envoyer le POST avec l’identifiant positif de la séance et sans corps. Chaque succès crée une exécution distincte qui référence la séance et ses mesures existantes. Le serveur déduit l’identité de la session authentifiée.

Les deux créations retournent la vue C3-19 avec `id`, `seanceId`, `operateurId`, `source`, `etat` (contenant `etat`, `positionCourante`, `dateDebut` et `dateFin`), `configuration` et `bilanImport`. Le bilan est présent pour l’exécution importée et la configuration pour la simulation. Les réponses portent `Cache-Control: no-store`. Le corps `201` fournit les identifiants nécessaires à l’interface.

### Erreurs

| HTTP | Code JSON | Situation |
|---|---|---|
| `400` | `INVALID_REQUEST` | Paramètre, identifiant ou JSON invalide |
| `401` | `AUTHENTICATION_REQUIRED` | Session nécessaire ou compte désactivé |
| `403` | `ACCESS_DENIED` | Rôle insuffisant, CSRF refusé, séance tierce ou inexistante |
| `409` | `INCOMPATIBLE_SESSION_SOURCE` | Tentative de préparer une exécution importée sur sa propre séance simulée |
| `415` | `UNSUPPORTED_MEDIA_TYPE` | Format HTTP incompatible |

Les erreurs renvoient `code` et `message`. Spring Security peut renvoyer `403` pour un POST sans jeton avant de contrôler l’authentification. Une séance tierce et une séance inexistante ont le même refus.

## Intégration React

Brancher la page des séances et ses filtres sur le client HTTP commun, puis afficher les états chargement, liste vide et erreur. Envoyer le formulaire de simulation en JSON et utiliser les deux identifiants renvoyés par les créations. Pour une séance importée, ajouter une action de préparation et conserver l’exécution retournée. Le client commun envoie les cookies, récupère le CSRF et traite les sessions expirées. Éviter le rejeu automatique des POST après un délai réseau car une exécution distincte peut déjà avoir été créée.

Le raccordement des écrans, la liste des mesures, l’historique, les commandes de pilotage et les flux temps réel relèvent des étapes suivantes.

## Fichiers et vérifications

- `SeanceController`, `SeanceListService` et `SeanceRepository` servent la liste paginée depuis une projection SQL.
- `PreparationController` valide les entrées et appelle `ExecutionService`. Le service signale une source incompatible avec une erreur dédiée.
- `SecurityConfig` ouvre les trois méthodes aux Opérateurs de suivi. `ApiErrorHandler` utilise le contrat JSON existant pour les entrées invalides et les formats incompatibles.
- `PreparationApiIntegrationTest` teste les routes avec MockMvc, la chaîne Spring Security, de vraies sessions de test et PostgreSQL. Les tests HTTP sur Tomcat des étapes précédentes sont également rejoués.
- `Test-SqlVerification.ps1` et `test_sql_verification.py` réutilisent l’environnement jetable C3-20 et ajoutent une base distincte pour la suite C3-21.

Exécution depuis la racine du dépôt

~~~powershell
.\scripts\Test-SqlVerification.ps1 -IncludeRest
~~~

**225 tests réussis, 0 échec, 0 erreur, 0 ignoré**. Les 20 cas REST couvrent la pagination et le filtre, la propriété, les rôles, les refus CSRF, le compte désactivé, les erreurs HTTP structurées et les écritures réelles. Les 205 régressions incluent le scénario SQL C3-20. La preuve agrégée est dans `docs/sql/c3-21-results.json`.

Flyway a appliqué V1 à V4 sur la nouvelle base de test `cardioview_test_c3_21` du serveur jetable 55438. Le serveur a été retiré après les tests. Sur 55432, les relevés en lecture seule avant et après les tests confirment les 481 mesures et les mêmes empreintes. Cette base reste en V3 et l’utilisation des nouvelles routes sur elle nécessitera V4. Les données de 55434 restent non vérifiées et son conteneur n’a pas été ciblé.

Le frontend React, les migrations et le rapport LaTeX gardent leur version existante. Le démarrage d’un moteur, les commandes, le WebSocket et les analyses restent à leurs étapes prévues.
