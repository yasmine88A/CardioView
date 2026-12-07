# C3-12 — Lecture cadencée des mesures importées

## Relecture et cadence

Une exécution préparée pour une séance CSV utilise le même planificateur, les mêmes transitions et les mêmes verrous que la simulation C3-11. Le backend lit les mesures dans PostgreSQL par temps écoulé croissant, avec un point d’avance par exécution. Chaque exécution a son propre curseur, même si plusieurs relisent la même séance.

Les échéances sont calculées depuis le début de la relecture, selon les temps écoulés stockés. Un premier point à 0,250 s est donc relu à 0,250 s. Chaque délai décimal est arrondi vers le haut à la nanoseconde pour la planification. Les valeurs d’origine restent intactes. Un rappel arrivé en retard peut rattraper des points, qui conservent leurs temps CSV. L’avancement au dernier point et l’état `FINISHED` sont enregistrés ensemble dans l’instantané de l’exécution.

`positionCourante` compte les points relus. Elle sert à retrouver le prochain point même si des lignes CSV rejetées ont laissé des trous dans `indexMesure`. Seuls l’état, la position et les dates de l’exécution sont écrits lors de la relecture. Les lignes de `mesure` conservent leurs identifiants, leurs valeurs BPM, leurs temps et leurs numéros de ligne.

En pause, la position et le reste du délai sont conservés tant que le moteur reste en mémoire. Après une interruption du backend, un opérateur peut mettre en pause une exécution encore marquée `RUNNING`, puis reprendre depuis la dernière position enregistrée. Après cette reconstruction, le délai repart de l’écart CSV complet entre le dernier point relu et le suivant, car le délai partiel n’est pas enregistré. Si la position est zéro, le temps du premier point est repris depuis zéro. Ce pilotage cible une instance du backend par base, comme C3-11.

## API

L’opérateur propriétaire prépare une relecture avec `POST /seances/{id}/executions`, puis utilise les commandes C3-11 sur l’identifiant de l’exécution. Les POST conservent le cookie de session et le jeton CSRF.

| Route | Effet |
| --- | --- |
| `POST /executions/{id}/demarrer` | Passe de `PREPARED` à `RUNNING` |
| `POST /executions/{id}/pause` | Passe de `RUNNING` à `PAUSED` sans avancer le curseur |
| `POST /executions/{id}/reprendre` | Continue une exécution `PAUSED` à la mesure suivante |
| `POST /executions/{id}/arreter` | Passe de `RUNNING` ou `PAUSED` à `STOPPED` |
| `GET /executions/{id}` | Consulte l’instantané et, après au moins un point relu, `derniereMesureRelue` |

`derniereMesureRelue` présente la dernière mesure d’origine correspondant à la position enregistrée, avec `id`, `indexMesure`, `elapsedSeconds`, `bpm`, `qualite` et `csvLineNumber`. Il s’agit d’une consultation du point courant. Si un client consulte l’API plus lentement que la cadence, il peut observer un saut de position.

Une commande d’état invalide renvoie `409 INVALID_EXECUTION_TRANSITION`. Une séance vide est refusée par `409 REPLAY_NO_MEASUREMENTS` et reste `PREPARED`. Une reprise avec une position sans point suivant renvoie `409 REPLAY_POSITION_UNAVAILABLE`. Un délai hors de la plage de l’horloge est refusé par `409 REPLAY_TIMELINE_UNSUPPORTED` avant l’écriture de l’état. Le refus du planificateur renvoie `503 REPLAY_UNAVAILABLE`. Les règles d’accès de C3-11 s’appliquent aussi à la consultation du dernier point.

## Vérification

Depuis le dossier de travail, avec Docker Desktop et Java 21.

```powershell
.\scripts\Test-SqlVerification.ps1 -IncludePilotage
```

Ce mode crée un PostgreSQL jetable en tmpfs sur `55438` et le retire à la fin. Il ne contacte pas `55432`, `55434`, `55439` ou `55441`. Les tests de relecture utilisent une horloge virtuelle. Ils comparent les états et dates à PostgreSQL, vérifient l’ordre et les valeurs CSV, les refus d’accès, l’absence de doublons et la reconstruction après interruption.

Le 7 décembre 2026, **278 tests backend** ont réussi, dont 9 tests unitaires de relecture et 21 tests d’intégration du pilotage (dont 9 parcours de relecture). **28 tests IoT** et **122 tests frontend** ont réussi, ainsi que le build Vite. Aucun test n’a échoué ou été ignoré. Flyway a appliqué V1 à V4 sur la base jetable puis le banc a retiré son conteneur.

Dans le test avec une ligne CSV rejetée, les trois points ont été relus aux temps 0,250 s, 1,375 s et 3,125 s, avec leurs index d’origine 0, 2 et 3. L’exécution est passée à la position 3 et à l’état FINISHED au dernier point. La comparaison SQL avant/après a confirmé que toutes les lignes d’origine étaient identiques. Le test de reprise a simulé la perte du planificateur en repartant d’un instantané déjà enregistré dans PostgreSQL.

## Fichiers C3-12

- `ImportedReplay.java`, `ReplayMeasurement.java` et `MesureRepository.java` lisent les données initiales et le point courant.
- `ExecutionPilotage.java`, `ExecutionProgress.java` et `ExecutionScheduler.java` remplacent les classes de pilotage, de progression et de planification précédemment nommées `Simulation*`. `ExecutionTimeline.java` réunit les deux sources sous le même cycle. `SimulationTimeline.java` raccorde le générateur C3-10 à ce cycle.
- `ExecutionService.java`, `ExecutionController.java` et `ExecutionView.java` relient les commandes existantes à la relecture et exposent le point courant.
- `ImportedReplayTest.java`, `ExecutionPilotageApiIntegrationTest.java` et `BootstrapTest.java` couvrent la relecture et les régressions. `scripts/test_sql_verification.py` identifie désormais la vérification C3-12.
