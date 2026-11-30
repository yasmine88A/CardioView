# C3-18 — Persistance des exécutions, configurations et résultats

## Périmètre et références

Chapitre 3, section 3.5. Branche locale `codex/c3-18-persistance-executions`,
créée depuis `dfadbd7ece7971c9c63b86de98702e5aab2f693b`.
Références consultées : guide « Anomalies après C3-08B », C3-18 et annexe D ;
dernier rapport PFA « Anomalies ARIMA XGBoost », figure 3.1 (page PDF 28),
sections 3.4–3.5 (pages PDF 28–29). Ces documents externes ne sont pas recopiés.

Cette livraison complète le socle JPA/Flyway. Elle ne lance aucune relecture,
simulation, analyse ARIMA/XGBoost ou détection d'anomalies BPM. Les fixtures de
résultats des tests sont artificielles et ne constituent aucune prédiction réelle.

## Audit avant modification

Sur PostgreSQL principal 55432, le schéma `cardioview` contient V1, V2, V3 et
les tables `utilisateur`, `role`, `utilisateur_role`, `seance`, `mesure`.
Les contraintes existantes portent notamment sur les logins/rôles, la provenance
CSV, l'unicité (créateur, SHA-256), (séance, index) et (séance, temps).
Aucune classe/table Execution, ConfigurationSimulation ou ResultatModele
n'existait. V1–V3 sont conservées à l'identique.

## Correspondance UML / JPA / SQL

| Classe / table | Association et stockage |
|---|---|
| `Execution` / `execution` | Une séance obligatoire, un opérateur obligatoire ; plusieurs exécutions possibles pour la même séance, sans recopie des mesures. Mode, état, position et dates propres. |
| `ConfigurationSimulation` / `configuration_simulation` | Durée, intervalle, scénario, BPM initial, graine facultative. Configuration obligatoire pour SIMULATED, absente pour IMPORTED, non partagée entre exécutions. |
| `ResultatModele` / `resultat_modele` | Chaque résultat référence une exécution ; modèle, version éventuelle, instant, horizon, valeur ou classe, statut. Plusieurs résultats possibles par exécution. |

Décisions présentées avant le codage :

- Le lien configuration–exécution suit la figure 3.1 : la configuration est
  référencée par l'exécution, uniquement si sa séance est simulée. La sauvegarde
  groupée et les règles d'accès seront du ressort des futurs services C3-19.
  Le stockage permet de préparer la configuration avant de la rattacher ;
  l'unicité empêche sa réutilisation par une autre exécution.
- L'opérateur est une référence obligatoire à Utilisateur. Le contrôle du rôle
  et de la propriété d'une séance restera dans la couche de sécurité/service ;
  aucune nouvelle API n'est ouverte.
- Une exécution créée est PREPARED, position 0. `date_debut` est vide avant
  le lancement ; `date_fin` reste facultative. Ce choix précise le champ
  dateDebut du diagramme pour permettre PREPARED. Les transitions métier ne sont
  pas implémentées ; les états futurs peuvent déjà être stockés.
- `SourceType` existant est réutilisé pour le mode. Une FK composée
  (seance_id, mode) → seance(id, source) interdit toute incohérence, y compris
  en SQL direct. L'ajout de UNIQUE(id, source) sur seance fournit la clé
  nécessaire, sans changer ses lignes.
- Les BPM initiaux/prédits utilisent BigDecimal / numeric, comme Mesure, pour
  conserver la précision. Les dates suivent la convention UTC du backend
  existant, timestamp(6) sans fuseau.
- TypeModele ne contient que ARIMA et XGBOOST. Une sortie ARIMA ne contient
  aucune classe ; une sortie XGBOOST ne contient aucune valeur numérique.
  Une sortie peut être absente en cas d'indisponibilité. La version peut être
  absente lorsqu'elle ne s'applique pas. Le vocabulaire des statuts et classes
  devra être fixé avec les contrats d'analyse futurs : aucun résultat n'est
  calculé ou inventé en C3-18.
- Les contraintes de positivité/finitude sont techniques, sans seuil clinique.
  Aucun cascade REMOVE, aucune suppression automatique de données, aucun
  trigger ni commande de pilotage ne sont ajoutés.

## Fichiers livrés

- `backend/src/main/resources/db/migration/V4__executions_configurations_and_results.sql` :
  trois nouvelles tables, identités, clés étrangères, contraintes et index.
- `backend/.../domain/` : Execution, ConfigurationSimulation, ResultatModele ;
  EtatExecution, ScenarioSimulation, TypeModele.
- `backend/.../persistence/` : trois interfaces JpaRepository associées.
- `backend/src/test/java/.../persistence/ExecutionPersistenceTest.java` :
  écritures/relectures JPA, partage des mesures, cohérence SQL et réimport.
- `backend/src/test/java/.../persistence/PersistenceMigrationTest.java` :
  migration V3 peuplée → V4 et comparaison des empreintes des cinq tables.
- `backend/src/test/resources/application-c3-18.yml` :
  connexion réservée au port 55435.
- `tests/c3-18/docker-compose.yml` et `scripts/Test-Persistence.ps1` :
  environnement et commande de test reproductibles, secrets lus du .env ignoré.
- Ce document et l'addendum à `docs/decisions.md`.

Aucun fichier applicatif existant ni aucune migration ancienne n'est modifié.
Le frontend et le rapport LaTeX restent inchangés.

## Tests réellement exécutés

Depuis la racine de CardioView-travail :

~~~powershell
.\scripts\Test-Persistence.ps1
~~~

Le script démarre PostgreSQL 18.7 sur 127.0.0.1:55435, base
`cardioview_test_c3_18`, puis utilise Java 21 et Maven :

~~~text
mvn -pl backend test -Dcardioview.c318.integration=true -Dcardioview.integration=false
~~~

Si le CSV BIDMC local existe, le script ajoute `-Dcardioview.csv=<chemin local>`
pour exécuter aussi le test de référence. Aucun secret n'est passé en argument.

Passage initial de validation : BUILD SUCCESS ; **125 tests recensés, 80 exécutés et réussis,
45 ignorés, 0 échec, 0 erreur**.

| Suite exécutée | Tests réussis |
|---|---:|
| ExecutionPersistenceTest (dont 22 cas SQL paramétrés) | 30 |
| PersistenceMigrationTest | 1 |
| CsvValidationServiceTest | 31 |
| CsvValidationCliTest | 4 |
| CsvReferenceFileTest (CSV réel) | 1 |
| CsvImportServiceTest | 5 |
| BootstrapTest | 4 |
| PasswordEncodingTest | 4 |
| **Total** | **80** |

Au passage initial, les 45 cas recensés des anciennes suites AuthenticationHttpE2eTest,
AuthenticationIntegrationTest et CsvImportIntegrationTest sont désactivés
explicitement : leurs nettoyages existants utilisent TRUNCATE. Ils ne sont pas
comptés comme réussis. Le frontend inchangé n'a pas été retesté pour C3-18.

Contrôles couverts :
- création neuve V1 → V4 ; validation Hibernate `ddl-auto=validate` ;
- migration d'une base V3 peuplée, empreintes identiques des cinq tables
  existantes, deuxième migration sans opération ;
- plusieurs exécutions d'une séance, états/positions indépendants et mesures
  originales non recopiées ; réimport sans nouvelles mesures ;
- paramètres simulés, graine facultative, conservation numérique et dates
  à la microseconde ; résultats et références relus via JPA après clear ;
- configuration exclusive et obligatoire uniquement en simulation ;
- FK utilisateur/séance/exécution, mode/source cohérents ; refus des états,
  positions, dates, durées, intervalles, scénarios, horizons, sorties et
  valeurs numériques invalides.

Les tests JPA annulent seulement leurs propres transactions ; ils n'effacent
aucune ligne préexistante. Le test de migration crée et conserve une base
`cardioview_test_c3_18_upgrade_<identifiant>` par passage, dans le même serveur
isolé. Tous les volumes sont conservés. Les empreintes sont comparées dans
PostgreSQL, sans afficher de hash de mot de passe individuel.

Pendant la préparation, l'encodage des commentaires de V4 a été corrigé ;
le checksum a été aligné uniquement dans la base isolée vide de données
métier. La migration V3 → V4 du dernier passage utilise ensuite une base
neuve et le fichier définitif. Aucune métadonnée des bases existantes
55432/55434 n'a été modifiée.

Avertissement existant : Flyway recommande une version prenant officiellement
en charge PostgreSQL 18 (version maximale testée indiquée : 17). Les migrations
et leur validation passent ici avec PostgreSQL 18.7 ; aucune dépendance n'a
été changée pour cette tâche.


## Finalisation pour publication — régression complète

Après validation de C3-18, les anciennes suites ont été réexécutées dans un
**nouveau conteneur PostgreSQL 18.7 jetable sur 127.0.0.1:55436** :
base cardioview_test_c3_07, stockage tmpfs, aucun volume persistant.
Les commandes TRUNCATE/DROP des anciens tests ont uniquement visé ce serveur.
Les tests spécifiques C3-18 sont restés ciblés sur leur base dédiée 55435.

Dernier résultat complet : **132 tests exécutés, 132 réussis, 0 échec,
0 erreur, 0 ignoré ; BUILD SUCCESS**.

| Suite | Réussis |
|---|---:|
| AuthenticationHttpE2eTest | 15 |
| AuthenticationIntegrationTest | 22 |
| CsvImportIntegrationTest | 15 |
| ExecutionPersistenceTest | 30 |
| PersistenceMigrationTest | 1 |
| Autres suites backend existantes | 49 |
| **Total** | **132** |

Les 45 tests initialement recensés comme ignorés deviennent **52 exécutions**
quand JUnit déploie les cas paramétrés : 15 HTTP + 22 authentification +
15 import. Le total complet est donc 80 + 52 = 132.

Le lancement a activé `cardioview.integration=true` et
`cardioview.c318.integration=true`, avec le CSV réel BIDMC fourni par
`cardioview.csv`. Les propriétés datasource et Flyway des anciens tests
étaient explicitement fixées à
`jdbc:postgresql://127.0.0.1:55436/cardioview_test_c3_07`.
Les propriétés prioritaires de ExecutionPersistenceTest maintiennent son
ciblage sur 55435. Le mot de passe local était transmis en mémoire par
l'environnement, jamais dans les arguments ni les preuves.

Le conteneur jetable créé pour cette régression a été retiré après Maven.
Les serveurs et volumes 55432, 55434 et 55435 sont conservés. Les snapshots
READ ONLY avant/après confirment encore 481 mesures sur 55432, 495 sur 55434,
et des empreintes identiques sur leurs cinq tables métier et leurs migrations.

Preuve publiable : `docs/imports/c3-18-test-results.json`, limitée aux
comptages, cibles de test et confirmations d'intégrité. Les logs bruts,
instantanés de comptes et le lanceur ponctuel restent ignorés dans
`tmp/c3-18-publication/`.

## Vérification des données conservées

Deux snapshots complets, en transactions READ ONLY, comparent les lignes par
empreintes agrégées avant/après, y compris les comptes et les relations :

| Base | Séances | Mesures | Comptes / rôles / associations | Résultat |
|---|---:|---:|---|---|
| Principale 55432 | 1 | **481** | 3 / 2 / 2 | Empreintes identiques ; V1–V3 inchangées |
| Démonstration 55434 | 5 | 495 | 2 / 2 / 2 | Empreintes identiques ; V1–V3 inchangées |

La séance historique principale conserve 481 index distincts et 481 temps
distincts. **V4 n'est pas appliquée à la base principale ni à 55434.**
Leurs services existants n'ont pas été redémarrés avec le nouveau schéma.

Preuves locales ignorées par Git : `tmp/c3-18/tests-backend.log`,
`main-before.json`, `main-after.json`, `demo-test-before.json`,
`demo-test-after.json`, `schema-before.txt`, `schema-isole.txt`.
Les rapports JUnit restent sous `backend/target/surefire-reports/`.

Requête de consultation du schéma, uniquement en lecture :

~~~sql
BEGIN READ ONLY;
SELECT version, description, success
FROM cardioview.flyway_schema_history
WHERE version IS NOT NULL ORDER BY installed_rank;
SELECT table_name FROM information_schema.tables
WHERE table_schema = 'cardioview' ORDER BY table_name;
SELECT conrelid::regclass, conname, pg_get_constraintdef(oid)
FROM pg_constraint
WHERE connamespace = 'cardioview'::regnamespace
  AND conrelid IN ('cardioview.execution'::regclass,
                  'cardioview.configuration_simulation'::regclass,
                  'cardioview.resultat_modele'::regclass)
ORDER BY conrelid, conname;
ROLLBACK;
~~~

La troisième requête vise seulement la base isolée V4 sur 55435 ;
les deux bases existantes sont encore en V3.

## Éléments restants et arrêt

C3-19 : services transactionnels d'enregistrement des paramètres et des états.
Les commandes de relecture/pause/reprise/arrêt, la simulation, leurs API, le
WebSocket, ARIMA, XGBoost et les anomalies BPM restent aux étapes prévues.

La préparation du commit et la publication des trois branches sont maintenant autorisées par Yasmine. Les PR restent successives : C3-09, puis C3-08B, puis C3-18, après fusion validée de la précédente. Aucune fusion automatique.
Les deux raccourcis locaux non suivis déjà présents sont conservés.
Arrêt après C3-18 et attente de validation.
