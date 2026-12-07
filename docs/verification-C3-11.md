# C3-11 — Pilotage des exécutions

> Ce compte rendu décrit C3-11. Les commandes des séances importées et leur reprise sont décrites dans [la vérification C3-12](verification-C3-12.md).

## Contrat REST

L’opérateur authentifié peut piloter les exécutions simulées dont il est propriétaire. Les POST utilisent la session et le jeton CSRF existants. Chaque succès renvoie `200` et la vue `ExecutionView` déjà utilisée pour la préparation, avec `Cache-Control: no-store`.

| Méthode et chemin Spring Boot | État initial autorisé | État résultant |
| --- | --- | --- |
| `GET /executions/{id}` | Tout état d’une exécution accessible | Lecture de l’état courant |
| `POST /executions/{id}/demarrer` | `PREPARED` | `RUNNING` |
| `POST /executions/{id}/pause` | `RUNNING` | `PAUSED` |
| `POST /executions/{id}/reprendre` | `PAUSED` | `RUNNING` |
| `POST /executions/{id}/arreter` | `RUNNING` ou `PAUSED` | `STOPPED` |

Les quatre POST s’envoient sans corps. Le proxy React ajoute le préfixe `/api` pour les clients de même origine. Aucun bouton n’est requis pour conserver les parcours React C3-13.

- `400 INVALID_REQUEST` pour un identifiant invalide.
- `401 AUTHENTICATION_REQUIRED` lorsqu’une session est requise. Spring Security peut renvoyer `403` avant l’authentification pour un POST sans CSRF valide.
- `403 ACCESS_DENIED` pour un rôle insuffisant, un CSRF invalide ou une exécution inexistante ou appartenant à un autre opérateur.
- `409 INVALID_EXECUTION_TRANSITION` pour une commande répétée à état inchangé ou une transition interdite. `409 INCOMPATIBLE_EXECUTION_SOURCE` pour une commande de pilotage sur une exécution importée.
- `409 EXECUTION_INTERRUPTED` pour une pause ou une reprise lorsque le moteur a été perdu, par exemple après un redémarrage du backend. L’opérateur peut encore arrêter l’exécution en conservant son dernier état de progression.
- `503 SIMULATION_UNAVAILABLE` si le planificateur est indisponible au démarrage ou à la reprise. Le service tente d’enregistrer `STOPPED` à la position courante.

## Progression et persistance

`simulation-core` partage la séquence et les échéances C3-10 avec le simulateur IoT et le backend. Le calcul des BPM et les résultats des graines restent identiques. C3-11 exécute la planification dans le backend pour coordonner les commandes et les écritures de progression. Les BPM simulés sont générés en mémoire. La position est le nombre de points traités et l’index du prochain point. Le premier point incrémente la position de 0 à 1.

Le démarrage enregistre la date de début UTC. La pause conserve la position, l’état de la séquence et le temps restant avant le prochain point. L’arrêt conserve la position et la date de début, fixe une date de fin UTC et annule la planification. À l’échéance de la durée, le moteur enregistre automatiquement `FINISHED`. Un dernier point exactement à cette échéance est compté dans la même transaction que la fin.

Une commande vérifie les droits et l’état courant sous verrou SQL. Le commit précède l’application à la planification et les rappels obsolètes sont écartés. Chaque mise à jour du moteur vérifie encore l’état attendu sous verrou. Une interruption du processus conserve le dernier instantané en base. La planification n’est pas reconstruite au redémarrage. Les mesures ne sont pas ajoutées à `mesure`, et la relecture des fichiers existants et les flux WebSocket sont réservés aux étapes suivantes.

## Relancer les vérifications

Depuis `CardioView-travail`, avec Docker Desktop et Java 21 disponibles.

```powershell
.\scripts\Test-SqlVerification.ps1 -IncludePilotage
```

Le banc vérifie que le port de test `55438` est libre, crée un PostgreSQL jetable en tmpfs, active les suites de régression et retire son propre conteneur. Ce mode n’interroge aucune des bases protégées. Les résultats détaillés sont conservés sous `tmp/c3-20`. Les contrôles C3-11 créent une nouvelle simulation, vérifient les réponses REST et interrogent PostgreSQL pour comparer les états, les dates et les positions avant et après chaque commande.

Le 7 décembre 2026, **261 tests backend** ont réussi, dont 21 cas de la matrice de transitions, 13 cas REST avec PostgreSQL et 2 contrôles supplémentaires des ports protégés. **28 tests IoT** et **122 tests frontend** ont réussi. Le build Vite a réussi. Aucune suite n’a signalé d’échec, d’erreur ou de test ignoré.

Un essai HTTP réel avec le JAR packagé sur 18091 et un second PostgreSQL jetable sur 55438 a confirmé la pause à la position 1, la reprise et l’arrêt à la position 1. Une seconde exécution est arrivée à l’état FINISHED à la position 2. La lecture SQL a retrouvé V1 à V4 et zéro mesure artificielle persistée. Les deux conteneurs de test ont été retirés.

## Fichiers C3-11

- `backend/.../execution/ExecutionCommand.java`, `ExecutionConflict.java`, `ExecutionController.java`, `ExecutionService.java`, `SimulationPilotage.java`, `SimulationProgress.java` et `SimulationScheduler.java` portent les commandes, la lecture, la planification et les écritures transactionnelles. `SecurityConfig.java` applique les permissions et `Execution.java` ainsi qu’`ExecutionSnapshot.java` documentent les invariants réutilisés.
- `simulation-core/pom.xml` et les trois classes `BpmSequence`, `SimulationParameters` et `SimulatedMeasurement` partagent le calcul. Les deux dernières classes proviennent du module IoT. `BpmGenerator.java` délègue son calcul au cœur commun.
- `ExecutionCommandTest.java`, `ExecutionPilotageApiIntegrationTest.java` et `IsolatedPostgresTest.java` vérifient les transitions, les permissions, les écritures et l’isolation. `BpmGeneratorTest.java` utilise les types partagés.
- `pom.xml`, `backend/pom.xml`, `iot-simulator/pom.xml`, `README.md`, `tests/README.md`, `scripts/Import-Csv.ps1`, `Validate-Csv.ps1`, `New-LocalAccount.ps1`, `Test-Executions.ps1`, `Test-Persistence.ps1`, `Test-SqlVerification.ps1` et `test_sql_verification.py` intègrent le module au réacteur Maven et conservent les points d’entrée existants.
