# C3-19 — Services de persistance des simulations et des exécutions

## Périmètre

Branche locale : `codex/c3-19-persistance-simulations`, créée depuis
`main` / `origin/main` au commit
`efe2b837af2c9acfe1de4cd7a2732db58ee44e63`.

Référence : guide actualisé « Anomalies après C3-08B », C3-19, sections 2.2,
2.5 et 3.5. Cette tâche réutilise le schéma et les entités C3-18.
Aucune table, colonne ou migration n'est ajoutée. V1–V4 restent inchangées.

Les services sont internes au backend. Aucune route REST ni interface React
n'est ajoutée ; les routes futures restent fermées par Spring Security.
Aucun moteur de génération, relecture cadencée, commande de pilotage,
WebSocket, modèle ou règle d'anomalie BPM n'est implémenté.

## Fonctionnalités

### Création transactionnelle d'une simulation

`ExecutionService.prepareSimulation(SimulationParameters)` :

1. Identifie l'opérateur depuis le principal CardioUser authentifié.
2. Revérifie en base que le compte existe, est actif et possède le rôle
   OPERATEUR_SUIVI. L'appelant ne fournit aucun identifiant de créateur/opérateur.
3. Réutilise la validation de ConfigurationSimulation : durée/intervalle/BPM
   initial positifs, scénario existant, graine facultative. Aucun seuil clinique.
4. Enregistre une séance SIMULATED, une configuration et une exécution PREPARED
   dans une même transaction.
5. Retourne une vue détachée sans entité JPA ni information d'authentification.

La position initiale est 0, les dates de début/fin sont vides, le nombre de
mesures est 0. Les champs CSV, empreinte et bilan restent absents.
Aucune mesure n'est fabriquée. Deux créations explicites de simulation forment
deux sources distinctes, même avec les mêmes paramètres/graine ; aucun résultat
de reproductibilité du générateur n'est revendiqué.

### Réutilisation d'une séance importée

`prepareImportedExecution(seanceId)` exige une séance IMPORTED appartenant à
l'opérateur, via le contrôle SeanceAccess existant. Chaque appel crée seulement
une nouvelle exécution PREPARED.

Le fichier archivé, le SHA-256, le bilan JSONB, les compteurs et toutes les
mesures restent sur la séance existante et ne sont ni recopiés ni modifiés.
La vue relit le bilan conservé ; elle ne lance pas de validation ni d'import.
L'import CSV et la consultation de bilan existants restent disponibles pour
les deux rôles.

### Lecture et sauvegarde d'un état

`read(executionId)` vérifie l'opérateur de l'exécution et la propriété de sa
séance. La transaction est en lecture seule ; la vue détachée contient la
source, les identifiants, l'instantané, les paramètres éventuels et le bilan
d'import éventuel.

`saveState(executionId, expected, next)` conserve un instantané fourni par le
futur moteur. Il n'exécute aucune commande et ne calcule ni position ni dates.

- Verrou pessimiste de l'exécution, puis comparaison avec l'état attendu.
  Un état dépassé provoque ObjectOptimisticLockingFailureException ; aucune
  mise à jour plus récente n'est écrasée. Aucune colonne de version n'est ajoutée.
- La position est un curseur non négatif conservé tel quel. Elle ne recule pas.
  La pause et la reprise gardent la position ; l'avancement effectif vers un
  prochain point appartient au futur moteur.
- PREPARED impose position 0 et dates absentes. RUNNING/PAUSED imposent un début
  et aucune fin. STOPPED/FINISHED imposent un début et une fin >= début.
- Le début est conservé après sa première sauvegarde. Les dates LocalDateTime
  suivent la convention UTC et sont normalisées à la microseconde PostgreSQL.
- Les contrôles d'intégrité des changements enregistrables sont :

| État conservé | Nouvel instantané admis |
|---|---|
| PREPARED | Identique, ou RUNNING |
| RUNNING | RUNNING, PAUSED, STOPPED, FINISHED |
| PAUSED | PAUSED, RUNNING, STOPPED, FINISHED, sans changement de position |
| STOPPED / FINISHED | Uniquement l'instantané terminal identique |

Il s'agit de valider ce qui est stocké. Les tests fournissent explicitement les
états avancés ; aucune action « démarrer/pause/reprendre/arrêter » n'est exposée,
planifiée ou exécutée par un moteur en C3-19.

## Permissions

| Opération | Responsable des données | Opérateur de suivi |
|---|---|---|
| Import CSV et bilan de sa séance | Oui, service existant inchangé | Oui, service existant inchangé |
| Préparer une simulation / exécution | Refus | Oui |
| Lire/sauvegarder une exécution | Refus | Exécution et séance propres uniquement |

Un compte possédant les deux rôles peut utiliser les services d'exécution.
Les comptes désactivés, rôles révoqués, sessions anciennes devenues non autorisées,
principaux génériques et utilisateurs non authentifiés sont refusés.
Le refus d'une ressource inexistante ne révèle pas davantage qu'un accès interdit.
Les protections HTTP, cookies, session et CSRF restent inchangées.

## Fichiers créés et modifiés

| Fichier sous la racine du dépôt | Changement |
|---|---|
| `backend/src/main/java/ma/emsi/cardioview/backend/execution/ExecutionService.java` | Nouveau service transactionnel sécurisé |
| `backend/src/main/java/ma/emsi/cardioview/backend/execution/SimulationParameters.java` | Paramètres explicites sans identité fournie par le client |
| `backend/src/main/java/ma/emsi/cardioview/backend/execution/ExecutionView.java` | Vue détachée sans secret ou archive brute |
| `backend/src/main/java/ma/emsi/cardioview/backend/domain/ExecutionSnapshot.java` | État/position/dates cohérents et précision SQL |
| `backend/src/main/java/ma/emsi/cardioview/backend/domain/Execution.java` | Lecture d'instantané et validation de sa conservation |
| `backend/src/main/java/ma/emsi/cardioview/backend/domain/Seance.java` | Fabrique SIMULATED ; accès au CSV absent rendu sûr |
| `backend/src/main/java/ma/emsi/cardioview/backend/persistence/ExecutionRepository.java` | Recherche par opérateur et verrou SQL |
| `backend/src/test/java/ma/emsi/cardioview/backend/execution/ExecutionServiceIntegrationTest.java` | 31 tests PostgreSQL, transactions et sécurité |
| `backend/src/test/java/ma/emsi/cardioview/backend/execution/ExecutionSnapshotTest.java` | 12 tests des instantanés |
| `backend/src/test/java/ma/emsi/cardioview/backend/BootstrapTest.java` | Deux mocks repository nécessaires au démarrage sans base |
| `backend/src/test/resources/application-c3-19.yml` | Connexion dédiée 55437 |
| `tests/c3-19/docker-compose.yml` | Bases isolées C3-19 et régressions historiques |
| `scripts/Test-Executions.ps1` | Lanceur complet avec restauration de l'environnement et retrait du seul conteneur historique jetable |
| `docs/imports/c3-19-test-results.json` | Résultats agrégés réels sans données sensibles |
| Ce document | Fonctionnement, limites, reproduction et preuves |

## Tests réellement exécutés

Depuis CardioView-travail :

~~~powershell
.\scripts\Test-Executions.ps1
~~~

Le script lit le mot de passe PostgreSQL depuis le .env ignoré, sans affichage,
puis utilise :

- 55435 : base C3-18 conservée, tests propres en transactions annulées ;
- 55437 : base cardioview_test_c3_19 isolée en tmpfs, tests C3-19 avec commits
  réels, fixtures uniques et sans TRUNCATE ;
- 55436 : nouveau projet Docker unique et tmpfs pour les anciennes suites qui
  utilisent TRUNCATE/DROP ; seul ce service jetable est retiré ensuite.

Le ciblage datasource/Flyway historique est fixé explicitement à 55436.
Les propriétés prioritaires des classes C3-18/C3-19 maintiennent leurs cibles
55435/55437 avant les migrations. Aucune URL de test ne vise 55432 ou 55434.

Commande Maven effective : `mvn -B -o -pl backend test`, avec
`cardioview.integration=true`, `cardioview.c318.integration=true`,
`cardioview.c319.integration=true`, les URL isolées et le chemin local du
CSV BIDMC pour le test de référence.

Résultat : **BUILD SUCCESS — 175 tests, 0 échec, 0 erreur, 0 ignoré**.

| Ensemble | Réussis |
|---|---:|
| ExecutionServiceIntegrationTest (C3-19) | 31 |
| ExecutionSnapshotTest (C3-19) | 12 |
| Régressions backend existantes, dont C3-18 | 132 |
| **Total** | **175** |

Les tests frontend ne sont pas réexécutés : aucun fichier frontend n'est changé.
Les tests de service utilisent un principal de sécurité construit depuis les
comptes PostgreSQL de fixture ; les tests HTTP existants vérifient également
les vraies connexions, sessions, cookies, CSRF et imports.

Scénarios vérifiés :
- commit de la séance/configuration/exécution initiale et relecture JPA ;
- sauvegarde puis relecture des états, positions et dates ;
- rejet des paramètres et instantanés incohérents sans modification persistée ;
- source IMPORTED conservée, bilan réel 7 lignes / 4 acceptées / 3 rejetées ;
- deux exécutions de la même séance, aucun changement de l'archive/bilan/mesures ;
- refus anonyme, mauvais rôle, autre propriétaire, compte désactivé, rôle révoqué
  et principal non CardioUser ; accès autorisé aux deux rôles pour l'import ;
- deux écritures concurrentes : un commit et un conflit, sans écrasement ;
- panne SQL déclenchée après vérification que séance et configuration ont déjà
  été insérées : rollback complet sans source ni configuration orpheline ;
- panne SQL pendant l'enregistrement d'état : ancien état conservé ;
- contraintes SQL et relations JPA V4 couvertes par les 31 tests C3-18 conservés.

Les erreurs SQL des pannes forcées dans le log sont attendues et font partie
des assertions de rollback. Des trous dans les séquences d'identifiants après
rollback sont normaux ; aucune ligne préexistante n'est perdue.

## Vérifications PostgreSQL

Les instantanés READ ONLY avant/après sont identiques, y compris les empreintes
agrégées des cinq tables métier, les comptes et migrations.

| Base protégée | Séances | Mesures | Migrations | Résultat |
|---|---:|---:|---|---|
| 55432 | 1 | **481** | V1–V3 | Inchangée |
| 55434 | 5 | **495** | V1–V3 | Inchangée |

Aucune migration V4 n'est exécutée sur ces bases ; aucun service local existant
n'est relancé avec le nouveau code. Les fichiers privés et les deux raccourcis
locaux non suivis sont identiques à leurs empreintes initiales.

La lecture SQL de la base de tests 55437 montre uniquement des fixtures :
31 séances, dont 24 simulées, 26 exécutions, 24 configurations.
**0 configuration orpheline, 0 source incohérente, 0 mesure simulée générée**.
Une séance importée possède plusieurs exécutions. V1–V4 y sont appliquées.
Ces nombres sont des observations du premier passage et peuvent augmenter
lors d'une réexécution conservant le conteneur de test.

Preuves locales ignorées : `tmp/c3-19/backend-tests.log`, instantanés
`main-before/after.json`, `demo-before/after.json`,
`test-results.json` et `preserved-files.json`.
Rapports JUnit : `backend/target/surefire-reports/`.
La preuve agrégée publiable est `docs/imports/c3-19-test-results.json`.

## Arrêt et suite

C3-19 s'arrête ici. Restent les vérifications C3-20 prévues, les API futures,
la génération IoT, le pilotage, la relecture cadencée, le WebSocket, ARIMA,
XGBoost et les anomalies BPM aux étapes autorisées correspondantes.

## Vérification avant publication — 1 décembre 2026

Le développement C3-19 et ses résultats ont été validés par Yasmine.
La suite backend complète a été relancée : **175 tests réussis, aucun échec,
erreur ou test ignoré**. Le code validé et les tests sont restés inchangés
pendant cette vérification.

Les snapshots des bases protégées sont identiques avant/après : 481 mesures
sur 55432, 495 sur 55434, migrations V1–V3 inchangées. Aucun secret local ni
fichier temporaire n'a été détecté dans les 15 fichiers préparés.
Les observations SQL de la preuve JSON correspondent au dernier passage ;
les comptages du premier passage ci-dessus restent une référence historique.

Le commit local noreply, le push non destructif de cette seule branche et la
création de sa PR vers main sont autorisés. Le merge reste réalisé par Yasmine.
Le rapport LaTeX est inchangé.
