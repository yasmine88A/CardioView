# C3-07 — Enregistrement transactionnel PostgreSQL

## Livrable et limites

C3-06 a été explicitement validée par Yasmine. C3-07 réutilise son validateur et
ajoute les entités, repositories, migration et service transactionnel nécessaires
aux séances importées. La réalisation reste limitée à l'import backend et à sa
commande locale. Aucune interface React C3-08, route HTTP d'import, authentification,
simulation ou exécution de suivi n'a été développée.

Le diagramme détaillé a été relu, y compris la figure 3.1 du PDF de conception.
Le sous-ensemble implémenté est **Utilisateur 1 → 0..N Seance 1 → 0..N Mesure**,
avec propriétaire obligatoire du côté séance et mesure. Les classes et associations
des étapes futures restent hors de cette livraison. Les temps/HR utilisent une
représentation décimale exacte, annoncée avant codage et documentée dans le
[contrat d'import](import-transactionnel.md), sans modifier le rapport LaTeX.

## Fichiers créés ou modifiés

| Emplacement | Travail réalisé |
| --- | --- |
| `backend/src/main/java/.../backend/domain/` | `Utilisateur`, `Seance`, `Mesure`, `SourceType` et leurs associations JPA |
| `backend/src/main/java/.../backend/persistence/` | Trois repositories ; verrou du créateur et recherche du fichier déjà importé |
| `backend/src/main/java/.../backend/importation/` | Coordinateur de validation, transaction séparée, requête interne validée et reçu d'import |
| `backend/src/main/java/.../tools/CsvImportCli.java` | Commande locale utilisant Spring/JPA, sans serveur HTTP |
| `backend/src/main/resources/db/migration/V2__imported_sessions_and_measurements.sql` | Trois tables, deux séquences et contraintes SQL |
| `backend/src/main/resources/application.yml` | Insertions Hibernate groupées par 50 |
| `backend/src/main/java/.../backend/csv/ValidatedCsvRow.java` et `CsvValidationService.java` | Ajout de l'index logique source, conservé avant filtrage des rejets |
| `backend/src/test/java/.../importation/` | 5 tests unitaires et 14 tests PostgreSQL réels |
| `backend/src/test/java/.../BootstrapTest.java` | Double du port de persistance pour les tests de démarrage sans base |
| `backend/src/test/java/.../csv/CsvValidationServiceTest.java` | Contrôle de la distinction index logique / ligne physique |
| `backend/src/test/resources/application-integration.yml` | Connexion à la base éphémère dédiée |
| `docker-compose.yml` | Service PostgreSQL de test sur 55433, isolé et éphémère |
| `scripts/Import-Csv.ps1` | Compilation puis exécution de la vraie commande d'import |
| `scripts/verify_stored_bidmc.py` | Comparaison indépendante du CSV original et de l'export SQL |
| `database/verify-import.sql` | Contrôles SQL en lecture seule |
| `docs/imports/` | Reçus, métadonnées SQL, contrôles et résultats de tests réellement obtenus |
| Notices, README et `.gitignore` | Documentation actualisée ; export complet de mesures gardé localement hors Git |

## Relations et contenu des tables

Les tables présentes dans le schéma `cardioview` sont maintenant :

1. `utilisateur` : créateur, login unique, hash BCrypt, état actif.
2. `seance` : créateur, source, date d'import UTC, fichier/référence, CSV original
   exact en `bytea`, SHA-256, bilan `jsonb` et compteurs.
3. `mesure` : séance, index d'origine, temps/HR `numeric`, ligne CSV et qualité technique.
4. `flyway_schema_history` : historique technique existant, maintenant V1 et V2 réussies.

`seance.createur_id` référence `utilisateur.id`, et `mesure.seance_id` référence
`seance.id`. Les deux clés étrangères sont non nulles. Les mesures ne sont pas
recopiées dans une exécution ; aucune exécution n'est créée par cet import.

La migration V1 n'a pas été modifiée. La migration V2 a été appliquée avec succès
dans la base de test puis dans la base du projet sur **55432**. Hibernate reste en
mode `validate`, sans création automatique du schéma.

## Transaction réellement testée

`CsvImportService` valide d'abord le flux avec C3-06. Un fichier bloqué renvoie
`REJECTED` sans appeler la persistance. Le bean distinct `ImportTransactionService`
est ensuite appelé à travers le proxy Spring et sa transaction englobe la séance,
toutes ses mesures et, pour le premier import local valide, l'identité technique.

Le service force les insertions SQL avant de produire le reçu et vérifie le nombre
de mesures. Une exception annule l'ensemble. Les compteurs de validation restent
disponibles pour expliquer un rejet ; ils ne sont jamais présentés comme des insertions.

Pour le test d'échec SQL, un trigger temporaire du PostgreSQL de test :

- vérifie qu'une première mesure est déjà visible dans la transaction ;
- provoque ensuite une exception à la deuxième mesure ;
- après retour du service, les requêtes réelles constatent **0 séance, 0 mesure
  et 0 identité technique créée par cette tentative**.

Ce test n'utilise pas de transaction de test qui masquerait un commit : il observe
le vrai rollback du service. Le trigger est supprimé après le cas de test et n'a
jamais été installé dans la base du projet.

## Tests Java exécutés

Commandes depuis la racine :

```powershell
docker compose --profile test up -d --wait postgres-test
. .\scripts\Use-Java21.ps1
$cardioCsvPath = (Resolve-Path 'data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv').Path
mvn -B -pl backend test -Dcardioview.integration=true "-Dcardioview.csv=$cardioCsvPath"
```

Résultat final observé : **BUILD SUCCESS — 59 tests, 0 échec, 0 erreur, 0 ignoré**.

| Suite | Tests | Résultat final |
| --- | --- | --- |
| `BootstrapTest` | 4 | Réussis |
| `CsvReferenceFileTest` | 1 | Réussi, vrai CSV C3-05 |
| `CsvValidationCliTest` | 4 | Réussis |
| `CsvValidationServiceTest` | 31 | Réussis |
| `CsvImportServiceTest` | 5 | Réussis |
| `CsvImportIntegrationTest` | 14 | Réussis sur PostgreSQL 18.7 |

Les 14 tests d'intégration couvrent le fichier réel, les rejets et index source,
les fichiers bloqués, les doublons, le réimport, la concurrence, le rollback SQL,
les créateurs, les contraintes SQL et la conservation de décimales au-delà de la
précision d'un `double`. Un test conserve aussi les bons index quand un champ CSV
cité contient un retour à la ligne.

Quatre imports identiques lancés simultanément ont produit **1 IMPORTED,
3 ALREADY_IMPORTED, 1 séance et 3 mesures** dans le cas construit de concurrence.

Le premier passage avait une assertion trop restrictive sur le type d'exception
du trigger (`DataIntegrityViolationException` au lieu du type parent Spring
`DataAccessException`). L'assertion a été corrigée tout en conservant la vérification
du message de l'erreur après la première insertion et des tables vides. La suite
complète a ensuite été relancée avec le résultat final ci-dessus.

Les [résultats des suites](imports/c3-07-test-results.json) ont été extraits des
rapports XML Surefire réels. La base de test se nomme `cardioview_test_c3_07`,
port 55433, dans un conteneur éphémère. Son nom est contrôlé avant chaque nettoyage.
Elle est maintenant arrêtée ; la base du projet n'a jamais été tronquée par les tests.

## Import réel conservé dans la base du projet

Commande exécutée :

```powershell
.\scripts\Import-Csv.ps1 -CsvPath data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv -OutputPath docs/imports/c3-07-bidmc01.json -SourceReference 'https://physionet.org/files/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv'
```

Résultat : **IMPORTED, séance 1, créateur 1, 481 mesures insérées**.
La source est `IMPORTED` ; l'identité locale est inactive. La table `seance`
conserve 481 lignes lues, 0 rejet, le bilan et l'archive exacte du CSV.

Une répétition de la commande sur les mêmes octets a renvoyé **ALREADY_IMPORTED,
séance 1, 0 nouvelle mesure**. Un fichier construit présentant un retour temporel
en arrière a renvoyé **REJECTED, aucune séance, 0 mesure insérée**. Ces commandes
utilisent le vrai service, dans de nouveaux contextes Spring, sur la base du projet.

État SQL final, après ces opérations et après redémarrage du backend :

```text
seances | mesures | doublons_index | doublons_temps
      1 |     481 |              0 |              0
```

Reçus : [import réel](imports/c3-07-bidmc01.json),
[réimport idempotent](imports/c3-07-reimport.json),
[fichier construit bloqué](imports/c3-07-blocked.json).

## Comparaison indépendante de toutes les données enregistrées

Les mesures ont été exportées directement par `psql`, hors JPA, puis comparées
avec la bibliothèque CSV standard Python au fichier PhysioNet original. La
provenance a été relue par SQL, dont `encode(sha256(csv_content), 'hex')` calculé
par PostgreSQL lui-même sur l'archive en base.

Commande de comparaison réellement exécutée :

```powershell
python scripts/verify_stored_bidmc.py data/physionet/bidmc/1.0.0/bidmc_csv/bidmc_01_Numerics.csv docs/imports/c3-07-stored-measures.csv docs/imports/c3-07-database-metadata.json --output docs/imports/c3-07-verification.json
```

Résultat : **481 mesures, 16 contrôles sur 16 réussis**. Ils vérifient toutes les
HR, tous les temps, tous les index et numéros de ligne, l'absence de doublons,
l'identifiant de séance, les compteurs, la source, la référence, la qualité
technique, l'identité inactive et les empreintes du fichier et de son archive.

| Exemple relu en SQL | Index | Temps (s) | HR (bpm) | Ligne CSV |
| --- | --- | --- | --- | --- |
| Première mesure | 0 | 0 | 94 | 2 |
| Dernière mesure | 480 | 480 | 90 | 482 |

Les agrégats SQL donnent **481 index uniques**, **481 temps uniques**, temps
de **0 à 480 s**, HR de **88 à 95 bpm**. Le SHA-256 du CSV original, de la
métadonnée et de l'archive PostgreSQL est identique :

```text
27d43794cf2e7150db10e8bfe61d2bfdb26873a8f1629ffc5fbee5c9a4eb6ef5
```

Preuves : [comparaison complète](imports/c3-07-verification.json),
[métadonnées relues en base](imports/c3-07-database-metadata.json),
[sorties SQL réelles](imports/c3-07-sql-verification.txt).
L'export complet CSV reste disponible localement mais est ignoré par Git,
comme les données brutes sources. Les petits échantillons SQL et les bilans sont conservés.

## Unicité et précision

Les tests ont provoqué de vraies violations SQL des unicités séance/index et
séance/temps, ainsi que des contraintes de clé étrangère et de valeurs. Les
insertions invalides ont été refusées. La contrainte créateur/SHA-256 et le verrou
du créateur protègent le réimport et les appels concurrents.

La comparaison complète avec le CSV et un cas construit à 19 décimales confirment
la conservation des valeurs `NUMERIC`, sans arrondi vers les types flottants du
diagramme de conception. Aucune valeur manquante n'a été imputée et aucune ligne
rejetée n'a été cachée : les motifs restent archivés dans le bilan.

## Paquet, services et points conservés

Le paquet a été construit avec succès via `mvn -B -pl backend -DskipTests package
dependency:build-classpath -Dmdep.outputFile=target/csv-validation-classpath.txt`.
Cette commande n'a pas réexécuté les tests ; les 59 tests proviennent de la commande
`test` documentée ci-dessus.

Le backend a été arrêté temporairement puis relancé avec le nouveau paquet. Une
copie sous `tmp/runtime/cardioview-backend-c3-07.jar` évite de verrouiller le JAR de
`target/` sous Windows. Le backend et le proxy React ont été contrôlés : **UP**.
PostgreSQL du projet reste **healthy** sur 55432 avec les 481 mesures ; le conteneur
de test est arrêté. Le frontend bordeaux n'a pas été modifié.

L'avertissement connu de Flyway 11.7.2 concernant PostgreSQL 18.7 reste présent.
V1/V2 ont toutefois été appliquées/validées et les transactions, contraintes et
comparaisons ci-dessus ont réellement réussi sur PostgreSQL 18.7. Aucune mise à
niveau indépendante de dépendance n'a été ajoutée à cette tâche.

## Git et validation attendue

C3-06 validée a été enregistrée localement dans **`abaaef4`**. La branche de travail
est **`codex/c3-07-import-transactionnel`**. Les changements C3-07 restent à examiner,
sans commit de cette tâche, sans modification de `main` et sans push GitHub.

Le rapport LaTeX est inchangé. **Arrêt après C3-07, en attente de validation de Yasmine.**
