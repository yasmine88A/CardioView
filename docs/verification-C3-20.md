# C3-20 — Vérifications SQL des imports, simulations et exécutions

Vérification du 7 décembre 2026. Branche `codex/c3-20-verifications-sql`,
créée depuis `main` synchronisée au commit
`d22530a9d0a75c3a800c9cfd412786c3e271ae00`.
La PR nº 12 est fusionnée ; son commit C3-19 `64b9d11` est bien présent.

Référence : guide actualisé « Anomalies après C3-08B », section 3.5, C3-20.
Le guide cite importation, arrêt, relecture multiple et absence de doublons.
Cette tâche vérifie les possibilités effectivement disponibles, sans créer
le moteur ou les commandes manquants.

## Périmètre et limites fonctionnelles

- L'import CSV, les configurations et les enregistrements d'exécution sont
  créés par les services métier existants, avec leurs vraies transactions.
- Les requêtes SQL vérifient les données réellement conservées.
- L'état STOPPED est un **instantané fourni explicitement par le test** au
  service de persistance C3-19. Aucune commande d'arrêt réelle n'existe encore.
- Deux exécutions indépendantes d'une même séance sont vérifiées ; aucune
  relecture cadencée de points n'est présentée comme fonctionnelle.
- Aucun code applicatif, frontend, modèle, WebSocket, règle d'anomalie BPM,
  migration ou rapport LaTeX n'est modifié.

## Environnement de test jetable

Un seul nouveau serveur PostgreSQL 18.7 en tmpfs est créé sur **55438**, avec
un nom de projet Docker unique. Il contient des bases séparées :

| Base isolée | Usage |
|---|---|
| cardioview_test_c3_20 | Scénario et preuves SQL C3-20 |
| cardioview_test_c3_07 | Régressions historiques import/authentification |
| cardioview_test_c3_18 | Régressions des entités et contraintes V4 |
| cardioview_test_c3_19 | Régressions transactionnelles et permissions C3-19 |
| cardioview_test_c3_18_upgrade_* | Ancien test de migration V3 peuplée → V4 |

Les suites C3-18/C3-19 réutilisent maintenant un support de ciblage de test :
`IsolatedPostgres`. Les ports par défaut 55435/55437 restent compatibles avec
les anciens lanceurs, et `cardioview.test.port=55438` redirige ce passage.
Le port, le nom de base et l'adresse loopback sont contrôlés avant Flyway.
Les ports 55432/55434/55433/5432 et les cibles invalides sont rejetés par les
nouveaux tests de garde. Le runner impose aussi la cible historique sur 55438.

Aucun conteneur arrêté de C3-18/C3-19 n'est redémarré pour ces tests.
Les V1–V4 sont appliquées uniquement dans le serveur jetable.
Le serveur, ses fixtures et son réseau sont retirés après conservation des preuves.

## Tests effectivement exécutés

Depuis la racine de CardioView-travail :

~~~powershell
.\scripts\Test-SqlVerification.ps1
~~~

Le lanceur configure Java 21, lit le secret PostgreSQL local sans l'afficher,
puis appelle Maven en mode hors ligne avec les quatre suites d'intégration
activées et `cardioview.test.port=55438`. Les variables du terminal sont
restaurées ; aucun secret n'est transmis en argument.

**Dernier passage : BUILD SUCCESS — 205 tests, 0 échec, 0 erreur, 0 ignoré.**

| Ensemble | Tests réussis |
|---|---:|
| SqlVerificationIntegrationTest : scénario, SQL et rejets de contraintes | 21 |
| IsolatedPostgresTest : garde des cibles de test | 9 |
| Régressions backend existantes C3-01 à C3-19 | 175 |
| **Total** | **205** |

Les 175 régressions incluent les vrais tests HTTP/Tomcat, sessions, CSRF,
autorisations, import, rollbacks et concurrence déjà présents.
Le test du fichier réel BIDMC est également exécuté depuis son emplacement
local ignoré par Git. Le frontend inchangé n'a pas été retesté.

Le premier passage avait 1 échec sur 205 : l'assertion du nouveau test comparait
des nœuds JSON Java Long avec les Integer issus de la lecture JSONB.
L'attendu est maintenant normalisé par sérialisation/lecture JSON, sans
perte des valeurs ni modification du backend. La suite complète a ensuite
été rejouée sur un nouveau serveur jetable : les 205 tests réussissent.
Les logs du premier et du dernier passage restent séparés dans tmp/c3-20.

## Requêtes SQL et résultats réels

### Fichiers SQL conservés

- `database/verify-c3-20.sql` : une requête SELECT produisant la preuve JSON
  des migrations, séances, mesures, configurations, exécutions et contraintes.
- `database/verify-protected-postgresql.sql` : SELECT agrégé de protection,
  limité aux compteurs et empreintes de tables ; aucune donnée de connexion
  individuelle ou archive brute n'est exportée.

Le premier SELECT est exécuté dans une transaction en lecture seule par JUnit,
puis **indépendamment avec psql**, sous la forme :

~~~sql
BEGIN READ ONLY;
-- contenu de database/verify-c3-20.sql
ROLLBACK;
~~~

Le runner compare les deux résultats JSON : ils sont identiques.
Le résultat psql brut reste dans le dossier local de preuve.
La copie structurée publiable et les résultats des tests sont conservés dans
`docs/sql/c3-20-results.json`, champ `sql`.

### Import CSV et bilan

Fichier de fixture existant : `tests/fixtures/csv/c3-06-mixed.csv`.
Les valeurs sont celles du test contrôlé, et non des mesures nouvellement
inventées pour l'application. Les colonnes utilisées sont Time [s] et HR ;
la colonne PULSE n'est pas substituée à HR.

| Contrôle SQL | Résultat observé |
|---|---|
| Source / fichier | IMPORTED / c3-06-mixed.csv |
| Lignes lues / acceptées / rejetées | **7 / 4 / 3** |
| Mesures conservées | **4** |
| Détails de rejet du bilan | **3** |
| Motifs | MISSING_VALUE, NON_NUMERIC_VALUE, DUPLICATE_TIME |
| SHA-256 de l'archive égal à celui du reçu | Oui |
| Octets archivés identiques au CSV original | Oui, assertion JDBC |
| Compteurs SQL, bilan JSONB et reçu cohérents | Oui |
| Réimport | ALREADY_IMPORTED, même séance, 0 nouvelle mesure |
| CSV bloquant | REJECTED, aucun changement des lignes préexistantes |

Les index source 0, 3, 5, 6 et leurs BPM 94, 95, 96, 97 sont relus dans
PostgreSQL. Les lignes rejetées ne sont pas renumérotées silencieusement.

### Configuration et exécutions

| Contrôle SQL | Résultat observé |
|---|---|
| Séances | **2** : une importée, une simulée |
| Mesures | **4**, toutes sur la séance importée |
| Configuration simulée | **1** : 120 s, intervalle 2 s, STABLE, BPM initial 75.125, graine 42 |
| Exécution simulée | PREPARED, position 0, dates absentes |
| Exécutions sur la séance importée | **2**, identifiants distincts et même seance_id |
| Première exécution importée | Instantané STOPPED, position 3, début/fin persistés |
| Deuxième exécution importée | PREPARED, position 0, indépendante |
| Configuration partagée entre exécutions | **0** |
| Configuration orpheline | **0** |
| Source séance/exécution incohérente | **0** |
| Mesure simulée générée | **0** |

Les instants et la différence de quatre secondes utilisés dans le test sont
des données contrôlées de persistance, pas une mesure de cadence ou de délai
d'arrêt réel. Les paramètres de simulation sont seulement enregistrés.

La séance importée, son bilan, son archive et les quatre mesures sont comparés
avant/après préparation de deux exécutions et conservation des états.
Aucun point d'origine n'est copié, remplacé ou supprimé.

### Contraintes et intégrité

Les 16 indicateurs d'intégrité de la requête SQL valent tous **0** :
relations orphelines, doublons d'index/temps/import, configuration partagée,
source ou configuration incohérente, compteurs de bilan divergents et
instantanés invalides. Les clés et contraintes retournées par pg_constraint
sont toutes validées.

**15 écritures incohérentes sont réellement tentées et refusées**, chacune
dans une transaction annulée. Les huit tables métier sont comparées avant/après.

| SQLSTATE attendu et observé | Cas vérifiés |
|---|---|
| 23505 — unicité | Index de mesure, temps, fichier par créateur, configuration partagée |
| 23503 — clé étrangère | Séance inexistante, opérateur inexistant, couple séance/source incohérent |
| 23514 — CHECK | Configuration absente, état invalide, position négative, durée nulle, dates inversées, compteurs incohérents, bilan bloquant, BPM égal à zéro |

Les noms exacts des contraintes refusant chaque tentative sont conservés dans
`constraintRejections` de la preuve JSON. Les séquences peuvent consommer
des identifiants lors d'un rejet ; cela ne représente aucune ligne perdue.

## Bases protégées et fichiers privés

### 55432 — vérifié en lecture seule

La base principale conserve **1 séance et 481 mesures**.
Les compteurs, migrations V1–V3 et empreintes agrégées des cinq tables métier
sont identiques avant/après les tests et à la vérification précédente.
Aucune migration V4, écriture ou procédure de nettoyage ne l'a ciblée.

### 55434 — contrôle non exécuté, avec accord de Yasmine

Au début de la tâche, le conteneur de démonstration était arrêté.
Son stockage était configuré en tmpfs, sans volume persistant.
Aucune sauvegarde des 495 mesures n'a été identifiée ; Yasmine a demandé de
continuer C3-20 **sans toucher 55434**.

Le runner n'y effectue aucun accès, redémarrage, nettoyage ou réimport.
**La présence actuelle des 495 mesures n'est donc pas confirmée.**
Aucune donnée de démonstration n'est reconstituée pour produire un résultat
artificiellement positif. Un éventuel examen de récupération reste séparé.

Les configurations privées et les deux raccourcis locaux sont conservés
à l'identique. Les instantanés détaillés et journaux restent dans tmp/,
ignoré par Git ; la preuve publique n'exporte pas les empreintes de comptes.

## Fichiers créés et modifiés

| Fichier / groupe sous la racine | Changement |
|---|---|
| `database/verify-c3-20.sql` | Vérifications métier en lecture seule |
| `database/verify-protected-postgresql.sql` | Compteurs et empreintes agrégées de protection |
| `backend/src/test/java/.../verification/SqlVerificationIntegrationTest.java` | 21 tests SQL/scénario |
| `backend/src/test/java/.../support/IsolatedPostgres.java` | Ciblage isolé avant migration |
| `backend/src/test/java/.../support/IsolatedPostgresTest.java` | 9 tests des cibles |
| `ExecutionPersistenceTest.java`, `PersistenceMigrationTest.java`, `ExecutionServiceIntegrationTest.java` | Trois suites existantes : ciblage configurable, assertions métier conservées |
| `tests/c3-20/docker-compose.yml` | Serveur tmpfs dédié 55438 |
| `scripts/Test-SqlVerification.ps1` | Commande de lancement avec Java 21 |
| `scripts/test_sql_verification.py` | Exécution, psql indépendant, preuve et retrait de l'instance jetable |
| `docs/sql/c3-20-results.json` | Résultats effectifs structurés |
| Ce document | Périmètre, limites et reproduction |

## Contrôles reportés et arrêt

| Contrôle non exécuté | Raison / étape |
|---|---|
| Arrêt réel d'un moteur en cours | Commandes non implémentées ; C3-11 |
| Relecture cadencée et absence de nouveaux points après arrêt réel | Moteur de relecture non implémenté ; C3-12 après C3-11 |
| Démonstration 55434 et ses 495 mesures | Conteneur arrêté et instruction de ne pas y toucher |

Aucun test d'arrêt réel ou de streaming n'est compté comme réussi.
Le résultat de 205 tests réussis ne remplace pas ces contrôles fonctionnels
reportés. Aucun modèle ARIMA/XGBoost, WebSocket ou indicateur d'anomalie BPM
n'est développé.

Arrêt après C3-20, sans staging, commit, push ni PR. Après validation explicite
de C3-20, Yasmine autorise déjà les derniers contrôles, le commit noreply,
le push de la branche et la PR vers main, sans nouvelle autorisation de tâche.
Le merge restera réalisé par Yasmine.
